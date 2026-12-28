package com.nuvio.app.features.curio

/**
 * What this profile has said about titles: loved, liked, or never show me this again.
 * Kept per profile and keyed by canonical Curio key.
 */
data class CurioReactions(
    val loved: Set<String> = emptySet(),
    val liked: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
) {
    fun isHidden(key: String): Boolean = key in hidden

    fun strength(key: String): Double = when (key) {
        in loved -> 1.5
        in liked -> 0.8
        else -> 0.0
    }

    fun dislikedGenres(titles: Collection<List<String>>): Map<String, Int> {
        val counts = HashMap<String, Int>()
        titles.forEach { genres ->
            genres.map(::normalize).distinct().forEach { genre ->
                counts[genre] = (counts[genre] ?: 0) + 1
            }
        }
        return counts
    }

    fun dislikePenalty(genres: Collection<String>, disliked: Map<String, Int>): Double {
        if (disliked.isEmpty()) return 0.0
        val hits = genres.map(::normalize).distinct().sumOf { disliked[it] ?: 0 }
        return -(hits.coerceAtMost(CURIO_DISLIKE_MAX_HITS) * CURIO_DISLIKE_PER_HIT)
    }

    fun withReaction(key: String, reaction: CurioReaction): CurioReactions = when (reaction) {
        CurioReaction.Loved -> copy(
            loved = loved + key,
            liked = liked - key,
            hidden = hidden - key,
        )
        CurioReaction.Liked -> copy(
            liked = liked + key,
            loved = loved - key,
            hidden = hidden - key,
        )
        CurioReaction.Hidden -> copy(
            hidden = hidden + key,
            loved = loved - key,
            liked = liked - key,
        )
        CurioReaction.Cleared -> copy(
            loved = loved - key,
            liked = liked - key,
            hidden = hidden - key,
        )
    }
}

enum class CurioReaction { Loved, Liked, Hidden, Cleared }

internal const val CURIO_DISLIKE_PER_HIT = 0.22
internal const val CURIO_DISLIKE_MAX_HITS = 4

private fun normalize(value: String): String = value.trim().lowercase()
