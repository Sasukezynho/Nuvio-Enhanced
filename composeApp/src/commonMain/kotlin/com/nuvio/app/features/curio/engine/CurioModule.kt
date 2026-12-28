package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.curio.CurioHomePicks
import com.nuvio.app.features.curio.CurioStore
import com.nuvio.app.features.curio.contract.CurioPicksSource
import com.nuvio.app.features.curio.contract.CurioSettingsSource

/**
 * Central dependency provider / bootstrapper for the Curio system in Compose Multiplatform.
 */
object CurioModule {
    val store: CurioStore get() = CurioStore
    val picksSource: CurioPicksSource get() = CurioPicksStore
    val settingsSource: CurioSettingsSource get() = CurioSettingsStore
    val tmdbGateway: TmdbGateway get() = KtorTmdbGateway

    fun ensureStarted() {
        CurioStore.startObservingProfiles()
        CurioPicksStore.start()
        CurioHomePicks.start(CurioPicksStore)
    }
}
