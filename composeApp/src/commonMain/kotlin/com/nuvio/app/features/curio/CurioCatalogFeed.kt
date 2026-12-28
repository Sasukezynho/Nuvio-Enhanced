package com.nuvio.app.features.curio

import com.nuvio.app.features.home.HomeCatalogSection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The catalog rows Home has already loaded, shared with Curio so it can reuse
 * already-fetched titles and genres without extra network requests.
 */
object CurioCatalogFeed {
    private val _sections = MutableStateFlow<List<HomeCatalogSection>>(emptyList())
    val sections: StateFlow<List<HomeCatalogSection>> = _sections.asStateFlow()

    fun publish(sections: List<HomeCatalogSection>) {
        _sections.value = sections.filter { section ->
            !isCurioHomeKey(section.key) && section.addonName != CURIO_HOME_ADDON_NAME
        }
    }
}

const val CURIO_HOME_ADDON_ID = "curio"
const val CURIO_HOME_ADDON_NAME = "Curio"
const val CURIO_HOME_MANIFEST_URL = "curio://home"
