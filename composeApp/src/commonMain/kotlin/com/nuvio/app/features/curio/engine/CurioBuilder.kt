package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.curio.contract.CurioMoodId
import com.nuvio.app.features.curio.contract.CurioPicks
import com.nuvio.app.features.curio.contract.CurioRating
import com.nuvio.app.features.curio.contract.CurioTasteSummary
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.io.IOException
import kotlin.time.Clock

data class RawWatched(
    val kind: TitleKind,
    val id: String,
    val progress: Float,
    val episodes: Int = 0,
    val lastWatchedMs: Long,
)

data class RawRating(val key: String, val rating: CurioRating, val ratedAtMs: Long)

data class BuildInputs(
    val watched: List<RawWatched>,
    val ratings: List<RawRating>,
    val impressions: ImpressionCounts = ImpressionCounts(),
    val ignoredKeys: Set<String> = emptySet(),
    val addonFacts: List<TitleFacts> = emptyList(),
)

data class BuildResult(
    val picks: CurioPicks,
    val pool: List<ScoredCandidate>,
    val taste: TasteProfile,
    val summary: CurioTasteSummary,
    val playedKeys: Set<String>,
    val finishedKeys: Set<String>,
    val requests: Int,
)

class CurioBuilder(
    private val tmdb: TmdbGateway,
    private val facts: TitleFactsStore,
    private val resolver: TitleIdResolver,
    private val search: CandidateSearch,
    private val tagger: MoodTagger,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val maxTasteFetches: Int = 150,
    private val maxFullFetches: Int = 450,
    private val stage: (String) -> Unit = {},
) {
    private val lookups = Semaphore(4)

    suspend fun build(profileId: Int, inputs: BuildInputs): BuildResult = coroutineScope {
        val now = clock()
        stage("start: ${inputs.watched.size} watched, ${inputs.ratings.size} rated")

        val watched = resolveWatched(inputs.watched)
        val rated = resolveRated(inputs.ratings)
        val ratedKeys = rated.mapTo(HashSet()) { it.ref.key }
        val finishedKeys = watched.filter { it.finished }.mapTo(HashSet()) { it.ref.key }
        val abandoned = watched.filter {
            it.progress < CurioWeights.ABANDON_BELOW_FRACTION && it.episodesWatched <= 1 &&
                now - it.lastWatchedMs >= CurioWeights.ABANDON_AFTER_DAYS * TasteProfile.DAY_MS &&
                it.ref.key !in finishedKeys && it.ref.key !in ratedKeys
        }.map { it.ref }
        val ignored = inputs.ignoredKeys.mapNotNull { key ->
            val kind = TitleKeys.kindOf(key) ?: return@mapNotNull null
            resolver.resolve(kind, TitleKeys.idOf(key))
        }

        val touched = (rated.map { it.ref } + watched.sortedByDescending { it.lastWatchedMs }.map { it.ref } + abandoned + ignored)
            .distinctBy { it.key }
        stage("fetching facts for ${touched.size} touched titles")
        var requests = ensureFacts(touched, maxTasteFetches)

        val inputsForTaste = TasteInputs(
            watched = watched.filter { it.progress >= CurioWeights.ABANDON_BELOW_FRACTION || it.episodesWatched >= 1 },
            rated = rated, abandoned = abandoned, ignored = ignored, nowMs = now,
        )
        val taste = TasteProfile.build(inputsForTaste) { facts.get(it) }
        stage("taste learned, coldStart=${taste.coldStart}, top genres ${taste.topGenres.take(3)}")

        val candidates = search.search(taste, addonFacts = inputs.addonFacts).map { c ->
            facts.get(c.facts.ref)?.takeIf { !it.partial }?.let { c.copy(facts = it) } ?: run { facts.put(c.facts); c }
        }
        val scorer = Scorer(taste, inputs.impressions, now)
        val rough = candidates.mapNotNull { scorer.score(it) }
        stage("search found ${candidates.size}, rough kept ${rough.size}")

        val wanted = LinkedHashMap<String, ScoredCandidate>()
        val topAll = rough.sortedByDescending { it.score }.take(CurioWeights.FULL_FETCH_TOP)
        topAll.take(CurioWeights.FULL_FETCH_TOP / 2).forEach { wanted[it.key] = it }
        rough.filter { it.facts.isDocumentary && !it.facts.isAnime }.sortedByDescending { it.score }.take(CurioWeights.FULL_FETCH_PER_VIEW)
            .forEach { if (it.key !in wanted) wanted[it.key] = it }
        rough.filter { it.facts.isAnime }.sortedByDescending { it.score }.take(CurioWeights.FULL_FETCH_PER_VIEW)
            .forEach { if (it.key !in wanted) wanted[it.key] = it }
        rough.filter { sc -> sc.candidate.sources.any { it.type == "mood" } }
            .groupBy { sc -> sc.candidate.sources.first { it.type == "mood" }.label }
            .values.forEach { group ->
                group.sortedByDescending { it.score }.take(CurioWeights.FULL_FETCH_PER_MOOD).forEach {
                    if (it.key !in wanted) wanted[it.key] = it
                }
            }
        topAll.drop(CurioWeights.FULL_FETCH_TOP / 2).forEach { if (it.key !in wanted) wanted[it.key] = it }
        requests += ensureFacts(wanted.values.map { it.facts.ref }.filter { facts.get(it)?.partial != false }, maxFullFetches)

        val full = candidates.mapNotNull { c ->
            facts.get(c.facts.ref)?.takeIf { !it.partial }?.let { c.copy(facts = it) }
        }
        val ctx = MoodContext(popularityLog = taste.popularityLog, nonEnglishShare = taste.nonEnglishShare())
        val scored = full.mapNotNull { scorer.score(it, tagger, ctx) }
        stage("scored ${scored.size} with full facts")

        val pool = selectPool(scored)
        val picks = ShelfAssembler(taste).assemble(pool, profileId, now)

        val played = HashSet<String>()
        val finished = HashSet<String>()
        watched.forEach { w ->
            if (w.progress >= 0.05f) played += w.ref.aliases
            if (w.finished) finished += w.ref.aliases
        }
        facts.flush()
        resolver.flush()

        BuildResult(picks, pool, taste, taste.summary(), played, finished, requests)
    }

    private suspend fun resolveWatched(raw: List<RawWatched>): List<WatchedEntry> = coroutineScope {
        raw.map { w ->
            async {
                val ref = lookups.withPermit { resolver.resolve(w.kind, w.id) } ?: return@async null
                WatchedEntry(ref, w.progress, w.episodes, w.lastWatchedMs)
            }
        }.awaitAll().filterNotNull()
            .groupBy { it.ref.key }
            .map { (_, rows) ->
                val first = rows.first()
                first.copy(
                    progress = rows.maxOf { it.progress },
                    episodesWatched = rows.maxOf { it.episodesWatched },
                    lastWatchedMs = rows.maxOf { it.lastWatchedMs },
                    finished = rows.any { it.finished },
                )
            }
    }

    private suspend fun resolveRated(raw: List<RawRating>): List<RatedEntry> = coroutineScope {
        raw.map { r ->
            async {
                val kind = TitleKeys.kindOf(r.key) ?: return@async null
                val ref = lookups.withPermit { resolver.resolve(kind, TitleKeys.idOf(r.key)) } ?: return@async null
                RatedEntry(ref, r.rating, r.ratedAtMs)
            }
        }.awaitAll().filterNotNull().distinctBy { it.ref.key }
    }

    private suspend fun ensureFacts(refs: List<TitleRef>, limit: Int): Int = coroutineScope {
        val todo = refs.filter { it.tmdb != null && facts.needsFull(it) }.take(limit)
        val failedMutex = Mutex()
        val failed = mutableListOf<TitleRef>()
        todo.map { ref ->
            async {
                val f = tmdb.full(ref.kind, ref.tmdb!!)
                if (f != null) {
                    facts.put(f)
                    resolver.learn(ref.kind, f.imdbId, f.tmdbId)
                } else {
                    failedMutex.withLock { failed += ref }
                }
            }
        }.awaitAll()
        if (todo.size >= 10 && failed.size * 2 > todo.size) {
            throw IOException("TMDB did not answer for ${failed.size} of ${todo.size} titles")
        }
        failed.forEach { facts.markFailed(it.key) }
        todo.size
    }

    internal fun selectPool(scored: List<ScoredCandidate>): List<ScoredCandidate> {
        val chosen = LinkedHashMap<String, ScoredCandidate>()
        val general = scored.filter { !it.facts.isAnime && !it.facts.isDocumentary }
        general.sortedByDescending { it.score }.take(CurioWeights.POOL_SIZE).forEach { chosen[it.key] = it }
        CurioMoodId.entries.filter { it != CurioMoodId.ForYou }.forEach { mood ->
            general.mapNotNull { sc ->
                sc.moods.firstOrNull { it.mood == mood }?.let { sc to sc.score + CurioWeights.MOOD_RANK_MIX * it.score }
            }.sortedByDescending { it.second }.take(40).forEach { if (it.first.key !in chosen) chosen[it.first.key] = it.first }
        }
        scored.filter { it.facts.isDocumentary && !it.facts.isAnime }.sortedByDescending { it.score }.take(60).forEach { chosen[it.key] = it }
        scored.filter { it.facts.isAnime }.sortedByDescending { it.score }.take(60).forEach { chosen[it.key] = it }
        return chosen.values.toList()
    }
}
