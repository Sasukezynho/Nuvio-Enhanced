package com.nuvio.app.features.curio.engine

import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.AppFileCache
import com.nuvio.app.features.curio.CURIO_HOME_ADDON_NAME
import com.nuvio.app.features.curio.CurioCatalogFeed
import com.nuvio.app.features.curio.CurioReaction
import com.nuvio.app.features.curio.CurioStore
import com.nuvio.app.features.curio.isCurioHomeKey
import com.nuvio.app.features.curio.contract.CurioBuildState
import com.nuvio.app.features.curio.contract.CurioDiceFilter
import com.nuvio.app.features.curio.contract.CurioDiceResult
import com.nuvio.app.features.curio.contract.CurioHealth
import com.nuvio.app.features.curio.contract.CurioPick
import com.nuvio.app.features.curio.contract.CurioPicks
import com.nuvio.app.features.curio.contract.CurioPicksSource
import com.nuvio.app.features.curio.contract.CurioRatedTitle
import com.nuvio.app.features.curio.contract.CurioRating
import com.nuvio.app.features.curio.contract.CurioTasteSummary
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.Res
import kotlin.time.Clock

@Serializable
data class SavedBuild(
    val version: Int = SAVED_VERSION,
    val profileId: Int = 0,
    val builtAtMs: Long = 0L,
    val inputsHash: String = "",
    val picks: CurioPicks,
    val pool: List<ScoredCandidate> = emptyList(),
    val taste: TasteSnapshot,
    val summary: CurioTasteSummary,
    val playedKeys: List<String> = emptyList(),
    val finishedKeys: List<String> = emptyList(),
)

const val SAVED_VERSION = 11

object CurioPicksStore : CurioPicksSource {
    private const val TAG = "CurioPicks"
    private const val DAY_MS = 24L * 3600 * 1000
    private const val FIRST_BUILD_DELAY_MS = 5_000L
    private const val STALE_BUILD_DELAY_MS = 20_000L
    private const val REBUILD_DELAY_MS = 2L * 60 * 1000
    private const val FLUSH_DELAY_MS = 5_000L

    private val log = Logger.withTag(TAG)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val buildMutex = Mutex()
    private val stateLock = SynchronizedObject()

    internal val factsStore = TitleFactsStore("curio/facts")
    private val resolver = TitleIdResolver(TmdbIdLookup(), "curio/aliases.txt")
    private val searchCache = SearchCache("curio/search_cache.json")

    private var cachedTagger: MoodTagger? = null
    private suspend fun getTagger(): MoodTagger {
        cachedTagger?.let { return it }
        val loaded = runCatching {
            val raw = Res.readBytes("files/curio_moods.json").decodeToString()
            MoodTagger.parse(raw)
        }.getOrElse {
            log.w(it) { "curio_moods.json could not be loaded" }
            MoodTagger(emptyList())
        }
        cachedTagger = loaded
        return loaded
    }

    private class Loaded(
        val saved: SavedBuild,
        val profile: TasteProfile,
        val picks: CurioPicks,
        val dice: CurioDice,
    )

    private val current = MutableStateFlow<Loaded?>(null)
    private val build = MutableStateFlow(CurioBuildState.Idle)
    private val healthTick = MutableStateFlow(0)
    private val eventLogs = mutableMapOf<Int, CurioEvents>()
    private var pending: Job? = null
    private var flushJob: Job? = null
    private var lastRatings: Map<String, CurioRating>? = null
    private var lastRatingsProfile: Int? = null
    private var rebuildAfter = false
    private var building = false
    private var started = false
    private val startedAtMs = Clock.System.now().toEpochMilliseconds()

    override val picks: Flow<CurioPicks?> = current.map { it?.picks }
    override val buildState: Flow<CurioBuildState> = build.asStateFlow()
    override val taste: Flow<CurioTasteSummary?> = current.map { it?.saved?.summary }

    override val health: Flow<CurioHealth?> = combine(current, healthTick) { c, _ -> c }.map { c ->
        c?.let { events(it.saved.profileId).health(it.saved.playedKeys.toSet(), it.saved.finishedKeys.toSet()) }
    }

    fun start() {
        synchronized(stateLock) {
            if (started) return
            started = true
        }
        CurioStore.startObservingProfiles()
        scope.launch {
            ProfileRepository.state
                .map { it.activeProfile?.profileIndex ?: ProfileRepository.activeProfileId }
                .distinctUntilChanged()
                .collectLatest { id ->
                    current.value = null
                    val loaded = withContext(Dispatchers.Default) { load(id) }
                    current.value = loaded
                    val age = if (loaded == null) Long.MAX_VALUE else nowMs() - loaded.saved.builtAtMs
                    log.i { "profile $id loaded, saved picks: ${if (loaded == null) "none" else "${age / 60_000} min ago"}" }
                    if (age >= DAY_MS) scheduleBuild(if (loaded == null) FIRST_BUILD_DELAY_MS else STALE_BUILD_DELAY_MS)
                }
        }
        scope.launch {
            CurioStore.state
                .map { s ->
                    RatingsSnapshot(
                        s.loved.associateWith { CurioRating.Loved } +
                            s.liked.associateWith { CurioRating.Liked } +
                            s.dismissed.associateWith { CurioRating.NotForMe },
                        s.ratedAt.orEmpty(),
                    )
                }
                .distinctUntilChanged()
                .collect { onRatingsChanged(it) }
        }
        scope.launch {
            WatchProgressRepository.ensureLoaded()
            WatchProgressRepository.uiState
                .map { state -> state.entries.size to (state.entries.maxOfOrNull { it.lastUpdatedEpochMs } ?: 0L) }
                .distinctUntilChanged()
                .drop(1)
                .collect { scheduleBuild(REBUILD_DELAY_MS) }
        }
    }

    override fun ratingOf(key: String): Flow<CurioRating?> = CurioStore.state.map { s ->
        when (key) {
            in s.loved -> CurioRating.Loved
            in s.liked -> CurioRating.Liked
            in s.dismissed -> CurioRating.NotForMe
            else -> null
        }
    }.distinctUntilChanged()

    override suspend fun rate(key: String, rating: CurioRating) {
        val reaction = when (rating) {
            CurioRating.Loved -> CurioReaction.Loved
            CurioRating.Liked -> CurioReaction.Liked
            CurioRating.NotForMe -> CurioReaction.Hidden
            CurioRating.Cleared -> CurioReaction.Cleared
        }
        CurioStore.react(key, reaction)
    }

    private data class RatingsSnapshot(val ratings: Map<String, CurioRating>, val times: Map<String, Long>)

    private fun onRatingsChanged(snapshot: RatingsSnapshot) {
        val profileId = ProfileRepository.activeProfileId
        if (lastRatingsProfile != profileId) {
            lastRatingsProfile = profileId
            lastRatings = snapshot.ratings
            return
        }
        val before = lastRatings
        lastRatings = snapshot.ratings
        if (before == null) return
        val now = snapshot.ratings
        val changed = (before.keys + now.keys).filter { before[it] != now[it] }
        if (changed.isEmpty()) return
        for (key in changed) {
            val rating = now[key]
            val givenNow = rating == null || (snapshot.times[key] ?: 0L) >= startedAtMs
            if (!givenNow) continue
            when (rating) {
                CurioRating.NotForMe -> events(profileId).add(CurioEvents.HIDDEN, key)
                null -> {}
                else -> events(profileId).add(CurioEvents.RATED, key)
            }
            val ratedAt = snapshot.times[key]
            scope.launch { runCatching { CurioTraktSync.enqueue(key, rating ?: CurioRating.Cleared, ratedAt) } }
            scope.launch { runCatching { CurioTrackerRatings.send(key, rating ?: CurioRating.Cleared) } }
        }
        healthTick.value++
        scheduleFlush()
        reassemble()
        scheduleBuild(REBUILD_DELAY_MS)
    }

    override fun reportShown(keys: List<String>) {
        if (keys.isEmpty()) return
        events(ProfileRepository.activeProfileId).addAll(CurioEvents.SHOWN, keys)
        healthTick.value++
        scheduleFlush()
    }

    override fun reportOpened(key: String) {
        events(ProfileRepository.activeProfileId).add(CurioEvents.OPENED, key)
        healthTick.value++
        scheduleFlush()
    }

    override fun requestRebuild() {
        if (build.value == CurioBuildState.Building) return
        scheduleBuild(0L)
    }

    override suspend fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult {
        val loaded = current.value
            ?: return CurioDiceResult(pick = null, backups = emptyList(), matchCount = 0, loosen = null)
        exclude.lastOrNull()?.let { events(loaded.saved.profileId).add(CurioEvents.SHOWN, it, source = "dice") }
        return withContext(Dispatchers.Default) { diceFor(loaded).roll(filter, exclude) }
    }

    override fun diceMatches(filter: CurioDiceFilter): Int =
        current.value?.let { diceFor(it).count(filter) } ?: 0

    override fun diceGenres(): List<String> =
        current.value?.let { diceFor(it).genres() } ?: emptyList()

    override fun diceSample(filter: CurioDiceFilter, limit: Int): List<CurioPick> =
        current.value?.let { loaded ->
            diceFor(loaded).matches(filter).sortedByDescending { it.score }.take(limit).map {
                ShelfAssembler.pickOf(it, loaded.profile)
            }
        } ?: emptyList()

    override fun ratedTitles(keys: List<String>): List<CurioRatedTitle> =
        keys.mapNotNull { key ->
            factsStore.get(key)?.let { f -> CurioRatedTitle(key, f.name, Art.poster(f.poster)) }
        }

    private fun diceFor(loaded: Loaded): CurioDice =
        CurioDice(loaded.profile, loaded.saved.pool, hiddenNow(), nowMs())

    fun scheduleBuild(delayMs: Long) {
        synchronized(stateLock) {
            if (building) {
                rebuildAfter = true
                return
            }
            pending?.cancel()
            pending = scope.launch {
                delay(delayMs)
                runBuild()
                val again = synchronized(stateLock) {
                    val r = rebuildAfter
                    rebuildAfter = false
                    r
                }
                if (again) scheduleBuild(REBUILD_DELAY_MS)
            }
        }
    }

    private suspend fun runBuild() = buildMutex.withLock {
        val profileId = ProfileRepository.activeProfileId
        synchronized(stateLock) { building = true }
        build.value = CurioBuildState.Building
        try {
            runCatching { CurioTraktSync.flushQueue() }
            if (CurioStore.traktImport.value) runCatching { CurioTraktSync.importRatings() }

            val now = nowMs()
            val state = CurioStore.state.value
            val logRef = events(profileId)
            val inputs = BuildInputs(
                watched = CurioHistoryReader.read(now),
                ratings = state.rawRatings(now),
                impressions = logRef.impressions(),
                ignoredKeys = logRef.ignored(),
                addonFacts = addonFacts(),
            )
            val tagger = getTagger()
            val search = CandidateSearch(KtorTmdbGateway, searchCache, CurioTraktRecommendations, tagger.rules)
            val builder = CurioBuilder(KtorTmdbGateway, factsStore, resolver, search, tagger, stage = { log.i { "build: $it" } })
            val result = builder.build(profileId, inputs)
            check(result.pool.isNotEmpty()) { "the build produced no candidates" }
            current.value?.takeIf { it.saved.profileId == profileId }?.let { previous ->
                val lostTaste = !previous.picks.coldStart && result.picks.coldStart
                val shrunk = previous.saved.pool.size >= 200 && result.pool.size < previous.saved.pool.size / 2
                check(!lostTaste && !shrunk) { "the build came back degraded" }
            }
            searchCache.flush()

            val saved = SavedBuild(
                profileId = profileId,
                builtAtMs = now,
                inputsHash = "${inputs.watched.size}:${inputs.ratings.size}",
                picks = result.picks,
                pool = result.pool,
                taste = result.taste.snapshot(),
                summary = result.summary,
                playedKeys = result.playedKeys.toList(),
                finishedKeys = result.finishedKeys.toList(),
            )
            withContext(Dispatchers.Default) { write(saved) }
            if (ProfileRepository.activeProfileId == profileId) current.value = loadedFrom(saved)
            log.i { "build done for profile $profileId: ${result.pool.size} candidates, ${result.requests} requests" }
            build.value = CurioBuildState.Idle
        } catch (e: CancellationException) {
            build.value = CurioBuildState.Idle
            throw e
        } catch (e: Exception) {
            log.w(e) { "Curio build failed" }
            build.value = CurioBuildState.Failed
        } finally {
            synchronized(stateLock) { building = false }
        }
    }

    private fun addonFacts(): List<TitleFacts> =
        CurioCatalogFeed.sections.value
            .filter { section -> !isCurioHomeKey(section.key) && section.addonName != CURIO_HOME_ADDON_NAME }
            .flatMap { it.items }
            .mapNotNull { item ->
                val kind = when (item.type.trim().lowercase()) {
                    "movie", "film" -> TitleKind.Movie
                    "series", "show", "tv", "tvshow", "anime" -> TitleKind.Series
                    else -> return@mapNotNull null
                }
                val id = item.id.takeIf { TitleKeys.isImdb(it) } ?: return@mapNotNull null
                factsStore.get(TitleRef(kind, imdb = id))?.takeIf { !it.partial }
            }
            .distinctBy { it.key }

    private fun reassemble() {
        while (true) {
            val loaded = current.value ?: return
            val picks = ShelfAssembler(loaded.profile, hiddenNow())
                .assemble(loaded.saved.pool, loaded.saved.profileId, loaded.saved.builtAtMs)
            if (current.compareAndSet(loaded, Loaded(loaded.saved, loaded.profile, picks, loaded.dice))) return
        }
    }

    private fun hiddenNow(): Set<String> = CurioStore.state.value.dismissed.toSet()

    private fun cachePath(profileId: Int) = "curio/picks_$profileId.json"

    private fun load(profileId: Int): Loaded? = runCatching {
        val raw = AppFileCache.read(cachePath(profileId)) ?: return null
        val saved = json.decodeFromString<SavedBuild>(raw)
        if (saved.version != SAVED_VERSION) null else loadedFrom(saved)
    }.getOrNull()

    private fun loadedFrom(saved: SavedBuild): Loaded {
        val profile = TasteProfile.restore(saved.taste)
        val picks = ShelfAssembler(profile, hiddenNow()).assemble(saved.pool, saved.profileId, saved.builtAtMs)
        return Loaded(saved, profile, picks, CurioDice(profile, saved.pool, hiddenNow(), saved.builtAtMs))
    }

    private fun write(saved: SavedBuild) {
        AppFileCache.write(cachePath(saved.profileId), json.encodeToString(saved))
    }

    private fun events(profileId: Int): CurioEvents = synchronized(stateLock) {
        eventLogs.getOrPut(profileId) { CurioEvents("curio/events_$profileId.json") }
    }

    private fun scheduleFlush() {
        synchronized(stateLock) {
            flushJob?.cancel()
            flushJob = scope.launch {
                delay(FLUSH_DELAY_MS)
                val all = synchronized(stateLock) { eventLogs.values.toList() }
                withContext(Dispatchers.Default) { all.forEach { it.flush() } }
            }
        }
    }

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
}
