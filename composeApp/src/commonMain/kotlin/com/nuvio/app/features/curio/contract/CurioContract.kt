package com.nuvio.app.features.curio.contract

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** Which shelf set the page shows. Moods only apply to General. */
@Serializable
enum class CurioView { General, Documentary, Anime }

/** Moods in display order. ForYou is always first. */
@Serializable
enum class CurioMoodId {
    ForYou, FeelGood, Cozy, Funny, Romantic, Moving, Scary, Thriller,
    Gritty, MindBending, Strange, HiddenGems, Family, International, Quick,
}

@Serializable
enum class CurioTitleKind { Movie, Series }

/** Why a title is on the shelf, in the order the "Why this?" view shows them. */
@Serializable
data class CurioScorePart(val label: String, val value: Float)

@Serializable
data class CurioPick(
    val key: String,
    val metaId: String,
    val metaType: String,
    val kind: CurioTitleKind,
    val title: String,
    val year: Int? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val logo: String? = null,
    val overview: String? = null,
    val runtimeMinutes: Int? = null,
    val genres: List<String> = emptyList(),
    val rating: Float? = null,
    val certification: String? = null,
    val reason: String,
    val reasonTitleKey: String? = null,
    val isDiscovery: Boolean = false,
    val scoreParts: List<CurioScorePart> = emptyList(),
    val trailerHint: String? = null,
    val reasonPoster: String? = null,
)

@Serializable
data class CurioShelf(
    val view: CurioView,
    val mood: CurioMoodId? = null,
    val picks: List<CurioPick> = emptyList(),
    val subtitle: String? = null,
)

@Serializable
data class CurioPicks(
    val profileId: Int,
    val builtAtMs: Long,
    val coldStart: Boolean,
    val shelves: List<CurioShelf> = emptyList(),
)

@Serializable
data class CurioTasteBar(val label: String, val share: Float)

@Serializable
data class CurioTastePerson(val name: String, val photo: String? = null)

@Serializable
data class CurioTasteSummary(
    val genres: List<CurioTasteBar> = emptyList(),
    val decades: List<CurioTasteBar> = emptyList(),
    val languages: List<CurioTasteBar> = emptyList(),
    val people: List<CurioTastePerson> = emptyList(),
    val lately: String? = null,
)

@Serializable
data class CurioHealth(
    val shown: Int,
    val opened: Int,
    val played: Int,
    val finished: Int,
    val rated: Int,
    val hidden: Int,
)

@Serializable
enum class CurioRating { Loved, Liked, NotForMe, Cleared }

@Serializable
enum class CurioBuildState { Idle, Building, Failed }

@Serializable
enum class CurioDiceEra { Seventies, Eighties, Nineties, TwoThousands, TwentyTens, Recent }

@Serializable
enum class CurioDiceLength { Under90, From90To120, Over120 }

@Serializable
data class CurioDiceFilter(
    val genre: String? = null,
    val era: CurioDiceEra? = null,
    val length: CurioDiceLength? = null,
    val kind: CurioTitleKind? = CurioTitleKind.Movie,
    val mood: CurioMoodId? = null,
    val anime: Boolean = false,
)

@Serializable
data class CurioDiceLoosen(val field: String, val matchesIfLoosened: Int)

@Serializable
data class CurioDiceResult(
    val pick: CurioPick? = null,
    val backups: List<CurioPick> = emptyList(),
    val matchCount: Int = 0,
    val loosen: CurioDiceLoosen? = null,
)

data class CurioRatedTitle(val key: String, val name: String, val poster: String?)

interface CurioPicksSource {
    val picks: Flow<CurioPicks?>
    val buildState: Flow<CurioBuildState>
    val taste: Flow<CurioTasteSummary?>
    val health: Flow<CurioHealth?>
    fun ratingOf(key: String): Flow<CurioRating?>
    suspend fun rate(key: String, rating: CurioRating)
    fun reportShown(keys: List<String>)
    fun reportOpened(key: String)
    fun requestRebuild()
    suspend fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult
    fun diceMatches(filter: CurioDiceFilter): Int
    fun diceGenres(): List<String>
    fun diceSample(filter: CurioDiceFilter, limit: Int): List<CurioPick> = emptyList()
    fun ratedTitles(keys: List<String>): List<CurioRatedTitle> = emptyList()
}

interface CurioSettingsSource {
    val askAfterWatching: Flow<Boolean>
    val traktImport: Flow<Boolean>
    val traktExport: Flow<Boolean>
    val traktConnected: Flow<Boolean>
    val trackersExport: Flow<Boolean>
    val otherTrackers: Flow<List<String>>
    suspend fun setTrackersExport(on: Boolean)
    suspend fun setAskAfterWatching(on: Boolean)
    suspend fun setTraktImport(on: Boolean)
    suspend fun setTraktExport(on: Boolean)
    val lastMood: Flow<CurioMoodId>
    suspend fun setLastMood(mood: CurioMoodId)
}
