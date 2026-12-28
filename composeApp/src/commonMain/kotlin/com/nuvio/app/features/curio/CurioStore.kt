package com.nuvio.app.features.curio

import com.nuvio.app.core.storage.AppFileCache
import com.nuvio.app.features.curio.contract.CurioRating
import com.nuvio.app.features.curio.engine.RawRating
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/**
 * Per-profile state for Curio: reactions, chosen mood, Home row preferences,
 * trailer preferences, prompt history, and Trakt/tracker sync toggles.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object CurioStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val mutex = Mutex()

    private val _state = MutableStateFlow(CurioState())
    val state: StateFlow<CurioState> = _state.asStateFlow()

    val reactions: StateFlow<CurioReactions> = _state
        .map { it.reactions() }
        .stateIn(scope, SharingStarted.Eagerly, CurioReactions())

    val mood: StateFlow<CurioMood> = _state
        .map { CurioMood.fromStorageKey(it.mood) }
        .stateIn(scope, SharingStarted.Eagerly, CurioMood.ForYou)

    val homeRowKeys: StateFlow<List<String>> = _state
        .map { it.homeRowKeys() }
        .stateIn(scope, SharingStarted.Eagerly, CurioState().homeRowKeys())

    val trailersOn: StateFlow<Boolean> = _state
        .map { it.trailers ?: true }
        .stateIn(scope, SharingStarted.Eagerly, true)

    val trailersMuted: StateFlow<Boolean> = _state
        .map { it.trailersMuted ?: false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    val askAfterWatching: StateFlow<Boolean> = _state
        .map { it.askAfterWatching ?: true }
        .stateIn(scope, SharingStarted.Eagerly, true)

    val traktImport: StateFlow<Boolean> = _state
        .map { it.traktImport ?: false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    val traktExport: StateFlow<Boolean> = _state
        .map { it.traktExport ?: false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    val trackersExport: StateFlow<Boolean> = _state
        .map { it.trackersExport ?: false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private var currentProfileId: Int = -1
    private var hasLoaded = false

    private fun pathFor(profileId: Int): String = "curio/state_$profileId.json"

    fun ensureLoaded() {
        val activeId = ProfileRepository.activeProfileId
        if (!hasLoaded || currentProfileId != activeId) {
            loadProfile(activeId)
        }
    }

    fun startObservingProfiles() {
        ensureLoaded()
        scope.launch {
            ProfileRepository.state
                .map { it.activeProfile?.profileIndex ?: ProfileRepository.activeProfileId }
                .distinctUntilChanged()
                .collect { profileId ->
                    if (profileId != currentProfileId || !hasLoaded) {
                        loadProfile(profileId)
                    }
                }
        }
    }

    private fun loadProfile(profileId: Int) {
        hasLoaded = true
        currentProfileId = profileId
        val raw = AppFileCache.read(pathFor(profileId))
        _state.value = raw?.let {
            runCatching { json.decodeFromString<CurioState>(it) }.getOrNull()
        } ?: CurioState()
    }

    suspend fun setTrailersOn(on: Boolean) = update { it.copy(trailers = on) }
    suspend fun setTrailersMuted(muted: Boolean) = update { it.copy(trailersMuted = muted) }
    suspend fun setMood(mood: CurioMood) = update { it.copy(mood = mood.storageKey) }
    suspend fun setAskAfterWatching(on: Boolean) = update { it.copy(askAfterWatching = on) }
    suspend fun setTraktImport(on: Boolean) = update { it.copy(traktImport = on) }
    suspend fun setTraktExport(on: Boolean) = update { it.copy(traktExport = on) }
    suspend fun setTrackersExport(on: Boolean) = update { it.copy(trackersExport = on) }

    suspend fun setHomeRow(section: CurioHomeType, mood: CurioMood, shown: Boolean) = update { current ->
        val key = curioRowHomeKey(section, mood)
        val chosen = current.homeRowKeys().toMutableSet()
        if (shown) chosen.add(key) else chosen.remove(key)
        current.copy(homeRows = chosen.toList())
    }

    suspend fun react(
        key: String,
        reaction: CurioReaction,
        promptKey: String? = null,
        at: Long = nowEpochMs(),
    ) = update { state ->
        val changed = state.reactions().withReaction(key, reaction)
        state.copy(
            loved = changed.loved.toList(),
            liked = changed.liked.toList(),
            dismissed = changed.hidden.toList(),
            ratedAt = state.ratedAt.orEmpty().let {
                if (reaction == CurioReaction.Cleared) it - key else it + (key to at)
            },
            prompted = if (promptKey != null) (state.prompted + promptKey).distinct() else state.prompted,
            ratingsEpoch = state.ratingsEpoch ?: at,
        )
    }

    fun reactAsync(
        key: String,
        reaction: CurioReaction,
        promptKey: String? = null,
    ) {
        scope.launch { react(key, reaction, promptKey) }
    }

    suspend fun enqueueTrakt(key: String, rating: String?) = update { state ->
        val rest = state.traktQueue.orEmpty().filter { it.key != key }
        state.copy(traktQueue = rest + TraktQueueItem(key = key, rating = rating))
    }

    suspend fun dropTrakt(keys: Collection<String>) = update { state ->
        state.copy(traktQueue = state.traktQueue.orEmpty().filter { it.key !in keys })
    }

    suspend fun bumpTraktAttempts(keys: Collection<String>) = update { state ->
        state.copy(
            traktQueue = state.traktQueue.orEmpty().map {
                if (it.key in keys) it.copy(attempts = it.attempts + 1) else it
            },
        )
    }

    suspend fun markPrompted(promptKey: String) = update { state ->
        if (promptKey in state.prompted) state
        else state.copy(prompted = (state.prompted + promptKey).distinct())
    }

    fun isPromptDue(state: CurioState, promptKey: String, reactionKey: String = promptKey): Boolean =
        state.isPromptDue(promptKey, reactionKey)

    private suspend fun update(transform: (CurioState) -> CurioState) {
        mutex.withLock {
            ensureLoaded()
            val profileId = currentProfileId
            val next = transform(_state.value)
            _state.value = next
            runCatching {
                AppFileCache.write(pathFor(profileId), json.encodeToString(next))
            }
        }
    }

    private fun nowEpochMs(): Long = Clock.System.now().toEpochMilliseconds()

    @Serializable
    data class CurioState(
        val loved: List<String> = emptyList(),
        val liked: List<String> = emptyList(),
        val dismissed: List<String> = emptyList(),
        val prompted: List<String> = emptyList(),
        val mood: String? = null,
        val homeRows: List<String>? = null,
        val trailers: Boolean? = null,
        val trailersMuted: Boolean? = null,
        val ratedAt: Map<String, Long>? = null,
        val askAfterWatching: Boolean? = null,
        val traktImport: Boolean? = null,
        val traktExport: Boolean? = null,
        val traktQueue: List<TraktQueueItem>? = null,
        val trackersExport: Boolean? = null,
        val ratingsEpoch: Long? = null,
    ) {
        fun rawRatings(nowMs: Long): List<RawRating> {
            val fallback = (ratingsEpoch ?: nowMs) - 30L * 86_400_000L
            val times = ratedAt.orEmpty()
            fun at(key: String) = times[key] ?: fallback
            return loved.map { RawRating(it, CurioRating.Loved, at(it)) } +
                liked.map { RawRating(it, CurioRating.Liked, at(it)) } +
                dismissed.map { RawRating(it, CurioRating.NotForMe, at(it)) }
        }

        fun homeRowKeys(): List<String> {
            val chosen = homeRows?.toSet() ?: setOf(curioRowHomeKey(CurioHomeType.Movie, CurioMood.ForYou))
            return curioAllRowKeys().filter { it in chosen }
        }

        fun reactions(): CurioReactions = CurioReactions(
            loved = loved.toSet(),
            liked = liked.toSet(),
            hidden = dismissed.toSet(),
        )

        fun isPromptDue(promptKey: String, reactionKey: String = promptKey): Boolean =
            promptKey !in prompted &&
                reactionKey !in loved &&
                reactionKey !in liked &&
                reactionKey !in dismissed
    }

    @Serializable
    data class TraktQueueItem(
        val key: String,
        val rating: String? = null,
        val attempts: Int = 0,
    )
}
