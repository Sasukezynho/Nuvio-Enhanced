package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.curio.contract.CurioRating
import com.nuvio.app.features.curio.contract.CurioTasteBar
import com.nuvio.app.features.curio.contract.CurioTastePerson
import com.nuvio.app.features.curio.contract.CurioTasteSummary
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.time.Instant

class FeatureVec {
    val genres = HashMap<String, Double>()
    val keywords = HashMap<String, Double>()
    val people = HashMap<String, Double>()
    val decades = HashMap<String, Double>()
    val languages = HashMap<String, Double>()

    val isEmpty: Boolean
        get() = genres.isEmpty() && keywords.isEmpty() && people.isEmpty() && decades.isEmpty() && languages.isEmpty()

    fun add(other: FeatureVec, weight: Double) {
        addInto(genres, other.genres, weight)
        addInto(keywords, other.keywords, weight)
        addInto(people, other.people, weight)
        addInto(decades, other.decades, weight)
        addInto(languages, other.languages, weight)
    }

    fun similarity(other: FeatureVec): Double =
        CurioWeights.SIM_GENRES * cosine(genres, other.genres) +
            CurioWeights.SIM_KEYWORDS * cosine(keywords, other.keywords) +
            CurioWeights.SIM_PEOPLE * cosine(people, other.people) +
            CurioWeights.SIM_DECADE * cosine(decades, other.decades) +
            CurioWeights.SIM_LANGUAGE * cosine(languages, other.languages)

    companion object {
        fun of(facts: TitleFacts): FeatureVec {
            val v = FeatureVec()
            val g = Genres.normalize(facts.genres).filter { it !in Genres.bland }
            unit(g.map { it.toString() }, v.genres)
            unit(facts.keywordIds.map { it.toString() }, v.keywords)
            val people = LinkedHashMap<String, Double>()
            facts.directors.forEach { people["p${it.id}"] = 1.0 }
            facts.cast.take(5).forEach { if ("p${it.id}" !in people) people["p${it.id}"] = 0.5 }
            facts.writers.forEach { if ("p${it.id}" !in people) people["p${it.id}"] = 0.4 }
            if (people.isNotEmpty()) {
                val norm = sqrt(people.values.sumOf { it * it })
                people.forEach { (k, w) -> v.people[k] = w / norm }
            }
            facts.decade?.let { v.decades[it.toString()] = 1.0 }
            facts.originalLanguage?.let { v.languages[it] = 1.0 }
            return v
        }

        private fun unit(ids: List<String>, into: MutableMap<String, Double>) {
            if (ids.isEmpty()) return
            val w = 1.0 / sqrt(ids.size.toDouble())
            ids.forEach { into[it] = w }
        }

        private fun addInto(into: MutableMap<String, Double>, from: Map<String, Double>, weight: Double) {
            from.forEach { (k, w) -> into[k] = (into[k] ?: 0.0) + w * weight }
        }

        fun cosine(a: Map<String, Double>, b: Map<String, Double>): Double {
            if (a.isEmpty() || b.isEmpty()) return 0.0
            var dot = 0.0
            val (small, large) = if (a.size <= b.size) a to b else b to a
            small.forEach { (k, w) -> large[k]?.let { dot += w * it } }
            if (dot <= 0.0) return 0.0
            val na = sqrt(a.values.sumOf { it * it })
            val nb = sqrt(b.values.sumOf { it * it })
            return if (na == 0.0 || nb == 0.0) 0.0 else (dot / (na * nb)).coerceIn(0.0, 1.0)
        }
    }
}

data class WatchedEntry(
    val ref: TitleRef,
    val progress: Float,
    val episodesWatched: Int = 0,
    val lastWatchedMs: Long,
    val finished: Boolean = progress >= CurioWeights.FINISHED_FRACTION,
)

data class RatedEntry(val ref: TitleRef, val rating: CurioRating, val ratedAtMs: Long)

data class TasteInputs(
    val watched: List<WatchedEntry>,
    val rated: List<RatedEntry>,
    val abandoned: List<TitleRef> = emptyList(),
    val ignored: List<TitleRef> = emptyList(),
    val nowMs: Long,
)

data class TasteSeed(val facts: TitleFacts, val weight: Double, val rating: CurioRating?)

class TasteProfile(
    val longTerm: FeatureVec,
    val recent: FeatureVec,
    val negative: FeatureVec,
    val seeds: List<TasteSeed>,
    val coldStart: Boolean,
    val weightedTitles: Int,
    val popularityLog: Double,
    val freshLean: Double,
    val topGenres: List<Int>,
    val topKeywords: List<Pair<Int, String>>,
    val topPeople: List<FactPerson>,
    val topDecades: List<Int>,
    val topLanguages: List<String>,
    val excluded: Set<String>,
    val loved: Set<String>,
    val liked: Set<String>,
    val hidden: Set<String>,
) {
    fun isInTopGenres(facts: TitleFacts): Boolean {
        val top = topGenres.take(3).toSet()
        return Genres.normalize(facts.genres).any { it in top }
    }

    fun summary(): CurioTasteSummary {
        fun bars(map: Map<String, Double>, label: (String) -> String?, take: Int): List<CurioTasteBar> {
            val total = map.values.sum()
            if (total <= 0.0) return emptyList()
            return map.entries.sortedByDescending { it.value }.mapNotNull { (k, w) ->
                label(k)?.let { CurioTasteBar(it, (w / total).toFloat()) }
            }.take(take)
        }
        val lately = recent.genres.entries.sortedByDescending { it.value }.take(2)
            .mapNotNull { Genres.name(it.key.toInt())?.lowercase() }
        return CurioTasteSummary(
            genres = bars(longTerm.genres, { Genres.name(it.toInt()) }, 5),
            decades = bars(longTerm.decades, { "${it}s" }, 4),
            languages = bars(longTerm.languages, { LanguageNames.of(it) }, 3),
            people = topPeople.take(3).map { CurioTastePerson(it.name, it.photo) },
            lately = if (lately.isEmpty()) null else "Lately: " + lately.joinToString(" and "),
        )
    }

    fun snapshot(): TasteSnapshot = TasteSnapshot(
        coldStart = coldStart,
        weightedTitles = weightedTitles,
        popularityLog = popularityLog,
        freshLean = freshLean,
        topGenres = topGenres.take(12),
        topKeywords = topKeywords.take(20).map { SnapshotKeyword(it.first, it.second) },
        topPeople = topPeople.take(12),
        topDecades = topDecades.take(6),
        topLanguages = topLanguages.take(6),
        nonEnglishShare = nonEnglishShare(),
        excluded = excluded.toList(),
        loved = loved.toList(),
        liked = liked.toList(),
        hidden = hidden.toList(),
    )

    fun nonEnglishShare(): Double {
        val total = longTerm.languages.values.sum()
        if (total <= 0.0) return 0.0
        return 1.0 - (longTerm.languages["en"] ?: 0.0) / total
    }

    companion object {
        fun restore(s: TasteSnapshot): TasteProfile = TasteProfile(
            longTerm = FeatureVec(), recent = FeatureVec(), negative = FeatureVec(), seeds = emptyList(),
            coldStart = s.coldStart, weightedTitles = s.weightedTitles, popularityLog = s.popularityLog,
            freshLean = s.freshLean, topGenres = s.topGenres, topKeywords = s.topKeywords.map { it.id to it.name },
            topPeople = s.topPeople, topDecades = s.topDecades, topLanguages = s.topLanguages,
            excluded = s.excluded.toSet(), loved = s.loved.toSet(), liked = s.liked.toSet(), hidden = s.hidden.toSet(),
        )

        fun empty(nowMs: Long = 0L) = build(TasteInputs(emptyList(), emptyList(), nowMs = nowMs)) { null }

        fun build(inputs: TasteInputs, factsOf: (TitleRef) -> TitleFacts?): TasteProfile {
            val now = inputs.nowMs
            val ratings = inputs.rated.associateBy { it.ref.key }
            val watched = inputs.watched.associateBy { it.ref.key }
            val keys = ratings.keys + watched.keys

            val longTerm = FeatureVec()
            val recent = FeatureVec()
            val negative = FeatureVec()
            val seeds = ArrayList<TasteSeed>()
            val keywordDf = HashMap<String, Int>()
            val votesLog = ArrayList<Double>()
            var positiveTitles = 0
            var freshCount = 0
            val year = yearOf(now)
            val peopleWeight = HashMap<Int, Pair<FactPerson, Double>>()
            val keywordNames = HashMap<Int, String>()

            val loved = HashSet<String>()
            val liked = HashSet<String>()
            val hidden = HashSet<String>()
            val excluded = HashSet<String>()

            for (key in keys) {
                val w = watched[key]
                val r = ratings[key]
                val ref = (w?.ref ?: r?.ref) ?: continue
                excluded += ref.aliases
                when (r?.rating) {
                    CurioRating.Loved -> loved += ref.aliases
                    CurioRating.Liked -> liked += ref.aliases
                    CurioRating.NotForMe -> hidden += ref.aliases
                    else -> {}
                }
                val facts = factsOf(ref)
                val lastTouch = max(w?.lastWatchedMs ?: 0L, r?.ratedAtMs ?: 0L)
                val decay = decay(now, lastTouch)

                if (r?.rating == CurioRating.NotForMe) {
                    if (facts != null) negative.add(FeatureVec.of(facts), -CurioWeights.NOT_FOR_ME * decay)
                    continue
                }
                val base = baseWeight(w, r != null) ?: continue
                val multiplier = when (r?.rating) {
                    CurioRating.Loved -> CurioWeights.LOVED
                    CurioRating.Liked -> CurioWeights.LIKED
                    else -> 1.0
                }
                if (facts == null) continue
                val vec = FeatureVec.of(facts)
                val weight = base * multiplier * decay
                longTerm.add(vec, weight)
                if (now - lastTouch <= CurioWeights.RECENT_WINDOW_DAYS * DAY_MS) recent.add(vec, base * multiplier)
                vec.keywords.keys.forEach { keywordDf[it] = (keywordDf[it] ?: 0) + 1 }
                positiveTitles++
                if (w?.finished == true || r != null) votesLog += log10(facts.voteCount.toDouble() + 1.0)
                if ((facts.year ?: 0) >= year - 3) freshCount++
                seeds += TasteSeed(facts, weight, r?.rating)
                facts.directors.forEach { p ->
                    val prev = peopleWeight[p.id]
                    peopleWeight[p.id] = if (prev == null) p to weight else prev.first to (prev.second + weight)
                }
                facts.cast.take(3).forEach { p ->
                    val prev = peopleWeight[p.id]
                    peopleWeight[p.id] = if (prev == null) p to weight * 0.5 else prev.first to (prev.second + weight * 0.5)
                }
                facts.keywordIds.zip(facts.keywordNames).forEach { (id, name) ->
                    if (id !in keywordNames) keywordNames[id] = name
                }
            }

            for (ref in inputs.abandoned) factsOf(ref)?.let { negative.add(FeatureVec.of(it), -CurioWeights.ABANDONED) }
            for (ref in inputs.ignored) factsOf(ref)?.let { negative.add(FeatureVec.of(it), -CurioWeights.IGNORED) }
            inputs.abandoned.forEach { excluded += it.aliases }

            if (positiveTitles > 0) {
                longTerm.keywords.keys.toList().forEach { k ->
                    val df = keywordDf[k] ?: 1
                    longTerm.keywords[k] = longTerm.keywords.getValue(k) * max(0.1, ln(1.0 + positiveTitles.toDouble() / df))
                }
            }

            val sortedSeeds = seeds.sortedByDescending { it.weight }
            return TasteProfile(
                longTerm = longTerm,
                recent = recent,
                negative = negative,
                seeds = sortedSeeds,
                coldStart = positiveTitles < CurioWeights.COLD_START_TITLES,
                weightedTitles = positiveTitles,
                popularityLog = if (votesLog.isEmpty()) COLD_POPULARITY_LOG else votesLog.sorted()[votesLog.size / 2],
                freshLean = if (positiveTitles == 0) 0.0 else freshCount.toDouble() / positiveTitles,
                topGenres = longTerm.genres.entries.sortedByDescending { it.value }.map { it.key.toInt() },
                topKeywords = longTerm.keywords.entries.sortedByDescending { it.value }
                    .mapNotNull { e -> keywordNames[e.key.toInt()]?.let { e.key.toInt() to it } },
                topPeople = peopleWeight.values.sortedByDescending { it.second }.map { it.first },
                topDecades = longTerm.decades.entries.sortedByDescending { it.value }.map { it.key.toInt() },
                topLanguages = longTerm.languages.entries.sortedByDescending { it.value }.map { it.key },
                excluded = excluded + hidden,
                loved = loved,
                liked = liked,
                hidden = hidden,
            )
        }

        private fun baseWeight(w: WatchedEntry?, rated: Boolean): Double? {
            if (w == null) return if (rated) CurioWeights.FINISHED_MOVIE else null
            val isSeries = w.ref.kind == TitleKind.Series
            return when {
                isSeries && w.episodesWatched >= 1 && (w.finished || w.progress >= CurioWeights.ABANDON_BELOW_FRACTION || w.episodesWatched >= 2) ->
                    min(
                        1.2,
                        CurioWeights.SERIES_BASE + CurioWeights.SERIES_DEPTH *
                            ln(1.0 + w.episodesWatched) / ln(1.0 + CurioWeights.SERIES_DEPTH_SATURATION_EPISODES),
                    )
                w.finished -> CurioWeights.FINISHED_MOVIE
                w.progress >= CurioWeights.ABANDON_BELOW_FRACTION -> CurioWeights.PARTLY_WATCHED
                rated -> CurioWeights.FINISHED_MOVIE
                else -> null
            }
        }

        fun decay(nowMs: Long, thenMs: Long): Double {
            if (thenMs <= 0L) return CurioWeights.DECAY_FLOOR
            val days = max(0.0, (nowMs - thenMs).toDouble() / DAY_MS)
            return max(CurioWeights.DECAY_FLOOR, exp(-ln(2.0) * days / CurioWeights.HALF_LIFE_DAYS))
        }

        fun yearOf(ms: Long): Int =
            Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).year

        const val DAY_MS = 86_400_000L
        const val COLD_POPULARITY_LOG = 4.3
    }
}

@Serializable
data class SnapshotKeyword(val id: Int, val name: String)

@Serializable
data class TasteSnapshot(
    val coldStart: Boolean,
    val weightedTitles: Int,
    val popularityLog: Double,
    val freshLean: Double,
    val topGenres: List<Int> = emptyList(),
    val topKeywords: List<SnapshotKeyword> = emptyList(),
    val topPeople: List<FactPerson> = emptyList(),
    val topDecades: List<Int> = emptyList(),
    val topLanguages: List<String> = emptyList(),
    val nonEnglishShare: Double = 0.0,
    val excluded: List<String> = emptyList(),
    val loved: List<String> = emptyList(),
    val liked: List<String> = emptyList(),
    val hidden: List<String> = emptyList(),
)

object LanguageNames {
    private val names = mapOf(
        "en" to "English", "ja" to "Japanese", "ko" to "Korean", "fr" to "French", "de" to "German",
        "es" to "Spanish", "it" to "Italian", "hi" to "Hindi", "zh" to "Chinese", "cn" to "Cantonese",
        "pt" to "Portuguese", "ru" to "Russian", "sv" to "Swedish", "da" to "Danish", "no" to "Norwegian",
        "nl" to "Dutch", "tr" to "Turkish", "th" to "Thai", "pl" to "Polish", "ar" to "Arabic",
    )

    fun of(code: String): String = names[code] ?: code.uppercase()
}
