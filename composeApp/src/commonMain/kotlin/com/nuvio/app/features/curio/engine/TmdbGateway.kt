package com.nuvio.app.features.curio.engine

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
data class PartialTitle(
    val tmdbId: Int,
    val kind: TitleKind,
    val name: String,
    val year: Int? = null,
    val genres: List<Int> = emptyList(),
    val voteAverage: Float = 0f,
    val voteCount: Int = 0,
    val popularity: Float = 0f,
    val language: String? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val overview: String? = null,
    val adult: Boolean = false,
) {
    fun toFacts(): TitleFacts = TitleFacts(
        key = TitleKeys.tmdbKey(kind, tmdbId),
        kind = kind,
        tmdbId = tmdbId,
        name = name,
        year = year,
        genres = Genres.normalize(genres),
        originalLanguage = language,
        voteAverage = voteAverage,
        voteCount = voteCount,
        popularity = popularity,
        poster = poster,
        backdrop = backdrop,
        overview = overview,
        adult = adult,
        partial = true,
    )
}

data class DiscoverQuery(
    val genres: List<Int> = emptyList(),
    val allGenres: Boolean = false,
    val keywords: List<Int> = emptyList(),
    val people: List<Int> = emptyList(),
    val language: String? = null,
    val fromDate: String? = null,
    val toDate: String? = null,
    val minVotes: Int? = null,
    val minRating: Float? = null,
    val withoutGenres: List<Int> = emptyList(),
    val sortBy: String = "vote_average.desc",
    val page: Int = 1,
) {
    fun cacheKey(kind: TitleKind): String =
        "d:${kind.key}:g${genres.joinToString(",")}${if (allGenres) "&" else "|"}k${keywords.joinToString(",")}" +
            ":p${people.joinToString(",")}:l$language:f$fromDate:t$toDate:v$minVotes:r$minRating:w${withoutGenres.joinToString(",")}:s$sortBy:n$page"
}

interface TmdbGateway {
    suspend fun full(kind: TitleKind, tmdbId: Int): TitleFacts?
    suspend fun recommendations(kind: TitleKind, tmdbId: Int): List<PartialTitle>
    suspend fun discover(kind: TitleKind, query: DiscoverQuery): List<PartialTitle>
    suspend fun trending(kind: TitleKind): List<PartialTitle>
    suspend fun keywordId(name: String): Int?
    suspend fun fetchLogoUrl(kind: TitleKind, tmdbId: Int): String? = null
    suspend fun fetchBackdropUrl(kind: TitleKind, tmdbId: Int): String? = null
}

object KtorTmdbGateway : TmdbGateway {
    private const val BASE = "https://api.themoviedb.org/3"
    private const val MAX_PARALLEL = 4
    private const val MIN_GAP_MS = 33L

    private val log = Logger.withTag("CurioTmdb")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val permits = Semaphore(MAX_PARALLEL)
    private val spacing = Mutex()
    private var lastCallAt = 0L
    private var failures = 0

    private fun apiKey(): String = TmdbSettingsRepository.effectiveApiKey()

    private fun url(path: String, params: Map<String, String?> = emptyMap()): String {
        val key = apiKey()
        val queryParts = buildList {
            add("api_key=${key.encodeURLParameter()}")
            params.forEach { (k, v) ->
                if (!v.isNullOrBlank()) add("$k=${v.encodeURLParameter()}")
            }
        }
        return "$BASE/$path?${queryParts.joinToString("&")}"
    }

    private suspend inline fun <reified T> get(path: String, params: Map<String, String?> = emptyMap()): T? {
        if (apiKey().isBlank()) return null
        return permits.withPermit {
            spacing.withLock {
                val now = Clock.System.now().toEpochMilliseconds()
                val wait = lastCallAt + MIN_GAP_MS - now
                if (wait > 0L) delay(wait)
                lastCallAt = Clock.System.now().toEpochMilliseconds()
            }
            try {
                val payload = httpGetText(url(path, params))
                json.decodeFromString<T>(payload)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (failures++ < 8) log.w { "TMDB call failed ($path): ${e.message}" }
                null
            }
        }
    }

    override suspend fun full(kind: TitleKind, tmdbId: Int): TitleFacts? {
        val path = if (kind == TitleKind.Movie) "movie/$tmdbId" else "tv/$tmdbId"
        val append = if (kind == TitleKind.Movie) {
            "external_ids,keywords,credits,release_dates"
        } else {
            "external_ids,keywords,aggregate_credits,content_ratings"
        }
        val response = get<TmdbFullDto>(path, mapOf("append_to_response" to append)) ?: return null
        return toFacts(kind, response)
    }

    override suspend fun recommendations(kind: TitleKind, tmdbId: Int): List<PartialTitle> {
        val path = if (kind == TitleKind.Movie) "movie/$tmdbId/recommendations" else "tv/$tmdbId/recommendations"
        return get<TmdbListDto>(path)?.results.orEmpty().mapNotNull { it.toPartial(kind) }
    }

    override suspend fun discover(kind: TitleKind, query: DiscoverQuery): List<PartialTitle> {
        val genres = (if (kind == TitleKind.Series) query.genres.map(::tvGenre) else query.genres).distinct()
        val without = (if (kind == TitleKind.Series) query.withoutGenres.map(::tvGenre) else query.withoutGenres).distinct()
        val joinGenres = genres.joinToString(if (query.allGenres) "," else "|").ifBlank { null }
        val keywords = query.keywords.joinToString("|").ifBlank { null }
        val path = if (kind == TitleKind.Movie) "discover/movie" else "discover/tv"
        val params = buildMap<String, String?> {
            put("page", query.page.toString())
            put("sort_by", query.sortBy)
            put("vote_count.gte", query.minVotes?.toString())
            put("with_genres", joinGenres)
            put("vote_average.gte", query.minRating?.toString())
            put("with_original_language", query.language)
            put("with_keywords", keywords)
            put("without_genres", without.joinToString(",").ifBlank { null })
            if (kind == TitleKind.Movie) {
                put("primary_release_date.gte", query.fromDate)
                put("primary_release_date.lte", query.toDate)
                put("with_people", query.people.joinToString("|").ifBlank { null })
            } else {
                put("first_air_date.gte", query.fromDate)
                put("first_air_date.lte", query.toDate)
            }
        }
        return get<TmdbListDto>(path, params)?.results.orEmpty().mapNotNull { it.toPartial(kind) }
    }

    override suspend fun trending(kind: TitleKind): List<PartialTitle> {
        val type = if (kind == TitleKind.Movie) "movie" else "tv"
        return get<TmdbListDto>("trending/$type/month")?.results.orEmpty().mapNotNull { it.toPartial(kind) }
    }

    override suspend fun keywordId(name: String): Int? {
        val rows = get<TmdbKeywordSearchDto>("search/keyword", mapOf("query" to name))?.results.orEmpty()
        return (rows.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: rows.firstOrNull())?.id
    }

    override suspend fun fetchLogoUrl(kind: TitleKind, tmdbId: Int): String? {
        val path = if (kind == TitleKind.Movie) "movie/$tmdbId/images" else "tv/$tmdbId/images"
        val logos = get<TmdbImagesDto>(path)?.logos.orEmpty()
        val chosen = logos.firstOrNull { it.iso6391 == "en" } ?: logos.firstOrNull()
        return chosen?.filePath?.let(Art::logo)
    }

    override suspend fun fetchBackdropUrl(kind: TitleKind, tmdbId: Int): String? {
        val path = if (kind == TitleKind.Movie) "movie/$tmdbId/images" else "tv/$tmdbId/images"
        val backdrops = get<TmdbImagesDto>(path)?.backdrops.orEmpty()
        val chosen = backdrops.firstOrNull { it.iso6391 == null || it.iso6391 == "en" } ?: backdrops.firstOrNull()
        return chosen?.filePath?.let(Art::backdrop)
    }

    private fun tvGenre(id: Int): Int = when (id) {
        Genres.SCIFI, Genres.FANTASY -> 10765
        Genres.ACTION, Genres.ADVENTURE -> 10759
        Genres.WAR -> 10768
        else -> id
    }

    private fun TmdbListItemDto.toPartial(kind: TitleKind): PartialTitle? {
        val display = (if (kind == TitleKind.Movie) title else name) ?: originalTitle ?: originalName ?: return null
        return PartialTitle(
            tmdbId = id,
            kind = kind,
            name = display,
            year = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull(),
            genres = genreIds.orEmpty(),
            voteAverage = (voteAverage ?: 0.0).toFloat(),
            voteCount = voteCount ?: 0,
            popularity = (popularity ?: 0.0).toFloat(),
            language = originalLanguage,
            poster = posterPath,
            backdrop = backdropPath,
            overview = overview,
            adult = adult ?: false,
        )
    }

    private fun toFacts(kind: TitleKind, r: TmdbFullDto): TitleFacts {
        val imdb = r.externalIds?.imdbId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val ref = TitleRef(kind, imdb = imdb, tmdb = r.id)
        val kw = (r.keywords?.keywords ?: r.keywords?.results).orEmpty().take(30)
        fun person(id: Int?, name: String?, path: String?) =
            if (id != null && !name.isNullOrBlank()) FactPerson(id, name, Art.person(path)) else null

        val directors: List<FactPerson>
        val writers: List<FactPerson>
        val cast: List<FactPerson>
        if (kind == TitleKind.Movie) {
            val crew = r.credits?.crew.orEmpty()
            directors = crew.filter { it.job == "Director" }.mapNotNull { person(it.id, it.name, it.profilePath) }.take(2)
            writers = crew.filter { it.job == "Screenplay" || it.job == "Writer" }.mapNotNull { person(it.id, it.name, it.profilePath) }.distinctBy { it.id }.take(2)
            cast = r.credits?.cast.orEmpty().mapNotNull { person(it.id, it.name, it.profilePath) }.take(5)
        } else {
            directors = r.createdBy.orEmpty().mapNotNull { person(it.id, it.name, it.profilePath) }.take(2)
            writers = emptyList()
            cast = r.aggregateCredits?.cast.orEmpty().mapNotNull { person(it.id, it.name, it.profilePath) }.take(5)
        }
        val cert = if (kind == TitleKind.Movie) {
            val byCountry = r.releaseDates?.results.orEmpty()
            val us = byCountry.firstOrNull { it.iso31661 == "US" }
            (us ?: byCountry.firstOrNull())?.releaseDates.orEmpty().firstOrNull { !it.certification.isNullOrBlank() }?.certification
        } else {
            val byCountry = r.contentRatings?.results.orEmpty()
            (byCountry.firstOrNull { it.iso31661 == "US" } ?: byCountry.firstOrNull())?.rating?.takeIf { it.isNotBlank() }
        }
        return TitleFacts(
            key = ref.key,
            kind = kind,
            tmdbId = r.id,
            imdbId = imdb,
            name = (if (kind == TitleKind.Movie) r.title else r.name) ?: "",
            year = (r.releaseDate ?: r.firstAirDate)?.take(4)?.toIntOrNull(),
            genres = Genres.normalize(r.genres.orEmpty().map { it.id }),
            keywordIds = kw.map { it.id },
            keywordNames = kw.map { it.name.orEmpty().lowercase() },
            directors = directors,
            writers = writers,
            cast = cast,
            originalLanguage = r.originalLanguage,
            countries = (r.productionCountries.orEmpty().mapNotNull { it.iso31661 } + r.originCountry.orEmpty()).distinct(),
            runtimeMinutes = if (kind == TitleKind.Movie) r.runtime else r.episodeRunTime?.firstOrNull(),
            voteAverage = (r.voteAverage ?: 0.0).toFloat(),
            voteCount = r.voteCount ?: 0,
            popularity = (r.popularity ?: 0.0).toFloat(),
            certification = cert,
            collectionId = r.belongsToCollection?.id,
            poster = r.posterPath,
            backdrop = r.backdropPath,
            overview = r.overview,
            adult = r.adult ?: false,
            partial = false,
        )
    }

    @Serializable
    private data class TmdbListDto(val results: List<TmdbListItemDto> = emptyList())

    @Serializable
    private data class TmdbListItemDto(
        val id: Int,
        val title: String? = null,
        val name: String? = null,
        @SerialName("original_title") val originalTitle: String? = null,
        @SerialName("original_name") val originalName: String? = null,
        @SerialName("release_date") val releaseDate: String? = null,
        @SerialName("first_air_date") val firstAirDate: String? = null,
        @SerialName("genre_ids") val genreIds: List<Int>? = null,
        @SerialName("vote_average") val voteAverage: Double? = null,
        @SerialName("vote_count") val voteCount: Int? = null,
        val popularity: Double? = null,
        @SerialName("original_language") val originalLanguage: String? = null,
        @SerialName("poster_path") val posterPath: String? = null,
        @SerialName("backdrop_path") val backdropPath: String? = null,
        val overview: String? = null,
        val adult: Boolean? = null,
    )

    @Serializable
    private data class TmdbKeywordSearchDto(val results: List<TmdbKeywordDto> = emptyList())

    @Serializable
    private data class TmdbKeywordDto(val id: Int, val name: String? = null)

    @Serializable
    private data class TmdbImagesDto(
        val logos: List<TmdbImageFileDto> = emptyList(),
        val backdrops: List<TmdbImageFileDto> = emptyList(),
    )

    @Serializable
    private data class TmdbImageFileDto(
        @SerialName("file_path") val filePath: String? = null,
        @SerialName("iso_639_1") val iso6391: String? = null,
    )

    @Serializable
    private data class TmdbFullDto(
        val id: Int,
        val title: String? = null,
        val name: String? = null,
        @SerialName("release_date") val releaseDate: String? = null,
        @SerialName("first_air_date") val firstAirDate: String? = null,
        val genres: List<TmdbGenreDto>? = null,
        val keywords: TmdbKeywordsContainerDto? = null,
        val credits: TmdbCreditsDto? = null,
        @SerialName("aggregate_credits") val aggregateCredits: TmdbCreditsDto? = null,
        @SerialName("created_by") val createdBy: List<TmdbPersonDto>? = null,
        @SerialName("external_ids") val externalIds: TmdbExternalIdsDto? = null,
        @SerialName("original_language") val originalLanguage: String? = null,
        @SerialName("production_countries") val productionCountries: List<TmdbCountryDto>? = null,
        @SerialName("origin_country") val originCountry: List<String>? = null,
        val runtime: Int? = null,
        @SerialName("episode_run_time") val episodeRunTime: List<Int>? = null,
        @SerialName("vote_average") val voteAverage: Double? = null,
        @SerialName("vote_count") val voteCount: Int? = null,
        val popularity: Double? = null,
        @SerialName("release_dates") val releaseDates: TmdbReleaseDatesDto? = null,
        @SerialName("content_ratings") val contentRatings: TmdbContentRatingsDto? = null,
        @SerialName("belongs_to_collection") val belongsToCollection: TmdbCollectionDto? = null,
        @SerialName("poster_path") val posterPath: String? = null,
        @SerialName("backdrop_path") val backdropPath: String? = null,
        val overview: String? = null,
        val adult: Boolean? = null,
    )

    @Serializable private data class TmdbGenreDto(val id: Int, val name: String? = null)
    @Serializable private data class TmdbKeywordsContainerDto(val keywords: List<TmdbKeywordDto>? = null, val results: List<TmdbKeywordDto>? = null)
    @Serializable private data class TmdbCreditsDto(val cast: List<TmdbPersonDto>? = null, val crew: List<TmdbPersonDto>? = null)
    @Serializable private data class TmdbPersonDto(val id: Int? = null, val name: String? = null, val job: String? = null, @SerialName("profile_path") val profilePath: String? = null)
    @Serializable private data class TmdbExternalIdsDto(@SerialName("imdb_id") val imdbId: String? = null)
    @Serializable private data class TmdbCountryDto(@SerialName("iso_3166_1") val iso31661: String? = null)
    @Serializable private data class TmdbReleaseDatesDto(val results: List<TmdbReleaseCountryDto>? = null)
    @Serializable private data class TmdbReleaseCountryDto(@SerialName("iso_3166_1") val iso31661: String? = null, @SerialName("release_dates") val releaseDates: List<TmdbReleaseCertDto>? = null)
    @Serializable private data class TmdbReleaseCertDto(val certification: String? = null)
    @Serializable private data class TmdbContentRatingsDto(val results: List<TmdbContentRatingDto>? = null)
    @Serializable private data class TmdbContentRatingDto(@SerialName("iso_3166_1") val iso31661: String? = null, val rating: String? = null)
    @Serializable private data class TmdbCollectionDto(val id: Int? = null)
}
