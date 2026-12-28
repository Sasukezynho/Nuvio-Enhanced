package com.nuvio.app.features.curio

import com.nuvio.app.core.storage.AppFileCache
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class CurioLevelSummary(val level: Int, val progress: Float)

@Serializable
private data class StoredLevel(val level: Int = 0, val progress: Float = 0f)

object CurioLevelCache {
    private val json = Json { ignoreUnknownKeys = true }

    private fun path(profileId: Int): String = "curio/level_$profileId.json"

    fun save(profileId: Int, stats: CurioWatchStats) {
        runCatching {
            AppFileCache.write(
                path(profileId),
                json.encodeToString(StoredLevel(stats.level, stats.levelProgress)),
            )
        }
    }

    fun read(profileId: Int): CurioLevelSummary? {
        val raw = AppFileCache.read(path(profileId)) ?: return null
        val stored = runCatching { json.decodeFromString<StoredLevel>(raw) }.getOrNull() ?: return null
        if (stored.level <= 0) return null
        return CurioLevelSummary(stored.level, stored.progress.coerceIn(0f, 1f))
    }
}
