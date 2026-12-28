package com.nuvio.app.features.curio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.curio.CurioHomeType
import com.nuvio.app.features.curio.CurioMood
import com.nuvio.app.features.curio.CurioStore
import com.nuvio.app.features.curio.contract.CurioRating
import com.nuvio.app.features.curio.curioRowHomeKey
import com.nuvio.app.features.curio.engine.CurioModule
import com.nuvio.app.features.curio.homeRowTitle
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun CurioSettingsPage(
    isTablet: Boolean = false,
    onBack: (() -> Unit)? = null,
    onOpenWatchStats: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val scope = rememberCoroutineScope()
    val settingsSource = CurioModule.settingsSource
    val picksSource = CurioModule.picksSource

    val storeState by CurioStore.state.collectAsStateWithLifecycle()
    val homeRowKeys by CurioStore.homeRowKeys.collectAsStateWithLifecycle()
    val trailersOn by CurioStore.trailersOn.collectAsStateWithLifecycle()
    val trailersMuted by CurioStore.trailersMuted.collectAsStateWithLifecycle()
    val askAfterWatching by settingsSource.askAfterWatching.collectAsStateWithLifecycle(initialValue = true)
    val traktConnected by settingsSource.traktConnected.collectAsStateWithLifecycle(initialValue = false)
    val traktImport by settingsSource.traktImport.collectAsStateWithLifecycle(initialValue = false)
    val traktExport by settingsSource.traktExport.collectAsStateWithLifecycle(initialValue = false)
    val trackersExport by settingsSource.trackersExport.collectAsStateWithLifecycle(initialValue = false)
    val otherTrackers by settingsSource.otherTrackers.collectAsStateWithLifecycle(initialValue = emptyList())

    var showHiddenDialog by rememberSaveable { mutableStateOf(false) }

    val hiddenKeys = remember(storeState.dismissed, storeState.ratedAt) {
        val times = storeState.ratedAt.orEmpty()
        storeState.dismissed.distinct().sortedByDescending { times[it] ?: 0L }
    }
    val hiddenItems = remember(hiddenKeys) {
        val known = picksSource.ratedTitles(hiddenKeys).associateBy { it.key }
        hiddenKeys.map { key -> HiddenTitleItem(key, known[key]?.name, known[key]?.poster) }
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (onBack != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = null, tint = tokens.colors.textPrimary)
                }
                Text(
                    text = stringResource(Res.string.curio_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = if (isTablet) 24.dp else 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "stats_link") {
                SettingsGroup(isTablet = isTablet) {
                    SettingsNavigationRow(
                        title = stringResource(Res.string.curio_stats_page_title),
                        description = stringResource(Res.string.curio_stats_taste_title),
                        icon = Icons.Filled.BarChart,
                        isTablet = isTablet,
                        onClick = onOpenWatchStats,
                    )
                }
            }

            item(key = "home_rows") {
                SettingsSection(title = "Home Rows", isTablet = isTablet) {
                    SettingsGroup(isTablet = isTablet) {
                    CurioHomeType.entries.forEachIndexed { idx, section ->
                        if (idx > 0) SettingsGroupDivider(isTablet)
                        if (section.hasMoods) {
                            var expanded by rememberSaveable(section.storageKey) { mutableStateOf(false) }
                            val onCount = CurioMood.entries.count { curioRowHomeKey(section, it) in homeRowKeys }
                            Column(Modifier.fillMaxWidth()) {
                                SettingsNavigationRow(
                                    title = section.homeRowTitle(),
                                    description = if (onCount == 0) "No rows enabled" else "$onCount row(s) enabled",
                                    isTablet = isTablet,
                                    trailingContent = {
                                        Icon(
                                            imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                            contentDescription = null,
                                            tint = tokens.colors.textMuted,
                                        )
                                    },
                                    onClick = { expanded = !expanded },
                                )
                                if (expanded) {
                                    CurioMood.entries.forEach { mood ->
                                        val shown = curioRowHomeKey(section, mood) in homeRowKeys
                                        SettingsSwitchRow(
                                            title = mood.homeRowTitle(),
                                            description = "Show ${section.homeRowTitle().lowercase()} · ${mood.homeRowTitle().lowercase()} on Home",
                                            checked = shown,
                                            isTablet = isTablet,
                                            onCheckedChange = { checked ->
                                                scope.launch { CurioStore.setHomeRow(section, mood, checked) }
                                            },
                                        )
                                    }
                                }
                            }
                        } else {
                            val shown = curioRowHomeKey(section, CurioMood.ForYou) in homeRowKeys
                            SettingsSwitchRow(
                                title = section.homeRowTitle(),
                                description = "Show a ${section.homeRowTitle().lowercase()} row on Home",
                                checked = shown,
                                isTablet = isTablet,
                                onCheckedChange = { checked ->
                                    scope.launch { CurioStore.setHomeRow(section, CurioMood.ForYou, checked) }
                                },
                            )
                        }
                    }
                }
            }
        }

        item(key = "ratings") {
            SettingsSection(title = stringResource(Res.string.curio_settings_ratings), isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.curio_settings_ask_title),
                        description = stringResource(Res.string.curio_settings_ask_sub),
                        checked = askAfterWatching,
                        isTablet = isTablet,
                        onCheckedChange = { checked -> scope.launch { settingsSource.setAskAfterWatching(checked) } },
                    )
                    if (traktConnected) {
                        SettingsGroupDivider(isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.curio_settings_trakt_import_title),
                            description = stringResource(Res.string.curio_settings_trakt_import_sub),
                            checked = traktImport,
                            isTablet = isTablet,
                            onCheckedChange = { checked -> scope.launch { settingsSource.setTraktImport(checked) } },
                        )
                        SettingsGroupDivider(isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.curio_settings_trakt_export_title),
                            description = stringResource(Res.string.curio_settings_trakt_export_sub),
                            checked = traktExport,
                            isTablet = isTablet,
                            onCheckedChange = { checked -> scope.launch { settingsSource.setTraktExport(checked) } },
                        )
                    }
                    if (otherTrackers.isNotEmpty()) {
                        SettingsGroupDivider(isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.curio_settings_trackers_export_title),
                            description = stringResource(Res.string.curio_settings_trackers_export_sub, otherTrackers.joinToString(", ")),
                            checked = trackersExport,
                            isTablet = isTablet,
                            onCheckedChange = { checked -> scope.launch { settingsSource.setTrackersExport(checked) } },
                        )
                    }
                }
            }
        }

        item(key = "hidden") {
            SettingsSection(title = stringResource(Res.string.curio_settings_hidden_title), isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsNavigationRow(
                        title = stringResource(Res.string.curio_settings_hidden_row_title),
                        description = stringResource(Res.string.curio_settings_hidden_row_sub),
                        icon = Icons.Filled.VisibilityOff,
                        isTablet = isTablet,
                        trailingContent = {
                            Text(
                                text = if (hiddenKeys.isEmpty()) stringResource(Res.string.curio_settings_hidden_none) else hiddenKeys.size.toString(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.colors.textMuted,
                            )
                        },
                        onClick = { showHiddenDialog = true },
                    )
                }
            }
        }

        item(key = "trailers") {
            SettingsSection(title = "Trailers", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = "Trailers on Curio",
                        description = "Play a title's trailer while browsing Curio",
                        checked = trailersOn,
                        isTablet = isTablet,
                        onCheckedChange = { checked -> scope.launch { CurioStore.setTrailersOn(checked) } },
                    )
                    SettingsGroupDivider(isTablet)
                    SettingsSwitchRow(
                        title = "Play trailers muted",
                        description = "Curio's trailers play without sound",
                        checked = trailersMuted,
                        isTablet = isTablet,
                        onCheckedChange = { checked -> scope.launch { CurioStore.setTrailersMuted(checked) } },
                    )
                }
            }
        }
    }
    }

    if (showHiddenDialog) {
        CurioHiddenTitlesDialog(
            items = hiddenItems,
            onUnhide = { item -> scope.launch { picksSource.rate(item.key, CurioRating.Cleared) } },
            onDismiss = { showHiddenDialog = false },
        )
    }
}
