package com.nuvio.app.features.curio.ui

import com.nuvio.app.features.curio.contract.CurioDiceFilter
import com.nuvio.app.features.curio.contract.CurioDiceLoosen
import com.nuvio.app.features.curio.contract.CurioDiceResult
import com.nuvio.app.features.curio.contract.CurioPick
import com.nuvio.app.features.curio.contract.CurioPicksSource
import com.nuvio.app.features.curio.contract.CurioRating
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class DicePhase { Filters, Spinning, Reveal, NoMatch }

enum class DiceStep { Type, Mood, Length, Genre, Era, Ready }

data class DiceState(
    val open: Boolean = false,
    val phase: DicePhase = DicePhase.Filters,
    val filter: CurioDiceFilter = CurioDiceFilter(),
    val genres: List<String> = emptyList(),
    val matches: Int = 0,
    val current: CurioPick? = null,
    val history: List<CurioPick> = emptyList(),
    val rerolls: Int = 0,
    val reel: List<CurioPick> = emptyList(),
    val loosen: CurioDiceLoosen? = null,
    val rollId: Int = 0,
    val landing: CurioPick? = null,
    val step: DiceStep = DiceStep.Type,
    val more: Boolean = false,
    val answered: Boolean = false,
    val editing: Boolean = false,
    val preview: List<CurioPick> = emptyList(),
) {
    val questions: List<DiceStep>
        get() = listOf(DiceStep.Type, DiceStep.Mood, DiceStep.Length) + if (more) listOf(DiceStep.Genre, DiceStep.Era) else emptyList()

    val showHistory: Boolean get() = rerolls >= 3 && history.isNotEmpty()
    val canRoll: Boolean get() = matches > 0
    val fewMatches: Boolean get() = matches in 1..4
}

object CurioDicePreset {
    private val lock = SynchronizedObject()
    private var genre: String? = null

    fun set(value: String) = synchronized(lock) { genre = value }
    fun take(): String? = synchronized(lock) { genre.also { genre = null } }
}

class CurioDiceModel(
    private val source: CurioPicksSource,
    private val scope: CoroutineScope,
    private val spinMs: Long = SPIN_MS,
) {
    private val _state = MutableStateFlow(DiceState())
    val state: StateFlow<DiceState> = _state.asStateFlow()

    private val rolled = LinkedHashSet<String>()
    private val backups = ArrayDeque<CurioPick>()
    private var job: Job? = null

    fun open() {
        val s = _state.value
        _state.value = s.copy(
            open = true,
            phase = if (s.current != null) DicePhase.Reveal else DicePhase.Filters,
            step = if (s.answered) DiceStep.Ready else DiceStep.Type,
            editing = false,
            genres = source.diceGenres(),
            matches = source.diceMatches(s.filter),
            preview = source.diceSample(s.filter, PREVIEW_SIZE),
        )
        if (s.current == null) refreshMatches()
    }

    fun openWithGenre(genre: String) {
        val known = source.diceGenres().firstOrNull { it.equals(genre, ignoreCase = true) }
        if (known != null) {
            backups.clear()
            _state.value = _state.value.copy(
                filter = CurioDiceFilter(genre = known, kind = null),
                more = true,
                answered = true,
                current = null,
                history = emptyList(),
                rerolls = 0,
                loosen = null,
            )
        }
        open()
    }

    fun close() {
        job?.cancel()
        val s = _state.value
        _state.value = s.copy(
            open = false,
            phase = if (s.current != null && s.phase == DicePhase.Spinning) DicePhase.Reveal else s.phase,
        )
    }

    fun back(): Boolean {
        val s = _state.value
        if (!s.open) return false
        when (s.phase) {
            DicePhase.Reveal, DicePhase.NoMatch -> {
                job?.cancel()
                _state.value = s.copy(
                    phase = DicePhase.Filters,
                    step = DiceStep.Ready,
                    answered = true,
                    editing = false,
                    matches = source.diceMatches(s.filter),
                )
            }
            DicePhase.Spinning -> {
                job?.cancel()
                _state.value = s.copy(phase = if (s.current != null) DicePhase.Reveal else DicePhase.Filters)
            }
            DicePhase.Filters -> {
                val index = s.questions.indexOf(s.step)
                if (s.step == DiceStep.Ready || index <= 0 || s.editing) {
                    if (s.editing) _state.value = s.copy(step = DiceStep.Ready, editing = false) else close()
                } else {
                    _state.value = s.copy(step = s.questions[index - 1])
                }
            }
        }
        return true
    }

    fun setFilter(filter: CurioDiceFilter) {
        backups.clear()
        _state.value = _state.value.copy(
            filter = filter,
            matches = source.diceMatches(filter),
            preview = source.diceSample(filter, PREVIEW_SIZE),
            loosen = null,
        )
        refreshMatches()
    }

    fun answer(filter: CurioDiceFilter) {
        setFilter(filter)
        val s = _state.value
        val next = if (s.editing) DiceStep.Ready else s.questions.getOrNull(s.questions.indexOf(s.step) + 1) ?: DiceStep.Ready
        _state.value = s.copy(step = next, editing = false, answered = s.answered || next == DiceStep.Ready)
    }

    fun goToStep(step: DiceStep) {
        _state.value = _state.value.copy(step = step, editing = true)
    }

    fun moreFilters() {
        _state.value = _state.value.copy(more = true, step = DiceStep.Genre, editing = false)
    }

    fun countFor(filter: CurioDiceFilter): Int = source.diceMatches(filter)

    fun loosen() {
        val suggestion = _state.value.loosen ?: return
        val f = _state.value.filter
        setFilter(
            when (suggestion.field) {
                "genre" -> f.copy(genre = null)
                "era" -> f.copy(era = null)
                "length" -> f.copy(length = null)
                "mood" -> f.copy(mood = null)
                else -> f.copy(kind = null, anime = false)
            },
        )
    }

    fun roll() {
        val before = _state.value
        if (before.phase == DicePhase.Spinning) return
        job?.cancel()
        _state.value = _state.value.copy(answered = true)
        job = scope.launch {
            val next = backups.removeFirstOrNull()?.let { backup ->
                CurioDiceResult(backup, emptyList(), before.matches, before.loosen)
            } ?: source.roll(before.filter, rolled.toSet())
            if (next.pick != null && next.backups.isNotEmpty()) {
                backups.addAll(next.backups.filter { it.key !in rolled })
            }
            val pick = next.pick
            if (pick == null) {
                _state.value = _state.value.copy(
                    phase = DicePhase.NoMatch,
                    step = DiceStep.Ready,
                    matches = next.matchCount,
                    loosen = next.loosen,
                )
                return@launch
            }
            _state.value = _state.value.copy(
                phase = DicePhase.Spinning,
                rollId = _state.value.rollId + 1,
                reel = reelFor(before),
                landing = pick,
            )
            delay(spinMs)
            rolled += pick.key
            val s = _state.value
            _state.value = s.copy(
                phase = DicePhase.Reveal,
                landing = null,
                current = pick,
                history = if (before.current != null) (s.history + before.current).takeLast(MAX_HISTORY) else s.history,
                rerolls = if (before.current != null) s.rerolls + 1 else s.rerolls,
                matches = next.matchCount,
                loosen = next.loosen,
                reel = (backups.toList() + s.history).take(REEL_SIZE),
            )
        }
    }

    fun notForMe() {
        val pick = _state.value.current ?: return
        scope.launch { source.rate(pick.key, CurioRating.NotForMe) }
        backups.removeAll { it.key == pick.key }
        _state.value = _state.value.copy(
            history = _state.value.history.filter { it.key != pick.key },
            current = null,
            matches = (_state.value.matches - 1).coerceAtLeast(0),
        )
        roll()
    }

    fun goTo(pick: CurioPick) {
        val s = _state.value
        val current = s.current ?: return
        if (pick.key == current.key) return
        _state.value = s.copy(
            current = pick,
            history = (s.history.filter { it.key != pick.key } + current).takeLast(MAX_HISTORY),
            phase = DicePhase.Reveal,
        )
    }

    fun reportOpened(pick: CurioPick) = source.reportOpened(pick.key)

    private fun refreshMatches() {
        val f = _state.value.filter
        val count = source.diceMatches(f)
        _state.value = _state.value.copy(matches = count)
        if (count == 0) {
            scope.launch {
                val result = source.roll(f, emptySet())
                if (_state.value.filter == f) _state.value = _state.value.copy(loosen = result.loosen)
            }
        }
    }

    private fun reelFor(s: DiceState): List<CurioPick> {
        val wide = source.diceSample(s.filter, REEL_POOL).shuffled()
        return (backups.toList() + s.history + listOfNotNull(s.current) + wide)
            .filter { !it.poster.isNullOrBlank() }
            .distinctBy { it.key }
            .take(REEL_SIZE)
    }

    companion object {
        const val SPIN_MS = 2_400L
        const val REEL_MS = 2_000L
        private const val PREVIEW_SIZE = 6
        private const val MAX_HISTORY = 12
        private const val REEL_SIZE = 28
        private const val REEL_POOL = 80
    }
}
