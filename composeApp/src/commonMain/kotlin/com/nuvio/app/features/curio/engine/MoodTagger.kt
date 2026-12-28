package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.curio.contract.CurioMoodId
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.math.log10
import kotlin.math.min

@Serializable
data class MoodRule(
    val id: String = "",
    val type: String = "rules",
    val genres: List<Int>? = null,
    val keywords: List<String>? = null,
    val core_genres: List<Int>? = null,
    val boost_keywords: List<String>? = null,
    val veto_genres: List<Int>? = null,
    val veto_keywords: List<String>? = null,
    val max_runtime: Int? = null,
    val min_rating: Float? = null,
    val max_cert: String? = null,
    val movies_only: Boolean? = null,
)

@Serializable
data class MoodRuleFile(val version: Int = 1, val moods: List<MoodRule> = emptyList())

data class MoodContext(
    val popularityLog: Double = 3.5,
    val nonEnglishShare: Double = 0.0,
)

class MoodTagger(val rules: List<MoodRule>) {
    private val byMood: Map<CurioMoodId, MoodRule> = rules.mapNotNull { rule ->
        CurioMoodId.entries.firstOrNull { it.name == rule.id }?.let { it to rule }
    }.toMap()
    private val patternLock = SynchronizedObject()
    private val patterns = mutableMapOf<String, Regex>()

    fun tag(facts: TitleFacts, ctx: MoodContext = MoodContext()): List<Pair<CurioMoodId, Float>> =
        byMood.mapNotNull { (mood, rule) ->
            val s = score(rule, facts, ctx)
            if (s >= CurioWeights.MOOD_ELIGIBLE) mood to s else null
        }.sortedWith(compareByDescending<Pair<CurioMoodId, Float>> { it.second }.thenBy { it.first.ordinal })
            .take(CurioWeights.MOODS_PER_TITLE)

    fun score(mood: CurioMoodId, facts: TitleFacts, ctx: MoodContext = MoodContext()): Float =
        byMood[mood]?.let { score(it, facts, ctx) } ?: 0f

    private fun score(rule: MoodRule, facts: TitleFacts, ctx: MoodContext): Float = when (rule.type) {
        "hidden" -> hiddenScore(facts, ctx)
        "international" -> internationalScore(rule, facts, ctx)
        else -> ruleScore(rule, facts)
    }

    private fun hit(names: List<String>, term: String): Boolean {
        val re = synchronized(patternLock) {
            patterns.getOrPut(term) {
                val plural = if (term.length >= 5) "(s|es)?" else ""
                Regex("(?<![a-z0-9])" + Regex.escape(term.lowercase()) + plural + "(?![a-z0-9])")
            }
        }
        return names.any { re.containsMatchIn(it) }
    }

    private fun ruleScore(rule: MoodRule, facts: TitleFacts): Float {
        if (facts.isDocumentary || facts.isAnime) return 0f
        if (rule.movies_only == true && facts.kind != TitleKind.Movie) return 0f
        val genres = Genres.normalize(facts.genres)
        val names = facts.keywordNames.map { it.lowercase() }

        if (rule.veto_genres.orEmpty().any { it in genres }) return 0f
        if (rule.veto_keywords.orEmpty().any { v -> hit(names, v) }) return 0f

        val needGenres = rule.genres.orEmpty()
        val genreOk = needGenres.isEmpty() || needGenres.any { it in genres }
        if (!genreOk) return 0f
        val needKeywords = rule.keywords.orEmpty()
        val keywordOk = needKeywords.isEmpty() || needKeywords.any { k -> hit(names, k) }
        if (!keywordOk) return 0f

        rule.max_runtime?.let { limit -> val r = facts.runtimeMinutes ?: return 0f; if (r > limit) return 0f }
        rule.min_rating?.let { floor -> if (facts.voteCount >= MIN_VOTES_FOR_RATING_RULE && facts.voteAverage < floor) return 0f }
        rule.max_cert?.let { cap ->
            val rank = certRank(facts.certification)
            if (rank != null && rank > (certRank(cap) ?: Int.MAX_VALUE)) return 0f
        }

        val boosts = rule.boost_keywords.orEmpty().count { b -> hit(names, b) }
        val onlyFilters = needGenres.isEmpty() && needKeywords.isEmpty() && rule.core_genres.isNullOrEmpty() && rule.boost_keywords.isNullOrEmpty()
        var s = (if (onlyFilters) 0.5f else 0.35f) + min(0.3f, boosts * 0.1f)
        if (needKeywords.isNotEmpty()) s += 0.15f
        if (rule.core_genres.orEmpty().any { it in genres }) s += 0.2f
        if (needGenres.isNotEmpty() && needKeywords.isNotEmpty()) s += 0.05f
        if (facts.voteAverage >= 7.5f) s += 0.05f
        return min(1f, s)
    }

    private fun hiddenScore(facts: TitleFacts, ctx: MoodContext): Float {
        if (facts.isDocumentary || facts.isAnime) return 0f
        val r = facts.voteAverage
        val v = facts.voteCount
        if (r < CurioWeights.HIDDEN_GEM_RATING) return 0f
        if (v < CurioWeights.HIDDEN_GEM_MIN_VOTES || v > CurioWeights.HIDDEN_GEM_MAX_VOTES) return 0f
        if (log10(v.toDouble() + 1.0) > ctx.popularityLog - 0.5) return 0f
        return min(1f, 0.5f + (r - CurioWeights.HIDDEN_GEM_RATING) / 4f)
    }

    private fun internationalScore(rule: MoodRule, facts: TitleFacts, ctx: MoodContext): Float {
        if (facts.isDocumentary || facts.isAnime) return 0f
        val lang = facts.originalLanguage ?: return 0f
        if (lang == "en") return 0f
        rule.min_rating?.let { floor -> if (facts.voteCount >= MIN_VOTES_FOR_RATING_RULE && facts.voteAverage < floor) return 0f }
        val allows = min(0.3, ctx.nonEnglishShare * 2.0).toFloat()
        if (ctx.nonEnglishShare < 0.03 && facts.voteAverage < 7.5f) return 0f
        return min(1f, 0.5f + allows + if (facts.voteAverage >= 7.5f) 0.1f else 0f)
    }

    companion object {
        private const val MIN_VOTES_FOR_RATING_RULE = 50
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(raw: String): MoodTagger {
            val file = json.decodeFromString<MoodRuleFile>(raw)
            return MoodTagger(file.moods)
        }

        fun certRank(cert: String?): Int? = when (cert?.trim()?.uppercase()) {
            "G", "TV-Y", "TV-Y7", "TV-G" -> 0
            "PG", "TV-PG" -> 1
            "PG-13", "TV-14" -> 2
            "R", "TV-MA" -> 3
            "NC-17" -> 4
            else -> null
        }
    }
}
