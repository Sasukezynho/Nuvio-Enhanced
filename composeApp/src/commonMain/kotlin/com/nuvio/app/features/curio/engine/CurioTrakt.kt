package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import com.nuvio.app.features.addons.httpPostJsonWithHeaders
import com.nuvio.app.features.curio.CurioReaction
import com.nuvio.app.features.curio.CurioStore
import com.nuvio.app.features.curio.contract.CurioRating
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.trakt.TraktAuthRepository
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Instant

object TraktRatingMap {
    fun toTrakt(rating: CurioRating): Int? = when (rating) {
        CurioRating.Loved -> 9
        CurioRating.Liked -> 7
        CurioRating.NotForMe -> 3
        CurioRating.Cleared -> null
    }

    fun fromTrakt(stars: Int): CurioRating? = when (stars) {
        in 8..10 -> CurioRating.Loved
        in 6..7 -> CurioRating.Liked
        in 1..4 -> CurioRating.NotForMe
        else -> null
    }

    fun remoteWins(localAt: Long?, remoteAt: Long): Boolean = localAt == null || remoteAt > localAt
    fun isPermanentRefusal(httpCode: Int): Boolean = httpCode in 400..499 && httpCode != 408 && httpCode != 429
}

@Serializable
private data class TraktIdsDto(val imdb: String? = null, val tmdb: Int? = null)

@Serializable
private data class TraktMediaItemDto(val title: String? = null, val year: Int? = null, val ids: TraktIdsDto? = null)

@Serializable
private data class TraktRatingRowDto(
    val rating: Int? = null,
    @SerialName("rated_at") val ratedAt: String? = null,
    val movie: TraktMediaItemDto? = null,
    val show: TraktMediaItemDto? = null,
)

@Serializable
private data class TraktRatingMediaReqDto(val ids: TraktIdsDto, val rating: Int? = null)

@Serializable
private data class TraktRatingsReqDto(
    val movies: List<TraktRatingMediaReqDto>? = null,
    val shows: List<TraktRatingMediaReqDto>? = null,
)

object CurioTraktRecommendations : TraktRecommendations {
    private const val BASE = "https://api.trakt.tv"
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun recommended(): List<TraktPick> {
        TraktAuthRepository.ensureLoaded()
        if (!TraktAuthRepository.isAuthenticated.value) return emptyList()
        val headers = runCatching {
            TraktAuthRepository.authorizedHeaders(ProfileRepository.activeProfileId)
        }.getOrNull().orEmpty()
        if (headers.isEmpty()) return emptyList()

        val movies = runCatching {
            val raw = httpGetTextWithHeaders("$BASE/recommendations/movies?limit=40", headers)
            json.decodeFromString<List<TraktMediaItemDto>>(raw)
        }.getOrNull().orEmpty()
        val shows = runCatching {
            val raw = httpGetTextWithHeaders("$BASE/recommendations/shows?limit=40", headers)
            json.decodeFromString<List<TraktMediaItemDto>>(raw)
        }.getOrNull().orEmpty()

        return movies.mapNotNull { m ->
            val ids = m.ids ?: return@mapNotNull null
            TraktPick(TitleKind.Movie, ids.imdb, ids.tmdb, m.title ?: return@mapNotNull null, m.year)
        } + shows.mapNotNull { s ->
            val ids = s.ids ?: return@mapNotNull null
            TraktPick(TitleKind.Series, ids.imdb, ids.tmdb, s.title ?: return@mapNotNull null, s.year)
        }
    }
}

object CurioTraktSync {
    private const val BASE = "https://api.trakt.tv"
    private const val MAX_ATTEMPTS = 6

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val importedLock = SynchronizedObject()
    private val imported = mutableMapOf<String, Long>()
    private val flushMutex = Mutex()

    suspend fun enqueue(key: String, rating: CurioRating, ratedAt: Long? = null) {
        if (ratedAt != null) {
            val skip = synchronized(importedLock) {
                if (imported[key] == ratedAt) {
                    imported.remove(key)
                    true
                } else false
            }
            if (skip) return
        }
        if (!CurioStore.traktExport.value || !connected()) return
        CurioStore.enqueueTrakt(key, if (rating == CurioRating.Cleared) null else rating.name)
        flushQueue()
    }

    suspend fun flushQueue() = flushMutex.withLock {
        if (!CurioStore.traktExport.value || !connected()) return@withLock
        val headers = runCatching {
            TraktAuthRepository.authorizedHeaders(ProfileRepository.activeProfileId)
        }.getOrNull().orEmpty()
        if (headers.isEmpty()) return@withLock

        val queue = CurioStore.state.value.traktQueue.orEmpty().filter { it.attempts < MAX_ATTEMPTS }
        for (item in queue) {
            val body = bodyFor(item) ?: run {
                CurioStore.dropTrakt(listOf(item.key))
                continue
            }
            val stars = item.rating?.let { name ->
                runCatching { CurioRating.valueOf(name) }.getOrNull()?.let(TraktRatingMap::toTrakt)
            }
            val endpoint = if (stars == null) "$BASE/sync/ratings/remove" else "$BASE/sync/ratings"
            val result = runCatching {
                httpPostJsonWithHeaders(endpoint, json.encodeToString(body), headers)
            }
            if (result.isSuccess) {
                CurioStore.dropTrakt(listOf(item.key))
            } else {
                CurioStore.bumpTraktAttempts(listOf(item.key))
            }
        }
        val stale = CurioStore.state.value.traktQueue.orEmpty().filter { it.attempts >= MAX_ATTEMPTS }.map { it.key }
        if (stale.isNotEmpty()) CurioStore.dropTrakt(stale)
    }

    suspend fun importRatings(): Int {
        if (!CurioStore.traktImport.value || !connected()) return 0
        val headers = runCatching {
            TraktAuthRepository.authorizedHeaders(ProfileRepository.activeProfileId)
        }.getOrNull().orEmpty()
        if (headers.isEmpty()) return 0

        var changed = 0
        val current = CurioStore.state.value
        val times = current.ratedAt.orEmpty()
        val queued = current.traktQueue.orEmpty().mapTo(HashSet()) { it.key }

        for ((type, kind) in listOf("movies" to TitleKind.Movie, "shows" to TitleKind.Series)) {
            val rows = runCatching {
                val raw = httpGetTextWithHeaders("$BASE/sync/ratings/$type?limit=1000", headers)
                json.decodeFromString<List<TraktRatingRowDto>>(raw)
            }.getOrNull().orEmpty()
            for (row in rows) {
                val stars = row.rating ?: continue
                val rating = TraktRatingMap.fromTrakt(stars) ?: continue
                val ids = (row.movie?.ids ?: row.show?.ids) ?: continue
                val key = keyOf(kind, ids) ?: continue
                if (key in queued) continue
                val remoteAt = row.ratedAt?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() } ?: continue
                val localHas = key in current.loved || key in current.liked || key in current.dismissed
                val localAt = if (localHas) times[key] ?: 0L else null
                if (!TraktRatingMap.remoteWins(localAt, remoteAt)) continue
                val already = when (rating) {
                    CurioRating.Loved -> key in current.loved
                    CurioRating.Liked -> key in current.liked
                    else -> key in current.dismissed
                }
                if (already) continue
                val reaction = when (rating) {
                    CurioRating.Loved -> CurioReaction.Loved
                    CurioRating.Liked -> CurioReaction.Liked
                    else -> CurioReaction.Hidden
                }
                synchronized(importedLock) { imported[key] = remoteAt }
                CurioStore.react(key, reaction, at = remoteAt)
                changed++
            }
        }
        return changed
    }

    private fun connected(): Boolean {
        TraktAuthRepository.ensureLoaded()
        return TraktAuthRepository.isAuthenticated.value
    }

    private fun keyOf(kind: TitleKind, ids: TraktIdsDto): String? = when {
        !ids.imdb.isNullOrBlank() -> TitleKeys.imdbKey(kind, ids.imdb)
        ids.tmdb != null -> TitleKeys.tmdbKey(kind, ids.tmdb)
        else -> null
    }

    private fun bodyFor(item: CurioStore.TraktQueueItem): TraktRatingsReqDto? {
        val kind = TitleKeys.kindOf(item.key) ?: return null
        val id = TitleKeys.idOf(item.key)
        val ids = when {
            TitleKeys.isImdb(id) -> TraktIdsDto(imdb = id)
            id.startsWith("tmdb:") -> TraktIdsDto(tmdb = id.removePrefix("tmdb:").toIntOrNull() ?: return null)
            else -> return null
        }
        val stars = item.rating?.let { name ->
            runCatching { CurioRating.valueOf(name) }.getOrNull()?.let(TraktRatingMap::toTrakt)
        }
        val media = TraktRatingMediaReqDto(ids = ids, rating = stars)
        return if (kind == TitleKind.Movie) TraktRatingsReqDto(movies = listOf(media)) else TraktRatingsReqDto(shows = listOf(media))
    }
}
