package com.nuvio.app.features.curio.engine

import com.nuvio.app.core.storage.AppFileCache
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
data class FactPerson(val id: Int, val name: String, val photo: String? = null)

@Serializable
data class TitleFacts(
    val key: String,
    val kind: TitleKind,
    val tmdbId: Int,
    val imdbId: String? = null,
    val name: String,
    val year: Int? = null,
    val genres: List<Int> = emptyList(),
    val keywordIds: List<Int> = emptyList(),
    val keywordNames: List<String> = emptyList(),
    val directors: List<FactPerson> = emptyList(),
    val writers: List<FactPerson> = emptyList(),
    val cast: List<FactPerson> = emptyList(),
    val originalLanguage: String? = null,
    val countries: List<String> = emptyList(),
    val runtimeMinutes: Int? = null,
    val voteAverage: Float = 0f,
    val voteCount: Int = 0,
    val popularity: Float = 0f,
    val certification: String? = null,
    val collectionId: Int? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val logo: String? = null,
    val overview: String? = null,
    val adult: Boolean = false,
    val partial: Boolean = true,
    val fetchedAtMs: Long = 0L,
    val version: Int = FACTS_VERSION,
) {
    val ref: TitleRef get() = TitleRef(kind, imdb = imdbId, tmdb = tmdbId)
    val canonicalKey: String get() = ref.key
    val isDocumentary: Boolean get() = Genres.DOCUMENTARY in genres
    val isAnime: Boolean
        get() = (originalLanguage == "ja" && Genres.ANIMATION in genres) || key.contains(":kitsu:")
    val decade: Int? get() = year?.let { (it / 10) * 10 }
}

const val FACTS_VERSION = 1

object Genres {
    const val ACTION = 28
    const val ADVENTURE = 12
    const val ANIMATION = 16
    const val COMEDY = 35
    const val CRIME = 80
    const val DOCUMENTARY = 99
    const val DRAMA = 18
    const val FAMILY = 10751
    const val FANTASY = 14
    const val HISTORY = 36
    const val HORROR = 27
    const val MUSIC = 10402
    const val MYSTERY = 9648
    const val ROMANCE = 10749
    const val SCIFI = 878
    const val THRILLER = 53
    const val WAR = 10752
    const val WESTERN = 37

    private val names = mapOf(
        ACTION to "Action", ADVENTURE to "Adventure", ANIMATION to "Animation", COMEDY to "Comedy",
        CRIME to "Crime", DOCUMENTARY to "Documentary", DRAMA to "Drama", FAMILY to "Family",
        FANTASY to "Fantasy", HISTORY to "History", HORROR to "Horror", MUSIC to "Music",
        MYSTERY to "Mystery", ROMANCE to "Romance", SCIFI to "Sci-Fi", THRILLER to "Thriller",
        WAR to "War", WESTERN to "Western", 10770 to "TV Movie",
        10762 to "Kids", 10763 to "News", 10764 to "Reality", 10766 to "Soap", 10767 to "Talk",
    )

    private val folded = mapOf(
        10759 to listOf(ACTION, ADVENTURE),
        10765 to listOf(SCIFI, FANTASY),
        10768 to listOf(WAR),
    )

    fun normalize(ids: Collection<Int>): List<Int> =
        ids.flatMap { folded[it] ?: listOf(it) }.filter { it in names }.distinct()

    fun name(id: Int): String? = names[id]
    fun idOf(name: String): Int? = names.entries.firstOrNull { it.value.equals(name, ignoreCase = true) }?.key
    val bland: Set<Int> = setOf(10770)
}

class TitleFactsStore(
    private val prefix: String? = "curio/facts",
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val lock = SynchronizedObject()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val byKey = mutableMapOf<String, TitleFacts>()
    private val failedAt = mutableMapOf<String, Long>()
    private val dirtyShards = mutableSetOf<Int>()
    private var loaded = false

    fun get(key: String): TitleFacts? {
        ensureLoaded()
        return synchronized(lock) { byKey[key] }
    }

    fun get(ref: TitleRef): TitleFacts? {
        ensureLoaded()
        return synchronized(lock) {
            for (alias in ref.aliases) byKey[alias]?.let { return@synchronized it }
            null
        }
    }

    fun size(): Int {
        ensureLoaded()
        return synchronized(lock) { byKey.values.distinctBy { it.key }.size }
    }

    fun put(facts: TitleFacts) {
        ensureLoaded()
        synchronized(lock) {
            val existing = refLookup(facts.ref)
            if (existing != null && !existing.partial && facts.partial) return
            val stamped = if (facts.fetchedAtMs == 0L) facts.copy(fetchedAtMs = clock()) else facts
            for (alias in stamped.ref.aliases + stamped.key) byKey[alias] = stamped
            failedAt.remove(stamped.key)
            dirtyShards += shardOf(stamped.tmdbId)
        }
    }

    fun markFailed(key: String) {
        synchronized(lock) { failedAt[key] = clock() }
    }

    fun needsFull(ref: TitleRef): Boolean {
        val existing = get(ref)
        if (existing == null || existing.partial) {
            val failed = synchronized(lock) { failedAt[ref.key] } ?: return true
            return clock() - failed >= RETRY_AFTER_MS
        }
        return clock() - existing.fetchedAtMs >= REFRESH_AFTER_MS
    }

    fun flush() {
        val base = prefix ?: return
        val payloads = synchronized(lock) {
            val shards = dirtyShards.toList()
            if (shards.isEmpty()) return
            dirtyShards.clear()
            val all = byKey.values.distinctBy { it.key }
            shards.map { shard ->
                "$base/facts_$shard.json" to json.encodeToString(all.filter { shardOf(it.tmdbId) == shard })
            }
        }
        payloads.forEach { (path, data) -> runCatching { AppFileCache.write(path, data) } }
    }

    fun clear() {
        synchronized(lock) {
            byKey.clear()
            failedAt.clear()
            dirtyShards.clear()
        }
        val base = prefix ?: return
        for (shard in 0 until SHARDS) {
            runCatching { AppFileCache.write("$base/facts_$shard.json", "[]") }
        }
    }

    private fun refLookup(ref: TitleRef): TitleFacts? {
        for (alias in ref.aliases) byKey[alias]?.let { return it }
        return null
    }

    private fun ensureLoaded() {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val base = prefix ?: return
            for (shard in 0 until SHARDS) {
                val raw = AppFileCache.read("$base/facts_$shard.json") ?: continue
                val rows = runCatching { json.decodeFromString<List<TitleFacts>>(raw) }.getOrNull() ?: continue
                rows.filter { it.version == FACTS_VERSION }.forEach { facts ->
                    for (alias in facts.ref.aliases + facts.key) byKey[alias] = facts
                }
            }
        }
    }

    private fun shardOf(tmdbId: Int): Int = (tmdbId and 0x7fffffff) % SHARDS

    companion object {
        const val SHARDS = 16
        const val REFRESH_AFTER_MS = 90L * 24 * 3600 * 1000
        const val RETRY_AFTER_MS = 12L * 3600 * 1000
    }
}
