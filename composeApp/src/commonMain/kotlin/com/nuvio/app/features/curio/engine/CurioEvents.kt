package com.nuvio.app.features.curio.engine

import com.nuvio.app.core.storage.AppFileCache
import com.nuvio.app.features.curio.contract.CurioHealth
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
data class CurioEvent(val type: String, val key: String, val at: Long, val source: String? = null)

class CurioEvents(
    private val cachePath: String?,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val lock = SynchronizedObject()
    private val json = Json { ignoreUnknownKeys = true }
    private val events = mutableListOf<CurioEvent>()
    private var loaded = false
    private var dirty = false

    fun add(type: String, key: String, source: String? = null) {
        synchronized(lock) {
            ensureLoaded()
            events += CurioEvent(type, key, clock(), source)
            dirty = true
        }
    }

    fun addAll(type: String, keys: Collection<String>, source: String? = null) {
        if (keys.isEmpty()) return
        synchronized(lock) {
            ensureLoaded()
            val now = clock()
            keys.forEach { events += CurioEvent(type, it, now, source) }
            dirty = true
        }
    }

    fun impressions(): ImpressionCounts = synchronized(lock) {
        ensureLoaded()
        val opened = events.filter { it.type == OPENED }.mapTo(HashSet()) { it.key }
        val counts = HashMap<String, Int>()
        events.filter { it.type == SHOWN && it.key !in opened }.forEach { counts[it.key] = (counts[it.key] ?: 0) + 1 }
        ImpressionCounts(counts)
    }

    fun ignored(): Set<String> =
        impressions().shownNotOpened.filterValues { it >= CurioWeights.IGNORED_AFTER_SHOWS }.keys

    fun health(playedKeys: Set<String> = emptySet(), finishedKeys: Set<String> = emptySet()): CurioHealth =
        synchronized(lock) {
            ensureLoaded()
            val since = clock() - 30L * TasteProfile.DAY_MS
            val recent = events.filter { it.at >= since }
            val opened = recent.filter { it.type == OPENED }.mapTo(HashSet()) { it.key }
            CurioHealth(
                shown = recent.count { it.type == SHOWN },
                opened = opened.size,
                played = opened.count { it in playedKeys },
                finished = opened.count { it in finishedKeys },
                rated = recent.count { it.type == RATED },
                hidden = recent.count { it.type == HIDDEN },
            )
        }

    fun flush() {
        val path = cachePath ?: return
        val payload = synchronized(lock) {
            if (!dirty) return
            trim()
            dirty = false
            json.encodeToString(events)
        }
        runCatching { AppFileCache.write(path, payload) }
    }

    private fun trim() {
        val cutoff = clock() - KEEP_DAYS * TasteProfile.DAY_MS
        events.removeAll { it.at < cutoff }
        if (events.size > MAX_EVENTS) repeat(events.size - MAX_EVENTS) { events.removeAt(0) }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val path = cachePath ?: return
        val raw = AppFileCache.read(path) ?: return
        runCatching { json.decodeFromString<List<CurioEvent>>(raw) }.getOrNull()?.let { events.addAll(it) }
    }

    companion object {
        const val SHOWN = "shown"
        const val OPENED = "opened"
        const val RATED = "rated"
        const val HIDDEN = "hidden"
        private const val KEEP_DAYS = 90L
        private const val MAX_EVENTS = 20_000
    }
}
