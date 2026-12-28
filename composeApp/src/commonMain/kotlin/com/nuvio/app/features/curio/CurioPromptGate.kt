package com.nuvio.app.features.curio

import com.nuvio.app.features.curio.engine.TitleKeys
import com.nuvio.app.features.curio.engine.TitleKind

/**
 * When the "How was it?" card is allowed to appear at the end of playback.
 */
object CurioPromptGate {
    fun shouldAsk(
        isMovie: Boolean,
        hasNextEpisode: Boolean,
        episodesWatched: Int = 0,
        reachedEnd: Boolean,
        suppressedByPlayer: Boolean = false,
    ): Boolean {
        if (suppressedByPlayer) return false
        if (!reachedEnd) return false
        if (isMovie) return true
        return !hasNextEpisode && episodesWatched >= CURIO_PROMPT_MIN_EPISODES
    }

    fun promptKey(kind: CurioKind, id: String, season: Int? = null): String =
        if (kind == CurioKind.Series && season != null) "${kind.key}:${id.trim().lowercase()}:season:$season"
        else "${kind.key}:${id.trim().lowercase()}"

    fun reactionKey(kind: CurioKind, id: String): String = "${kind.key}:${id.trim().lowercase()}"
}

internal const val CURIO_PROMPT_MIN_EPISODES = 3

/** Canonical Curio key for a title, or null if Curio does not rank this type. */
fun curioRatingKey(apiType: String, id: String): String? {
    val kind = when (apiType.trim().lowercase()) {
        "movie", "film" -> TitleKind.Movie
        "series", "show", "tv", "tvshow", "anime" -> TitleKind.Series
        else -> return null
    }
    return TitleKeys.key(kind, id)
}

fun curioRatingOf(reactions: CurioReactions, key: String): CurioReaction? = when (key) {
    in reactions.loved -> CurioReaction.Loved
    in reactions.liked -> CurioReaction.Liked
    in reactions.hidden -> CurioReaction.Hidden
    else -> null
}
