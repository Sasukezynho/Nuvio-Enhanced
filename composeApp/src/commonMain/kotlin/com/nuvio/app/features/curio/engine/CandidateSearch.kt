package com.nuvio.app.features.curio.engine

import com.nuvio.app.core.storage.AppFileCache
import com.nuvio.app.core.time.isoDateFromEpochDay
import com.nuvio.app.features.curio.contract.CurioMoodId
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

data class TraktPick(val kind: TitleKind, val imdb: String?, val tmdb: Int?, val name: String, val year: Int?)

interface TraktRecommendations {
    suspend fun recommended(): List<TraktPick>
}

class SearchCache(
    private val cachePath: String? = "curio/search_cache.json",
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    @Serializable
    private data class Entry(val at: Long = 0L, val titles: List<PartialTitle> = emptyList())

    @Serializable
    private data class Saved(val entries: Map<String, Entry> = emptyMap(), val keywords: Map<String, Int> = emptyMap())

    private val lock = SynchronizedObject()
    private val json = Json { ignoreUnknownKeys = true }
    private val entries = mutableMapOf<String, Entry>()
    private val keywords = mutableMapOf<String, Int>()
    private var loaded = false
    private var dirty = false

    fun get(key: String, ttlMs: Long): List<PartialTitle>? {
        ensureLoaded()
        return synchronized(lock) {
            val e = entries[key] ?: return@synchronized null
            if (clock() - e.at <= ttlMs) e.titles else null
        }
    }

    fun put(key: String, titles: List<PartialTitle>) {
        ensureLoaded()
        synchronized(lock) {
            entries[key] = Entry(clock(), titles)
            dirty = true
        }
    }

    fun keywordId(name: String): Int? {
        ensureLoaded()
        return synchronized(lock) { keywords[name.lowercase()] }
    }

    fun putKeyword(name: String, id: Int) {
        ensureLoaded()
        synchronized(lock) {
            keywords[name.lowercase()] = id
            dirty = true
        }
    }

    fun flush() {
        val path = cachePath ?: return
        val payload = synchronized(lock) {
            if (!dirty) return
            val cutoff = clock() - WEEK_MS
            val kept = entries.filterValues { it.at >= cutoff }
            dirty = false
            json.encodeToString(Saved(kept, keywords.toMap()))
        }
        runCatching { AppFileCache.write(path, payload) }
    }

    private fun ensureLoaded() {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val path = cachePath ?: return
            val raw = AppFileCache.read(path) ?: return
            val saved = runCatching { json.decodeFromString<Saved>(raw) }.getOrNull() ?: return
            entries.putAll(saved.entries)
            keywords.putAll(saved.keywords)
        }
    }

    companion object {
        const val DISCOVER_TTL_MS = 24L * 3600 * 1000
        const val RECOMMENDATIONS_TTL_MS = 7L * 24 * 3600 * 1000
        private const val WEEK_MS = 7L * 24 * 3600 * 1000
    }
}

class CandidateSearch(
    private val tmdb: TmdbGateway,
    private val cache: SearchCache,
    private val trakt: TraktRecommendations? = null,
    private val moods: List<MoodRule> = emptyList(),
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private class Pool {
        private val byKey = LinkedHashMap<String, Candidate>()

        fun add(p: PartialTitle, tag: SourceTag) {
            val key = TitleKeys.tmdbKey(p.kind, p.tmdbId)
            val existing = byKey[key]
            byKey[key] = if (existing == null) Candidate(p.toFacts(), listOf(tag))
            else existing.copy(sources = (existing.sources + tag).distinctBy { it.type + ":" + it.seedKey + ":" + it.label })
        }

        fun values(): List<Candidate> = byKey.values.toList()
    }

    suspend fun search(
        profile: TasteProfile,
        knownKeys: Set<String> = emptySet(),
        addonFacts: List<TitleFacts> = emptyList(),
    ): List<Candidate> = coroutineScope {
        val pool = Pool()
        val jobs = ArrayList<kotlinx.coroutines.Deferred<List<Pair<PartialTitle, SourceTag>>>>()

        suspend fun fetch(kind: TitleKind, q: DiscoverQuery, tag: SourceTag): List<Pair<PartialTitle, SourceTag>> {
            val key = q.cacheKey(kind)
            val rows = cache.get(key, SearchCache.DISCOVER_TTL_MS)
                ?: tmdb.discover(kind, q).also { if (it.isNotEmpty()) cache.put(key, it) }
            return rows.map { it to tag }
        }

        // 1. Seed recommendations
        profile.seeds.take(RECOMMENDATION_SEEDS).forEach { seed ->
            val facts = seed.facts
            val tag = SourceTag(
                type = "rec", seedKey = facts.canonicalKey, seedName = facts.name,
                seedPoster = Art.poster(facts.poster), seedRating = seed.rating?.name, seedWeight = seed.weight,
            )
            jobs += async {
                val key = "r:${facts.kind.key}:${facts.tmdbId}"
                val rows = cache.get(key, SearchCache.RECOMMENDATIONS_TTL_MS)
                    ?: tmdb.recommendations(facts.kind, facts.tmdbId).also { if (it.isNotEmpty()) cache.put(key, it) }
                rows.take(PER_SEED).map { it to tag }
            }
        }

        // 2. Genre and keyword fits
        val genres = profile.topGenres.filter { it !in Genres.bland && it != Genres.DOCUMENTARY }.take(4)
        val kwIds = profile.topKeywords.take(2).map { it.first }
        val queries = ArrayList<DiscoverQuery>()
        genres.forEach { queries += DiscoverQuery(genres = listOf(it), minVotes = 150) }
        if (genres.size >= 2) queries += DiscoverQuery(genres = genres.take(2), allGenres = true, minVotes = 150)
        if (genres.size >= 3) queries += DiscoverQuery(genres = listOf(genres[0], genres[2]), allGenres = true, minVotes = 150)
        kwIds.forEach { queries += DiscoverQuery(keywords = listOf(it), minVotes = 150) }
        if (genres.isNotEmpty() && kwIds.isNotEmpty()) queries += DiscoverQuery(genres = listOf(genres[0]), keywords = kwIds.take(1), allGenres = true, minVotes = 100)
        val tasteTag = SourceTag("discover", label = "taste")
        queries.take(MAX_QUERIES).forEach { q ->
            for (kind in TitleKind.entries) for (page in 1..3) jobs += async { fetch(kind, q.copy(page = page), tasteTag) }
        }
        genres.take(2).forEach { g ->
            for (kind in TitleKind.entries) jobs += async { fetch(kind, DiscoverQuery(genres = listOf(g), sortBy = "popularity.desc", minVotes = 300), tasteTag) }
        }

        // 3. Favourite people
        profile.topPeople.take(PEOPLE).forEach { person ->
            val tag = SourceTag("person", label = person.name)
            jobs += async { fetch(TitleKind.Movie, DiscoverQuery(people = listOf(person.id), minVotes = 100), tag) }
        }

        // 4. Favourite decades and languages
        profile.topDecades.take(2).forEach { decade ->
            val q = DiscoverQuery(fromDate = "$decade-01-01", toDate = "${decade + 9}-12-31", minVotes = 300)
            for (kind in TitleKind.entries) jobs += async { fetch(kind, q, tasteTag) }
        }
        profile.topLanguages.filter { it != "en" }.take(2).forEach { lang ->
            val q = DiscoverQuery(language = lang, minVotes = 200)
            for (kind in TitleKind.entries) jobs += async { fetch(kind, q, tasteTag) }
        }

        // 5. Trakt recommendations
        trakt?.let { source ->
            jobs += async {
                source.recommended().mapNotNull { t ->
                    val id = t.tmdb ?: return@mapNotNull null
                    PartialTitle(id, t.kind, t.name, t.year) to SourceTag("trakt")
                }
            }
        }

        // 6. Mood seeding
        moods.filter { it.type == "rules" }.forEach { rule ->
            val mood = CurioMoodId.entries.firstOrNull { it.name == rule.id } ?: return@forEach
            val tag = SourceTag("mood", label = mood.name)
            val ids = rule.genres.orEmpty().take(3)
            jobs += async {
                val kw = rule.boost_keywords.orEmpty().take(3).mapNotNull { name -> keywordFor(name) }
                val q = DiscoverQuery(
                    genres = ids, keywords = kw, withoutGenres = rule.veto_genres.orEmpty(),
                    minVotes = 200, minRating = rule.min_rating,
                )
                val kinds = if (rule.movies_only == true) listOf(TitleKind.Movie) else TitleKind.entries
                kinds.flatMap { kind -> (1..3).flatMap { page -> fetch(kind, q.copy(page = page), tag) } }
            }
        }
        jobs += async {
            val tag = SourceTag("mood", label = CurioMoodId.HiddenGems.name)
            TitleKind.entries.flatMap { kind -> fetch(kind, DiscoverQuery(minVotes = 300, minRating = 7.3f), tag) }
        }
        val languages = profile.topLanguages.filter { it != "en" }.ifEmpty { listOf("fr", "ko", "es") }.take(3)
        languages.forEach { lang ->
            jobs += async {
                val tag = SourceTag("mood", label = CurioMoodId.International.name)
                TitleKind.entries.flatMap { kind -> fetch(kind, DiscoverQuery(language = lang, minVotes = 300, minRating = 7.0f), tag) }
            }
        }

        // 7. Documentary & Anime views
        jobs += async {
            val tag = SourceTag("discover", label = "documentary")
            TitleKind.entries.flatMap { kind -> (1..2).flatMap { page -> fetch(kind, DiscoverQuery(genres = listOf(Genres.DOCUMENTARY), minVotes = 100, page = page), tag) } }
        }
        jobs += async {
            val tag = SourceTag("discover", label = "anime")
            TitleKind.entries.flatMap { kind ->
                (1..2).flatMap { page -> fetch(kind, DiscoverQuery(genres = listOf(Genres.ANIMATION), language = "ja", minVotes = 150, page = page), tag) }
            }
        }

        // 8. Trending and fresh releases
        jobs += async {
            val tag = SourceTag("trending")
            TitleKind.entries.flatMap { kind ->
                val key = "t:${kind.key}"
                (cache.get(key, SearchCache.DISCOVER_TTL_MS) ?: tmdb.trending(kind).also { if (it.isNotEmpty()) cache.put(key, it) }).map { it to tag }
            }
        }
        if (genres.isNotEmpty()) {
            val since = dateDaysAgo(FRESH_DAYS)
            val tag = SourceTag("fresh")
            for (kind in TitleKind.entries) for (page in 1..2) {
                jobs += async { fetch(kind, DiscoverQuery(genres = genres.take(3), fromDate = since, minVotes = 50, sortBy = "popularity.desc", page = page), tag) }
            }
        }

        jobs.awaitAll().forEach { rows -> rows.forEach { (p, tag) -> pool.add(p, tag) } }

        // 9. Addon facts
        addonFacts.forEach { f -> pool.add(partialOf(f), SourceTag("addon")) }

        pool.values().filter { c ->
            val f = c.facts
            val bareTrakt = c.sources.all { it.type == "trakt" }
            !f.adult && (bareTrakt || (!f.poster.isNullOrBlank() && f.genres.isNotEmpty())) &&
                f.ref.aliases.none { it in profile.excluded || it in knownKeys }
        }
    }

    private suspend fun keywordFor(name: String): Int? =
        cache.keywordId(name) ?: tmdb.keywordId(name)?.also { cache.putKeyword(name, it) }

    private fun partialOf(f: TitleFacts) = PartialTitle(
        f.tmdbId, f.kind, f.name, f.year, f.genres, f.voteAverage, f.voteCount, f.popularity,
        f.originalLanguage, f.poster, f.backdrop, f.overview, f.adult,
    )

    private fun dateDaysAgo(days: Int): String =
        isoDateFromEpochDay((clock() - days * 86_400_000L).floorDiv(86_400_000L))

    private companion object {
        const val RECOMMENDATION_SEEDS = 25
        const val PER_SEED = 20
        const val MAX_QUERIES = 8
        const val PEOPLE = 6
        const val FRESH_DAYS = 120
    }
}
