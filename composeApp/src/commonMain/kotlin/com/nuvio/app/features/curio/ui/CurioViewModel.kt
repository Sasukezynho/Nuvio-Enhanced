package com.nuvio.app.features.curio.ui

import com.nuvio.app.features.curio.CurioLevelCache
import com.nuvio.app.features.curio.CurioLevelSummary
import com.nuvio.app.features.curio.contract.CurioBuildState
import com.nuvio.app.features.curio.contract.CurioMoodId
import com.nuvio.app.features.curio.contract.CurioPick
import com.nuvio.app.features.curio.contract.CurioPicksSource
import com.nuvio.app.features.curio.contract.CurioRating
import com.nuvio.app.features.curio.contract.CurioSettingsSource
import com.nuvio.app.features.curio.contract.CurioTitleKind
import com.nuvio.app.features.curio.contract.CurioView
import com.nuvio.app.features.curio.engine.CurioModule
import com.nuvio.app.features.curio.engine.TitleKeys
import com.nuvio.app.features.curio.engine.TitleKind
import com.nuvio.app.features.curio.toMetaPreview
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.library.toLibraryItem
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.watching.application.WatchingActions
import com.nuvio.app.features.watched.WatchedRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class CurioTypeChoice { All, Films, Series, Documentary, Anime }

data class CurioUndoNotice(val key: String, val title: String)

data class CurioPageState(
    val view: CurioView = CurioView.General,
    val mood: CurioMoodId = CurioMoodId.ForYou,
    val kind: CurioTitleKind? = null,
    val phase: Phase = Phase.Loading,
    val picks: List<CurioPick> = emptyList(),
    val subtitle: String? = null,
    val coldStart: Boolean = false,
    val building: Boolean = false,
    val refreshFailed: Boolean = false,
    val undo: CurioUndoNotice? = null,
) {
    enum class Phase { Loading, Ready, Empty, Failed }

    val typeChoice: CurioTypeChoice
        get() = when {
            view == CurioView.Documentary -> CurioTypeChoice.Documentary
            view == CurioView.Anime -> CurioTypeChoice.Anime
            kind == CurioTitleKind.Movie -> CurioTypeChoice.Films
            kind == CurioTitleKind.Series -> CurioTypeChoice.Series
            else -> CurioTypeChoice.All
        }

    val moodsShown: Boolean get() = view == CurioView.General
}

class CurioPageModel(
    private val source: CurioPicksSource,
    private val settings: CurioSettingsSource,
    private val scope: CoroutineScope,
    private val undoWindowMs: Long = UNDO_WINDOW_MS,
) {
    private data class Selection(val view: CurioView, val mood: CurioMoodId, val kind: CurioTitleKind?)

    private val selection = MutableStateFlow(Selection(CurioView.General, CurioMoodId.ForYou, null))
    private val undo = MutableStateFlow<CurioUndoNotice?>(null)
    private var undoJob: Job? = null
    private var moodChosen = false
    private val shownThisVisit = HashSet<String>()
    private val ratedBeforeHide = HashMap<String, CurioRating>()

    val state: StateFlow<CurioPageState> = combine(
        source.picks, source.buildState, selection, undo,
    ) { picks, build, sel, notice ->
        val shelf = picks?.shelves?.firstOrNull {
            it.view == sel.view && (sel.view != CurioView.General || it.mood == sel.mood)
        }
        val all = shelf?.picks.orEmpty()
        val list = if (sel.view == CurioView.General && sel.kind != null) all.filter { it.kind == sel.kind } else all
        CurioPageState(
            view = sel.view,
            mood = sel.mood,
            kind = sel.kind,
            phase = when {
                picks == null && build == CurioBuildState.Failed -> CurioPageState.Phase.Failed
                picks == null -> CurioPageState.Phase.Loading
                list.isEmpty() -> CurioPageState.Phase.Empty
                else -> CurioPageState.Phase.Ready
            },
            picks = list,
            subtitle = shelf?.subtitle?.takeIf { picks?.coldStart == true },
            coldStart = picks?.coldStart == true,
            building = picks != null && build == CurioBuildState.Building,
            refreshFailed = picks != null && build == CurioBuildState.Failed,
            undo = notice,
        )
    }.stateIn(scope, SharingStarted.Eagerly, CurioPageState())

    init {
        scope.launch {
            val saved = settings.lastMood.first()
            if (!moodChosen) selection.value = selection.value.copy(mood = saved)
        }
    }

    fun startVisit() { shownThisVisit.clear() }

    fun setType(choice: CurioTypeChoice) {
        selection.value = when (choice) {
            CurioTypeChoice.All -> selection.value.copy(view = CurioView.General, kind = null)
            CurioTypeChoice.Films -> selection.value.copy(view = CurioView.General, kind = CurioTitleKind.Movie)
            CurioTypeChoice.Series -> selection.value.copy(view = CurioView.General, kind = CurioTitleKind.Series)
            CurioTypeChoice.Documentary -> selection.value.copy(view = CurioView.Documentary, kind = null)
            CurioTypeChoice.Anime -> selection.value.copy(view = CurioView.Anime, kind = null)
        }
    }

    fun setMood(mood: CurioMoodId) {
        if (selection.value.mood == mood) return
        moodChosen = true
        selection.value = selection.value.copy(mood = mood)
        scope.launch { settings.setLastMood(mood) }
    }

    fun rate(pick: CurioPick, rating: CurioRating) {
        scope.launch {
            if (rating == CurioRating.NotForMe) {
                val before = runCatching { source.ratingOf(pick.key).first() }.getOrNull()
                if (before == CurioRating.Loved || before == CurioRating.Liked) ratedBeforeHide[pick.key] = before
            }
            source.rate(pick.key, rating)
        }
        if (rating == CurioRating.NotForMe) {
            undoJob?.cancel()
            undo.value = CurioUndoNotice(pick.key, pick.title)
            undoJob = scope.launch {
                delay(undoWindowMs)
                undo.value = null
            }
        }
    }

    fun undoHide() {
        val notice = undo.value ?: return
        undoJob?.cancel()
        undo.value = null
        scope.launch { source.rate(notice.key, ratedBeforeHide.remove(notice.key) ?: CurioRating.Cleared) }
    }

    fun dismissUndo() {
        undoJob?.cancel()
        undo.value = null
    }

    fun ratingOf(key: String): Flow<CurioRating?> = source.ratingOf(key)

    fun reportShown(key: String) {
        if (shownThisVisit.add(key)) source.reportShown(listOf(key))
    }

    fun reportOpened(key: String) = source.reportOpened(key)
    fun retry() = source.requestRebuild()

    companion object {
        const val UNDO_WINDOW_MS = 6_000L
    }
}

data class CurioFocusState(
    val inLibrary: Boolean = false,
    val watched: Boolean = false,
    val logo: Pair<String, String>? = null,
    val backdrop: Pair<String, String>? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
object CurioController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val source = CurioModule.picksSource
    private val settings = CurioModule.settingsSource
    private val model = CurioPageModel(source, settings, scope)

    val dice = CurioDiceModel(source, scope)
    val page: StateFlow<CurioPageState> = model.state

    private val _level = MutableStateFlow<CurioLevelSummary?>(null)
    val level: StateFlow<CurioLevelSummary?> = _level.asStateFlow()

    private val _focusedPick = MutableStateFlow<CurioPick?>(null)
    val focusedPick: StateFlow<CurioPick?> = _focusedPick.asStateFlow()

    private val _focus = MutableStateFlow(CurioFocusState())
    val focus: StateFlow<CurioFocusState> = _focus.asStateFlow()

    private val focusedKey = MutableStateFlow<String?>(null)
    val focusedRating: StateFlow<CurioRating?> = focusedKey
        .flatMapLatest { key -> if (key == null) flowOf(null) else model.ratingOf(key) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val logoCache = mutableMapOf<String, String>()
    private val backdropCache = mutableMapOf<String, String>()
    private var logoJob: Job? = null
    private var backdropJob: Job? = null
    private var visitStarted = false

    fun start() {
        CurioModule.ensureStarted()
        refreshLevel()
        if (!visitStarted) {
            visitStarted = true
            model.startVisit()
        }
    }

    fun refreshLevel() {
        _level.value = CurioLevelCache.read(ProfileRepository.activeProfileId)
    }

    fun setType(choice: CurioTypeChoice) = model.setType(choice)
    fun setMood(mood: CurioMoodId) = model.setMood(mood)
    fun retry() = model.retry()
    fun undoHide() = model.undoHide()
    fun dismissUndo() = model.dismissUndo()
    fun reportShown(key: String) = model.reportShown(key)
    fun reportOpened(key: String) = model.reportOpened(key)
    fun rate(pick: CurioPick, rating: CurioRating) = model.rate(pick, rating)
    fun ratingOf(key: String) = model.ratingOf(key)

    fun selectPick(pick: CurioPick) {
        _focusedPick.value = pick
        focusedKey.value = pick.key
        val preview = pick.toMetaPreview()
        val inLibrary = LibraryRepository.isSaved(preview.id, preview.type)
        val isWatched = preview.id in WatchedRepository.fullyWatchedSeriesKeys.value ||
            WatchedRepository.uiState.value.watchedKeys.any { it.contains(preview.id) }
        _focus.value = CurioFocusState(
            inLibrary = inLibrary,
            watched = isWatched,
            logo = logoCache[pick.key]?.let { pick.key to it },
            backdrop = backdropCache[pick.key]?.let { pick.key to it },
        )

        if (pick.logo == null && pick.key !in logoCache) {
            logoJob?.cancel()
            logoJob = scope.launch {
                val tmdbId = resolveTmdbId(pick) ?: return@launch
                val kind = if (pick.kind == CurioTitleKind.Series) TitleKind.Series else TitleKind.Movie
                val url = CurioModule.tmdbGateway.fetchLogoUrl(kind, tmdbId) ?: return@launch
                logoCache[pick.key] = url
                if (focusedKey.value == pick.key) {
                    _focus.value = _focus.value.copy(logo = pick.key to url)
                }
            }
        }
        if (pick.backdrop == null && pick.key !in backdropCache) {
            backdropJob?.cancel()
            backdropJob = scope.launch {
                val tmdbId = resolveTmdbId(pick) ?: return@launch
                val kind = if (pick.kind == CurioTitleKind.Series) TitleKind.Series else TitleKind.Movie
                val url = CurioModule.tmdbGateway.fetchBackdropUrl(kind, tmdbId) ?: return@launch
                backdropCache[pick.key] = url
                if (focusedKey.value == pick.key) {
                    _focus.value = _focus.value.copy(backdrop = pick.key to url)
                }
            }
        }
    }

    fun toggleLibrary(pick: CurioPick) {
        val preview = pick.toMetaPreview()
        val item = preview.toLibraryItem(savedAtEpochMs = 0L)
        if (LibraryRepository.isSaved(preview.id, preview.type)) {
            LibraryRepository.remove(preview.id)
        } else {
            LibraryRepository.save(item)
        }
        _focus.value = _focus.value.copy(inLibrary = LibraryRepository.isSaved(preview.id, preview.type))
    }

    fun toggleWatched(pick: CurioPick) {
        val preview = pick.toMetaPreview()
        scope.launch {
            WatchingActions.togglePosterWatched(preview)
            val isWatched = preview.id in WatchedRepository.fullyWatchedSeriesKeys.value ||
                WatchedRepository.uiState.value.watchedKeys.any { it.contains(preview.id) }
            _focus.value = _focus.value.copy(watched = isWatched)
        }
    }

    private suspend fun resolveTmdbId(pick: CurioPick): Int? {
        val rawId = TitleKeys.idOf(pick.key)
        if (rawId.startsWith("tmdb:")) return rawId.removePrefix("tmdb:").toIntOrNull()
        val mediaType = if (pick.kind == CurioTitleKind.Series) "tv" else "movie"
        return TmdbService.ensureTmdbId(pick.metaId, mediaType)?.toIntOrNull()
    }
}
