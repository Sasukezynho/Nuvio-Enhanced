package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.curio.CurioMood
import com.nuvio.app.features.curio.CurioStore
import com.nuvio.app.features.curio.contract.CurioMoodId
import com.nuvio.app.features.curio.contract.CurioSettingsSource
import com.nuvio.app.features.trakt.TraktAuthRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

object CurioSettingsStore : CurioSettingsSource {
    override val askAfterWatching: Flow<Boolean> = CurioStore.askAfterWatching
    override val traktImport: Flow<Boolean> = CurioStore.traktImport
    override val traktExport: Flow<Boolean> = CurioStore.traktExport
    override val traktConnected: Flow<Boolean> = TraktAuthRepository.isAuthenticated.distinctUntilChanged()
    override val trackersExport: Flow<Boolean> = CurioStore.trackersExport
    override val otherTrackers: Flow<List<String>> = CurioTrackerRatings.connectedNames

    override val lastMood: Flow<CurioMoodId> = CurioStore.mood.map { mood ->
        CurioMoodId.entries.firstOrNull { it.name == mood.name } ?: CurioMoodId.ForYou
    }

    override suspend fun setAskAfterWatching(on: Boolean) = CurioStore.setAskAfterWatching(on)
    override suspend fun setTraktImport(on: Boolean) = CurioStore.setTraktImport(on)
    override suspend fun setTraktExport(on: Boolean) = CurioStore.setTraktExport(on)
    override suspend fun setTrackersExport(on: Boolean) = CurioStore.setTrackersExport(on)

    override suspend fun setLastMood(mood: CurioMoodId) {
        CurioStore.setMood(CurioMood.entries.firstOrNull { it.name == mood.name } ?: CurioMood.ForYou)
    }
}
