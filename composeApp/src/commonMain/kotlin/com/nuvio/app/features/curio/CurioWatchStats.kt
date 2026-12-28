package com.nuvio.app.features.curio

import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry

data class CurioGenreShare(
    val genre: String,
    val titles: Int,
    val share: Float,
    val examples: List<CurioGenreTitle> = emptyList(),
)

data class CurioGenreTitle(val name: String, val poster: String?)

data class CurioWatchStats(
    val movieWatchedMs: Long,
    val seriesWatchedMs: Long,
    val titlesWatched: Int,
    val episodesWatched: Int,
    val genres: List<CurioGenreShare>,
    val othersShare: Float,
    val titlesWithGenres: Int,
    val xp: Long,
    val level: Int,
) {
    val totalWatchedMs: Long get() = movieWatchedMs + seriesWatchedMs
    val movieShare: Float
        get() = if (totalWatchedMs <= 0L) 0f else movieWatchedMs.toFloat() / totalWatchedMs
    val seriesShare: Float
        get() = if (totalWatchedMs <= 0L) 0f else seriesWatchedMs.toFloat() / totalWatchedMs
    val levelFloorXp: Long get() = CurioLevels.xpToReach(level)
    val nextLevelXp: Long get() = CurioLevels.xpToReach(level + 1)
    val levelProgress: Float
        get() {
            val span = nextLevelXp - levelFloorXp
            return if (span <= 0L) 0f else ((xp - levelFloorXp).toFloat() / span).coerceIn(0f, 1f)
        }
}

object CurioLevels {
    const val XP_PER_MINUTE = 1L
    const val XP_PER_FINISHED_TITLE = 25L

    fun xpToReach(level: Int): Long = if (level <= 1) 0L else 100L * (level - 1) * level

    fun levelFor(xp: Long): Int {
        var level = 1
        while (xpToReach(level + 1) <= xp) level++
        return level
    }
}

val CURIO_LEVEL_TITLE_STARTS: List<Int> = listOf(1, 3, 5, 10, 15, 20, 30, 40, 50)

fun curioXpToReach(level: Int): Long = CurioLevels.xpToReach(level)

fun curioLevelTitleIndex(level: Int): Int =
    CURIO_LEVEL_TITLE_STARTS.indexOfLast { level >= it }.coerceAtLeast(0)

internal const val CURIO_STATS_WATCHED_FRACTION = 0.8f
private const val GENRE_EXAMPLES = 12
private const val CURIO_STATS_GENRE_SLICES = 7
private const val CURIO_STATS_MINUTE_MS = 60_000L
private const val CURIO_STATS_FALLBACK_MOVIE_MINUTES = 115L
private const val CURIO_STATS_FALLBACK_EPISODE_MINUTES = 42L
private const val CURIO_SERIES_MIN_ENGAGED_EPISODES = 2

data class CurioTitleRuntimes(
    val movieRuntimeMinutes: Int? = null,
    val episodeRuntimeMinutes: Map<Pair<Int, Int>, Int> = emptyMap(),
    val genres: List<String> = emptyList(),
    val poster: String? = null,
)

enum class CurioTrait { Balanced, FilmFan, SeriesDevotee, BingeReady, WideTaste }

fun curioTraitsOf(stats: CurioWatchStats): List<CurioTrait> = buildList {
    if (stats.totalWatchedMs > 0L) {
        when {
            stats.movieShare >= 0.7f -> add(CurioTrait.FilmFan)
            stats.seriesShare >= 0.7f -> add(CurioTrait.SeriesDevotee)
            stats.movieShare in 0.35f..0.65f -> add(CurioTrait.Balanced)
        }
    }
    if (stats.episodesWatched >= 10) add(CurioTrait.BingeReady)
    if (stats.genres.size >= 5) add(CurioTrait.WideTaste)
}.take(3)

fun curioContentKind(type: String?): String? = when (type?.trim()?.lowercase()) {
    "movie", "film" -> "movie"
    "series", "show", "tv", "tvshow", "anime" -> "series"
    else -> null
}

private fun String?.isCurioUrlLike(): Boolean {
    val value = this?.trim()?.lowercase().orEmpty()
    return value.startsWith("http://") || value.startsWith("https://") ||
        value.startsWith("rtmp://") || value.startsWith("rtsp://") ||
        value.endsWith(".m3u") || value.endsWith(".m3u8")
}

private fun WatchProgressEntry.curioActivityKey(): String? {
    val kind = curioContentKind(contentType) ?: return null
    if (!(kind == "movie" || (kind == "series" && seasonNumber != null && episodeNumber != null))) return null
    val id = parentMetaId.trim().takeIf { it.isNotBlank() } ?: return null
    return "$kind:$id:${seasonNumber ?: -1}:${episodeNumber ?: -1}"
}

private fun WatchedItem.curioActivityKey(): String? {
    val kind = curioContentKind(type) ?: return null
    if (!(kind == "movie" || (kind == "series" && season != null && episode != null))) return null
    val id = id.trim().takeIf { it.isNotBlank() } ?: return null
    return "$kind:$id:${season ?: -1}:${episode ?: -1}"
}

private fun curioFallbackDurationMs(kind: String?, isEpisode: Boolean): Long = when {
    kind == "movie" && !isEpisode -> CURIO_STATS_FALLBACK_MOVIE_MINUTES * CURIO_STATS_MINUTE_MS
    kind == "series" && isEpisode -> CURIO_STATS_FALLBACK_EPISODE_MINUTES * CURIO_STATS_MINUTE_MS
    else -> 0L
}

private fun WatchProgressEntry.curioTrackedDurationMs(): Long {
    val isEpisode = seasonNumber != null && episodeNumber != null
    val effectiveDurationMs = if (durationMs > 0L) durationMs else curioFallbackDurationMs(curioContentKind(contentType), isEpisode)
    if (effectiveDurationMs <= 0L) return lastPositionMs.coerceAtLeast(0L)
    if (isEffectivelyCompleted) return effectiveDurationMs
    if (lastPositionMs > 0L) return lastPositionMs.coerceIn(0L, effectiveDurationMs)
    val explicitPercent = normalizedProgressPercent ?: return 0L
    return (effectiveDurationMs * (explicitPercent / 100f)).toLong().coerceIn(0L, effectiveDurationMs)
}

private fun WatchedItem.curioEstimatedDurationMs(runtimesByTitleKey: Map<String, CurioTitleRuntimes>): Long {
    val kind = curioContentKind(type) ?: return 0L
    val facts = runtimesByTitleKey["$kind:${id.trim()}"]
    val minutes = when {
        kind == "movie" && season == null && episode == null ->
            facts?.movieRuntimeMinutes?.toLong() ?: CURIO_STATS_FALLBACK_MOVIE_MINUTES
        kind == "series" && season != null && episode != null ->
            facts?.episodeRuntimeMinutes?.get(season to episode)?.toLong() ?: CURIO_STATS_FALLBACK_EPISODE_MINUTES
        else -> return 0L
    }
    return minutes * CURIO_STATS_MINUTE_MS
}

fun curioProfileEntries(progress: List<WatchProgressEntry>): List<WatchProgressEntry> = progress
    .filter { curioContentKind(it.contentType) != null && !it.parentMetaId.isCurioUrlLike() && !it.title.isCurioUrlLike() }
    .distinctBy { listOf(it.contentType, it.parentMetaId, it.videoId, it.seasonNumber, it.episodeNumber).joinToString("|") }

private fun WatchedItem.isCurioProfileContent(): Boolean =
    curioContentKind(type) != null && !id.isCurioUrlLike() && !name.isCurioUrlLike()

data class CurioTypeBalance(
    val movieTitleIds: Set<String>,
    val seriesTitleIds: Set<String>,
) {
    val titleTotal: Int get() = movieTitleIds.size + seriesTitleIds.size
    val titleKeys: List<String> =
        movieTitleIds.map { id -> "movie:$id" } + seriesTitleIds.map { id -> "series:$id" }
}

fun curioTypeBalance(
    entries: List<WatchProgressEntry>,
    watchedItems: List<WatchedItem>,
    fullyWatchedSeriesIds: Set<String>,
): CurioTypeBalance {
    val watchedMovieIds = mutableSetOf<String>()
    val completedSeriesIds = mutableSetOf<String>()
    val engagedEpisodesBySeries = mutableMapOf<String, MutableSet<String>>()

    watchedItems.filter { it.isCurioProfileContent() }.forEach { item ->
        val id = item.id.trim().takeIf { it.isNotBlank() } ?: return@forEach
        when (curioContentKind(item.type)) {
            "movie" -> if (item.season == null && item.episode == null) watchedMovieIds += id
            "series" -> {
                if (item.season != null && item.episode != null) {
                    engagedEpisodesBySeries.getOrPut(id) { mutableSetOf() } += "${item.season}:${item.episode}"
                } else if (!item.type.equals("tv", ignoreCase = true)) {
                    completedSeriesIds += id
                }
                if (id in fullyWatchedSeriesIds || "series:$id" in fullyWatchedSeriesIds) completedSeriesIds += id
            }
        }
    }
    entries.forEach { entry ->
        val id = entry.parentMetaId.trim().takeIf { it.isNotBlank() } ?: return@forEach
        when (curioContentKind(entry.contentType)) {
            "movie" -> if (entry.isEffectivelyCompleted) watchedMovieIds += id
            "series" -> {
                val season = entry.seasonNumber
                val episode = entry.episodeNumber
                if (season != null && episode != null && entry.curioTrackedDurationMs() > 0L) {
                    engagedEpisodesBySeries.getOrPut(id) { mutableSetOf() } += "$season:$episode"
                }
            }
        }
    }

    val engagedSeriesIds = completedSeriesIds + engagedEpisodesBySeries
        .filterValues { episodes -> episodes.size >= CURIO_SERIES_MIN_ENGAGED_EPISODES }
        .keys
    return CurioTypeBalance(watchedMovieIds.toSet(), engagedSeriesIds.toSet())
}

fun buildCurioWatchStats(
    progress: List<WatchProgressEntry>,
    genresById: Map<String, List<String>>,
    watchedItems: List<WatchedItem> = emptyList(),
    runtimesByTitleKey: Map<String, CurioTitleRuntimes> = emptyMap(),
    libraryItems: List<LibraryItem> = emptyList(),
    fullyWatchedSeriesIds: Set<String> = emptySet(),
): CurioWatchStats {
    val entries = curioProfileEntries(progress)
    val (movieMs, seriesMs) = curioWatchTime(entries, watchedItems, runtimesByTitleKey)

    val watched = entries.filter { it.progressFraction >= CURIO_STATS_WATCHED_FRACTION || it.isEffectivelyCompleted }
    val typeBalance = curioTypeBalance(entries, watchedItems, fullyWatchedSeriesIds)
    val profileWatchedItems = watchedItems.filter { it.isCurioProfileContent() }
    val episodesWatched = profileWatchedItems
        .filter { curioContentKind(it.type) == "series" && it.season != null && it.episode != null }
        .mapTo(HashSet()) { Triple(it.id.trim(), it.season, it.episode) }
        .size

    val libraryGenresByKey = HashMap<String, List<String>>()
    libraryItems.forEach { item ->
        val kind = curioContentKind(item.type) ?: return@forEach
        if (item.id.isCurioUrlLike() || item.name.isCurioUrlLike()) return@forEach
        val genres = curioCleanGenres(item.genres)
        if (genres.isNotEmpty()) libraryGenresByKey["$kind:${item.id.trim()}"] = genres
    }

    val nameAndPoster = HashMap<String, CurioGenreTitle>()
    fun note(key: String, name: String, poster: String?) {
        val art = poster?.takeIf { it.isNotBlank() }
        val known = nameAndPoster[key]
        when {
            known == null -> nameAndPoster[key] = CurioGenreTitle(name, art)
            known.poster == null && art != null -> nameAndPoster[key] = known.copy(poster = art)
        }
    }
    progress.forEach { p ->
        val kind = curioContentKind(p.contentType) ?: return@forEach
        if (p.title.isNotBlank()) note("$kind:${p.parentMetaId.trim()}", p.title, p.poster)
    }
    watchedItems.forEach { w ->
        val kind = curioContentKind(w.type) ?: return@forEach
        if (w.name.isNotBlank()) note("$kind:${w.id.trim()}", w.name, w.poster)
    }
    libraryItems.forEach { item ->
        val kind = curioContentKind(item.type) ?: return@forEach
        if (item.name.isNotBlank()) note("$kind:${item.id.trim()}", item.name, item.poster)
    }
    for ((key, facts) in runtimesByTitleKey) {
        val known = nameAndPoster[key] ?: continue
        val art = facts.poster?.takeIf { it.isNotBlank() } ?: continue
        if (known.poster == null) nameAndPoster[key] = known.copy(poster = art)
    }

    val tags = HashMap<String, Int>()
    val keysByGenre = HashMap<String, MutableList<String>>()
    var titlesWithGenres = 0
    for (key in typeBalance.titleKeys) {
        val genres = libraryGenresByKey[key]
            ?: runtimesByTitleKey[key]?.genres?.takeIf { it.isNotEmpty() }
            ?: genresById[key.substringAfter(':').lowercase()]?.let(::curioCleanGenres)
            ?: continue
        if (genres.isEmpty()) continue
        titlesWithGenres++
        for (genre in genres) {
            tags[genre] = (tags[genre] ?: 0) + 1
            keysByGenre.getOrPut(genre) { ArrayList() } += key
        }
    }

    val totalTags = tags.values.sum()
    val ranked = tags.entries.sortedWith(
        compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key },
    )
    val top = if (totalTags == 0) emptyList() else ranked
        .take(CURIO_STATS_GENRE_SLICES)
        .map { (genre, titles) ->
            CurioGenreShare(
                genre = genre,
                titles = titles,
                share = titles.toFloat() / totalTags,
                examples = keysByGenre[genre].orEmpty()
                    .mapNotNull { nameAndPoster[it] }
                    .sortedBy { it.poster == null }
                    .take(GENRE_EXAMPLES),
            )
        }
    val othersShare = if (totalTags == 0) 0f else (1f - top.sumOf { it.share.toDouble() }.toFloat()).coerceAtLeast(0f)

    val minutes = (movieMs + seriesMs) / 60_000L
    val xp = minutes * CurioLevels.XP_PER_MINUTE + watched.size.toLong() * CurioLevels.XP_PER_FINISHED_TITLE

    return CurioWatchStats(
        movieWatchedMs = movieMs,
        seriesWatchedMs = seriesMs,
        titlesWatched = typeBalance.titleTotal,
        episodesWatched = episodesWatched,
        genres = top,
        othersShare = othersShare,
        titlesWithGenres = titlesWithGenres,
        xp = xp,
        level = CurioLevels.levelFor(xp),
    )
}

fun curioCleanGenres(genres: List<String>): List<String> = genres
    .flatMap { genre -> genre.split('&') }
    .map { genre -> genre.trim() }
    .filter { genre -> genre.isNotBlank() }
    .map { genre -> CURIO_GENRE_ALIASES[genre.lowercase()] ?: genre }
    .distinctBy { genre -> genre.lowercase() }

private val CURIO_GENRE_ALIASES = mapOf(
    "sci-fi" to "Science Fiction",
    "sci fi" to "Science Fiction",
    "scifi" to "Science Fiction",
    "science-fiction" to "Science Fiction",
    "science fiction" to "Science Fiction",
)

private fun curioWatchTime(
    entries: List<WatchProgressEntry>,
    watchedItems: List<WatchedItem>,
    runtimesByTitleKey: Map<String, CurioTitleRuntimes>,
): Pair<Long, Long> {
    val durationByKey = HashMap<String, Long>()
    entries.forEach { entry ->
        val key = entry.curioActivityKey() ?: return@forEach
        val durationMs = entry.curioTrackedDurationMs()
        if (durationMs > (durationByKey[key] ?: 0L)) durationByKey[key] = durationMs
    }
    val seenWatchedKeys = HashSet<String>()
    watchedItems.filter { it.isCurioProfileContent() }.forEach { item ->
        val key = item.curioActivityKey() ?: return@forEach
        if (!seenWatchedKeys.add(key)) return@forEach
        val durationMs = item.curioEstimatedDurationMs(runtimesByTitleKey)
        if (durationMs > (durationByKey[key] ?: 0L)) durationByKey[key] = durationMs
    }
    var movieMs = 0L
    var seriesMs = 0L
    durationByKey.forEach { (key, durationMs) ->
        when (key.substringBefore(':')) {
            "movie" -> movieMs += durationMs
            "series" -> seriesMs += durationMs
        }
    }
    return movieMs to seriesMs
}
