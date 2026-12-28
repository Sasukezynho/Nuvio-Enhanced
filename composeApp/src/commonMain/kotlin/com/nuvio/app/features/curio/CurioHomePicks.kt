package com.nuvio.app.features.curio

import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.curio.contract.CurioMoodId
import com.nuvio.app.features.curio.contract.CurioPick
import com.nuvio.app.features.curio.contract.CurioPicks
import com.nuvio.app.features.curio.contract.CurioPicksSource
import com.nuvio.app.features.curio.contract.CurioTitleKind
import com.nuvio.app.features.curio.contract.CurioView
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val CURIO_HOME_PICK_LIMIT = 15

enum class CurioHomeType(val storageKey: String) {
    Movie("movie"),
    Series("series"),
    Documentary("documentary"),
    Anime("anime");

    val hasMoods: Boolean get() = this == Movie || this == Series
}

fun curioRowHomeKey(section: CurioHomeType, mood: CurioMood): String =
    if (section.hasMoods) "curio_home_${section.storageKey}_${mood.storageKey}"
    else "curio_home_${section.storageKey}"

internal fun curioAllRowKeys(): List<String> = CurioHomeType.entries.flatMap { section ->
    if (section.hasMoods) CurioMood.entries.map { mood -> curioRowHomeKey(section, mood) }
    else listOf(curioRowHomeKey(section, CurioMood.ForYou))
}

private val curioRowPairs: Map<String, Pair<CurioHomeType, CurioMood>> =
    CurioHomeType.entries
        .flatMap { section ->
            if (section.hasMoods) CurioMood.entries.map { mood -> curioRowHomeKey(section, mood) to (section to mood) }
            else listOf(curioRowHomeKey(section, CurioMood.ForYou) to (section to CurioMood.ForYou))
        }
        .toMap()

fun isCurioHomeKey(key: String): Boolean = key.startsWith("curio_home_")

fun CurioMood.homeRowTitle(): String = when (this) {
    CurioMood.ForYou -> "For you"
    CurioMood.FeelGood -> "Feel-good"
    CurioMood.Cozy -> "Cozy"
    CurioMood.Funny -> "Funny"
    CurioMood.Romantic -> "Romantic"
    CurioMood.Moving -> "Moving"
    CurioMood.Scary -> "Scary"
    CurioMood.Thriller -> "Thriller"
    CurioMood.Gritty -> "Gritty"
    CurioMood.MindBending -> "Mind-bending"
    CurioMood.Strange -> "Strange"
    CurioMood.HiddenGems -> "Hidden gems"
    CurioMood.Family -> "Family"
    CurioMood.International -> "International"
    CurioMood.Quick -> "Quick"
}

fun CurioHomeType.homeRowTitle(): String = when (this) {
    CurioHomeType.Movie -> "Movies"
    CurioHomeType.Series -> "Series"
    CurioHomeType.Documentary -> "Documentaries"
    CurioHomeType.Anime -> "Anime"
}

fun curioHomeRowName(key: String): String? {
    val (section, mood) = curioRowPairs[key] ?: return null
    return when (section) {
        CurioHomeType.Movie -> "Curio · ${mood.homeRowTitle()} (Movies)"
        CurioHomeType.Series -> "Curio · ${mood.homeRowTitle()} (Series)"
        CurioHomeType.Documentary, CurioHomeType.Anime -> "Curio · ${section.homeRowTitle()}"
    }
}

fun CurioPick.toMetaPreview(): MetaPreview = MetaPreview(
    id = metaId,
    type = metaType,
    name = title,
    poster = poster,
    banner = backdrop,
    logo = logo,
    posterShape = PosterShape.Poster,
    description = overview,
    releaseInfo = year?.toString(),
    imdbRating = rating?.let { r ->
        val tenths = (r * 10f).toInt()
        "${tenths / 10}.${tenths % 10}"
    },
    genres = genres,
    runtime = runtimeMinutes?.let { "${it / 60}h ${it % 60}m" },
    ageRating = certification,
    landscapePoster = backdrop,
)

/**
 * Exposes Curio's enabled Home rows as [HomeCatalogSection] entries and the hidden title keys
 * so Home hides "Not for me" items everywhere.
 */
object CurioHomePicks {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val homeRowKeys: StateFlow<List<String>> = CurioStore.homeRowKeys

    val hidden: Flow<Set<String>> =
        CurioStore.reactions.map { it.hidden }.distinctUntilChanged()

    fun hiddenNow(): Set<String> = CurioStore.reactions.value.hidden

    private val _sections = MutableStateFlow<List<HomeCatalogSection>>(emptyList())
    val sections: StateFlow<List<HomeCatalogSection>> = _sections.asStateFlow()

    private var job: Job? = null

    fun start(picksSource: CurioPicksSource) {
        if (job?.isActive == true) return
        job = scope.launch {
            combine(
                ProfileRepository.state.map { it.activeProfile?.profileIndex ?: 1 }.distinctUntilChanged(),
                picksSource.picks,
                CurioStore.homeRowKeys,
            ) { _, saved, keys -> saved to keys }
                .collectLatest { (saved, keys) ->
                    _sections.value = buildSections(saved, keys)
                }
        }
    }

    private fun buildSections(saved: CurioPicks?, keys: List<String>): List<HomeCatalogSection> {
        if (saved == null || keys.isEmpty()) return emptyList()
        return keys.mapNotNull { key ->
            val (section, mood) = curioRowPairs[key] ?: return@mapNotNull null
            val shelf = when (section) {
                CurioHomeType.Movie, CurioHomeType.Series ->
                    saved.shelves.firstOrNull { it.view == CurioView.General && it.mood == mood.toId() }
                CurioHomeType.Documentary -> saved.shelves.firstOrNull { it.view == CurioView.Documentary }
                CurioHomeType.Anime -> saved.shelves.firstOrNull { it.view == CurioView.Anime }
            } ?: return@mapNotNull null
            val wanted = when (section) {
                CurioHomeType.Movie -> CurioTitleKind.Movie
                CurioHomeType.Series -> CurioTitleKind.Series
                else -> null
            }
            val items = shelf.picks
                .filter { wanted == null || it.kind == wanted }
                .take(CURIO_HOME_PICK_LIMIT)
                .map { it.toMetaPreview() }
            if (items.isEmpty()) return@mapNotNull null
            val mediaType = if (section == CurioHomeType.Series) "series" else "movie"
            val title = curioHomeRowName(key) ?: return@mapNotNull null
            HomeCatalogSection(
                key = key,
                title = title,
                subtitle = shelf.subtitle ?: "Curio",
                addonName = "Curio",
                target = CatalogTarget(
                    addonId = CURIO_HOME_ADDON_ID,
                    addonName = "Curio",
                    catalogId = key,
                    catalogName = title,
                    type = mediaType,
                    supportsPagination = false,
                ),
                items = items,
                availableItemCount = items.size,
                hasMore = false,
            )
        }
    }

    private fun CurioMood.toId(): CurioMoodId =
        CurioMoodId.entries.firstOrNull { it.name == name } ?: CurioMoodId.ForYou
}
