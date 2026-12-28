package com.nuvio.app.features.curio.engine

import com.nuvio.app.core.storage.AppFileCache
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable

@Serializable
enum class TitleKind(val key: String) {
    Movie("movie"),
    Series("series");

    companion object {
        fun fromKey(value: String?): TitleKind? = entries.firstOrNull { it.key == value?.trim()?.lowercase() }
    }
}

object TitleKeys {
    private val imdbPattern = Regex("""tt\d{5,}""")

    fun key(kind: TitleKind, id: String): String = "${kind.key}:${normalizeId(id)}"
    fun imdbKey(kind: TitleKind, imdb: String): String = "${kind.key}:${imdb.trim().lowercase()}"
    fun tmdbKey(kind: TitleKind, tmdb: Int): String = "${kind.key}:tmdb:$tmdb"
    fun isImdb(id: String): Boolean = imdbPattern.matches(id.trim().lowercase())

    fun normalizeId(raw: String): String {
        val id = raw.trim().lowercase()
        if (id.isEmpty()) return id
        imdbPattern.find(id)?.let { if (id.startsWith(it.value)) return it.value }
        val parts = id.split(':')
        if (parts.size >= 2 && (parts[0] == "tmdb" || parts[0] == "kitsu")) return "${parts[0]}:${parts[1]}"
        return id
    }

    fun idOf(key: String): String = key.substringAfter(':', key)
    fun kindOf(key: String): TitleKind? = TitleKind.fromKey(key.substringBefore(':', ""))
}

data class TitleRef(
    val kind: TitleKind,
    val imdb: String? = null,
    val tmdb: Int? = null,
    val other: String? = null,
) {
    val key: String
        get() = when {
            imdb != null -> TitleKeys.imdbKey(kind, imdb)
            tmdb != null -> TitleKeys.tmdbKey(kind, tmdb)
            other != null -> TitleKeys.key(kind, other)
            else -> "${kind.key}:unknown"
        }

    val aliases: Set<String>
        get() = buildSet {
            imdb?.let { add(TitleKeys.imdbKey(kind, it)) }
            tmdb?.let { add(TitleKeys.tmdbKey(kind, it)) }
            other?.let { add(TitleKeys.key(kind, it)) }
        }

    val metaId: String
        get() = imdb ?: tmdb?.let { "tmdb:$it" } ?: other ?: ""
}

data class KitsuIds(val tmdb: Int?, val imdb: String?)

interface IdLookup {
    suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int?
    suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String?
    suspend fun kitsuToIds(kitsuId: String, kind: TitleKind): KitsuIds? = null
}

class TitleIdResolver(
    private val lookup: IdLookup,
    private val cachePath: String? = "curio/aliases.txt",
) {
    private val lock = SynchronizedObject()
    private val imdbToTmdb = mutableMapOf<String, Int>()
    private val tmdbToImdb = mutableMapOf<String, String>()
    private val kitsuIds = mutableMapOf<String, KitsuIds>()
    private val kitsuMisses = mutableSetOf<String>()
    private var loaded = false
    private var dirty = false

    suspend fun resolve(kind: TitleKind, rawId: String): TitleRef? {
        val id = TitleKeys.normalizeId(rawId)
        if (id.isEmpty()) return null
        ensureLoaded()
        return when {
            TitleKeys.isImdb(id) -> {
                val cached = synchronized(lock) { imdbToTmdb[kindKey(kind, id)] }
                val tmdb = cached ?: lookup.imdbToTmdb(id, kind)?.also {
                    synchronized(lock) {
                        imdbToTmdb[kindKey(kind, id)] = it
                        tmdbToImdb[kindKey(kind, "tmdb:$it")] = id
                        dirty = true
                    }
                }
                TitleRef(kind, imdb = id, tmdb = tmdb)
            }
            id.startsWith("tmdb:") -> {
                val n = id.removePrefix("tmdb:").toIntOrNull() ?: return null
                val cached = synchronized(lock) { tmdbToImdb[kindKey(kind, id)] }
                val imdb = cached ?: lookup.tmdbToImdb(n, kind)?.lowercase()?.also {
                    synchronized(lock) {
                        tmdbToImdb[kindKey(kind, id)] = it
                        imdbToTmdb[kindKey(kind, it)] = n
                        dirty = true
                    }
                }
                TitleRef(kind, imdb = imdb, tmdb = n)
            }
            id.startsWith("kitsu:") -> resolveKitsu(kind, id)
            else -> TitleRef(kind, other = id)
        }
    }

    private suspend fun resolveKitsu(kind: TitleKind, id: String): TitleRef {
        val ck = kindKey(kind, id)
        val cachedState = synchronized(lock) {
            kitsuIds[ck] to (ck in kitsuMisses)
        }
        val ids = cachedState.first ?: if (cachedState.second) null else {
            lookup.kitsuToIds(id.removePrefix("kitsu:"), kind)
                ?.takeIf { it.tmdb != null || it.imdb != null }
                ?.also {
                    synchronized(lock) {
                        kitsuIds[ck] = it
                        dirty = true
                    }
                }
                ?: run {
                    synchronized(lock) { kitsuMisses += ck }
                    null
                }
        }
        if (ids == null) return TitleRef(kind, other = id)
        val imdb = ids.imdb?.trim()?.lowercase()
            ?: ids.tmdb?.let { n ->
                val cachedImdb = synchronized(lock) { tmdbToImdb[kindKey(kind, "tmdb:$n")] }
                cachedImdb ?: lookup.tmdbToImdb(n, kind)?.lowercase()?.also {
                    synchronized(lock) {
                        tmdbToImdb[kindKey(kind, "tmdb:$n")] = it
                        imdbToTmdb[kindKey(kind, it)] = n
                        dirty = true
                    }
                }
            }
        return TitleRef(kind, imdb = imdb, tmdb = ids.tmdb, other = id)
    }

    fun learn(kind: TitleKind, imdb: String?, tmdb: Int?) {
        if (imdb == null || tmdb == null) return
        val i = imdb.trim().lowercase()
        synchronized(lock) {
            if (imdbToTmdb.put(kindKey(kind, i), tmdb) != tmdb) {
                tmdbToImdb[kindKey(kind, "tmdb:$tmdb")] = i
                dirty = true
            }
        }
    }

    fun flush() {
        val path = cachePath ?: return
        val payload = synchronized(lock) {
            if (!dirty) return
            val lines = imdbToTmdb.entries.map { "${it.key}=${it.value}" } +
                kitsuIds.entries.map { "$KITSU_LINE${it.key}=${it.value.tmdb ?: "-"},${it.value.imdb ?: "-"}" }
            dirty = false
            lines.joinToString("\n")
        }
        runCatching { AppFileCache.write(path, payload) }
    }

    private fun ensureLoaded() {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val path = cachePath ?: return
            val raw = AppFileCache.read(path) ?: return
            raw.lineSequence().forEach { line ->
                val at = line.lastIndexOf('=')
                if (at <= 0) return@forEach
                if (line.startsWith(KITSU_LINE)) {
                    val parts = line.substring(at + 1).split(',')
                    if (parts.size == 2) {
                        val ids = KitsuIds(parts[0].toIntOrNull(), parts[1].takeIf { it != "-" })
                        if (ids.tmdb != null || ids.imdb != null) {
                            kitsuIds[line.substring(KITSU_LINE.length, at)] = ids
                        }
                    }
                    return@forEach
                }
                val k = line.substring(0, at)
                val n = line.substring(at + 1).toIntOrNull() ?: return@forEach
                imdbToTmdb[k] = n
                val kind = k.substringBefore('|')
                val imdb = k.substringAfter('|')
                tmdbToImdb["$kind|tmdb:$n"] = imdb
            }
        }
    }

    private fun kindKey(kind: TitleKind, id: String) = "${kind.key}|$id"

    private companion object {
        const val KITSU_LINE = "K|"
    }
}
