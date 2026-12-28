package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tracking.TrackingAnimeIdMapper
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository

class TmdbIdLookup : IdLookup {
    override suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int? =
        TmdbService.ensureTmdbId(imdb, if (kind == TitleKind.Movie) "movie" else "tv")?.toIntOrNull()

    override suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String? =
        TmdbService.tmdbToImdb(tmdb, if (kind == TitleKind.Movie) "movie" else "tv")

    override suspend fun kitsuToIds(kitsuId: String, kind: TitleKind): KitsuIds? {
        val numeric = kitsuId.toLongOrNull() ?: return null
        val mapped = TrackingAnimeIdMapper.animeImdbMapping("kitsu", numeric) ?: return null
        val imdb = mapped.imdb.trim().lowercase().takeIf { it.isNotEmpty() }
        val tmdb = imdb?.let { imdbToTmdb(it, kind) }
        return if (imdb == null && tmdb == null) null else KitsuIds(tmdb, imdb)
    }
}

object CurioHistoryReader {
    private class Acc(val kind: TitleKind, val id: String) {
        var progress = 0f
        var episodes = 0
        var last = 0L
    }

    fun read(nowMs: Long): List<RawWatched> {
        WatchProgressRepository.ensureLoaded()
        WatchedRepository.ensureLoaded()

        val rows = LinkedHashMap<String, Acc>()
        fun row(kind: TitleKind, id: String) =
            rows.getOrPut("${kind.key}:${id.trim().lowercase()}") { Acc(kind, id) }

        val progress = WatchProgressRepository.uiState.value.entries
        val finishedEpisodes = HashMap<String, HashSet<Pair<Int, Int>>>()
        for (p in progress) {
            if (p.parentMetaId.isBlank()) continue
            val kind = when {
                p.seasonNumber != null -> TitleKind.Series
                p.contentType.equals("movie", ignoreCase = true) -> TitleKind.Movie
                isSeriesType(p.contentType) -> TitleKind.Series
                else -> continue
            }
            val acc = row(kind, p.parentMetaId)
            val pct = p.progressFraction
            acc.progress = maxOf(acc.progress, if (p.isEffectivelyCompleted && pct < CurioWeights.FINISHED_FRACTION) 1f else pct)
            acc.last = maxOf(acc.last, p.lastUpdatedEpochMs)
            val s = p.seasonNumber
            val e = p.episodeNumber
            if (kind == TitleKind.Series && s != null && e != null && (pct >= CurioWeights.FINISHED_FRACTION || p.isEffectivelyCompleted)) {
                finishedEpisodes.getOrPut("${kind.key}:${p.parentMetaId.trim().lowercase()}") { HashSet() }.add(s to e)
            }
        }
        finishedEpisodes.forEach { (key, eps) -> rows[key]?.let { it.episodes = maxOf(it.episodes, eps.size) } }

        val unknownAge = nowMs - CurioWeights.UNKNOWN_WATCH_AGE_DAYS * TasteProfile.DAY_MS
        val watchedItems = WatchedRepository.uiState.value.items
        val watchedShowEpisodes = HashMap<String, HashSet<Pair<Int, Int>>>()
        for (item in watchedItems) {
            if (item.id.isBlank()) continue
            val kind = when {
                item.season != null -> TitleKind.Series
                item.type.equals("movie", ignoreCase = true) -> TitleKind.Movie
                isSeriesType(item.type) -> TitleKind.Series
                else -> continue
            }
            val acc = row(kind, item.id)
            acc.progress = maxOf(acc.progress, 1f)
            val ts = if (item.markedAtEpochMs > 0L) item.markedAtEpochMs else unknownAge
            acc.last = maxOf(acc.last, ts)
            val s = item.season
            val e = item.episode
            if (kind == TitleKind.Series && s != null && e != null) {
                watchedShowEpisodes.getOrPut("${kind.key}:${item.id.trim().lowercase()}") { HashSet() }.add(s to e)
            }
        }
        watchedShowEpisodes.forEach { (key, eps) -> rows[key]?.let { it.episodes = maxOf(it.episodes, eps.size) } }

        return rows.values.map {
            RawWatched(it.kind, it.id, it.progress, it.episodes, if (it.last == 0L) unknownAge else it.last)
        }
    }

    private fun isSeriesType(type: String): Boolean =
        when (type.trim().lowercase()) {
            "series", "show", "tv", "tvshow", "anime" -> true
            else -> false
        }
}
