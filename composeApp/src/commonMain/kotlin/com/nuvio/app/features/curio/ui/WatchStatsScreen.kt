package com.nuvio.app.features.curio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.curio.CURIO_LEVEL_TITLE_STARTS
import com.nuvio.app.features.curio.CurioCatalogFeed
import com.nuvio.app.features.curio.CurioGenreShare
import com.nuvio.app.features.curio.CurioLevelCache
import com.nuvio.app.features.curio.CurioStore
import com.nuvio.app.features.curio.CurioTitleRuntimes
import com.nuvio.app.features.curio.CurioTrait
import com.nuvio.app.features.curio.CurioWatchStats
import com.nuvio.app.features.curio.buildCurioWatchStats
import com.nuvio.app.features.curio.contract.CurioHealth
import com.nuvio.app.features.curio.contract.CurioRatedTitle
import com.nuvio.app.features.curio.contract.CurioTasteSummary
import com.nuvio.app.features.curio.curioLevelTitleIndex
import com.nuvio.app.features.curio.curioTraitsOf
import com.nuvio.app.features.curio.curioXpToReach
import com.nuvio.app.features.curio.engine.CurioModule
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

enum class RatedKind { Loved, Liked, NotForMe }
enum class WatchStatsRange(val days: Int?) { Week(7), Month(30), All(null) }

private val TasteDnaPalette = listOf(
    Color(0xFF6C63FF),
    Color(0xFFFF6B6B),
    Color(0xFF4ECDC4),
    Color(0xFFFFD166),
    Color(0xFF06D6A0),
    Color(0xFF118AB2),
    Color(0xFFEF476F),
    Color(0xFF8D99AE),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WatchStatsScreen(
    onBack: () -> Unit,
    onRollGenre: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    var range by remember { mutableStateOf(WatchStatsRange.All) }
    var loading by remember { mutableStateOf(true) }
    var allStats by remember { mutableStateOf<CurioWatchStats?>(null) }
    var rangeStats by remember { mutableStateOf<CurioWatchStats?>(null) }
    var selectedGenre by remember { mutableStateOf<CurioGenreShare?>(null) }
    var openedRated by remember { mutableStateOf<RatedKind?>(null) }

    val curioState by CurioStore.state.collectAsStateWithLifecycle()
    val taste by CurioModule.picksSource.taste.collectAsStateWithLifecycle(initialValue = null)
    val health by CurioModule.picksSource.health.collectAsStateWithLifecycle(initialValue = null)

    LaunchedEffect(range) {
        loading = true
        val profileId = ProfileRepository.activeProfileId
        val result = withContext(Dispatchers.Default) {
            WatchProgressRepository.ensureLoaded()
            WatchedRepository.ensureLoaded()
            LibraryRepository.ensureLoaded()
            val progress = WatchProgressRepository.uiState.value.entries
            val watched = WatchedRepository.uiState.value.items
            val library = LibraryRepository.uiState.value.items
            val fullyWatched = WatchedRepository.fullyWatchedSeriesKeys.value
            val genresById = HashMap<String, List<String>>()
            CurioCatalogFeed.sections.value.forEach { section ->
                section.items.forEach { item ->
                    if (item.genres.isNotEmpty()) genresById.getOrPut(item.id.trim().lowercase()) { item.genres }
                }
            }
            val full = buildCurioWatchStats(
                progress = progress,
                genresById = genresById,
                watchedItems = watched,
                runtimesByTitleKey = emptyMap<String, CurioTitleRuntimes>(),
                libraryItems = library,
                fullyWatchedSeriesIds = fullyWatched,
            )
            CurioLevelCache.save(profileId, full)
            val days = range.days
            val filtered = if (days == null) null else {
                val cutoff = Clock.System.now().toEpochMilliseconds() - days * 86_400_000L
                buildCurioWatchStats(
                    progress = progress.filter { it.lastUpdatedEpochMs >= cutoff },
                    genresById = genresById,
                    watchedItems = watched.filter { it.markedAtEpochMs >= cutoff },
                    runtimesByTitleKey = emptyMap(),
                    libraryItems = library,
                    fullyWatchedSeriesIds = emptySet(),
                )
            }
            full to filtered
        }
        allStats = result.first
        rangeStats = result.second
        loading = false
    }

    val shown = rangeStats ?: allStats

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.colors.background),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = null, tint = tokens.colors.textPrimary)
            }
            Text(
                text = stringResource(Res.string.curio_stats_page_title),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.Bold,
            )
        }

        if (loading && allStats == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(color = tokens.colors.accent)
                    Text(stringResource(Res.string.curio_stats_loading), color = tokens.colors.textMuted)
                }
            }
            return
        }

        val full = allStats
        if (full == null || (full.totalWatchedMs == 0L && full.titlesWatched == 0)) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(Res.string.curio_stats_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.colors.textMuted,
                )
            }
            return
        }

        val currentShown = shown ?: full
        val traits = curioTraitsOf(currentShown)
        val levelTitle = levelTitleString(curioLevelTitleIndex(full.level))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Range selector
            item(key = "range") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        WatchStatsRange.Week to Res.string.curio_stats_range_week,
                        WatchStatsRange.Month to Res.string.curio_stats_range_month,
                        WatchStatsRange.All to Res.string.curio_stats_range_all,
                    ).forEach { (itemRange, labelRes) ->
                        val selected = range == itemRange
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (selected) tokens.colors.accent else tokens.colors.surface)
                                .clickable { range = itemRange }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) Color.White else tokens.colors.textPrimary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            // Level & XP card
            item(key = "level") {
                StatsCard {
                    Text(
                        text = stringResource(Res.string.curio_stats_level_line, full.level, levelTitle),
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(Res.string.curio_stats_xp_progress, full.xp.toString(), full.nextLevelXp.toString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.accent,
                    )
                    LinearProgressIndicator(
                        progress = { full.levelProgress },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                        color = tokens.colors.accent,
                        trackColor = tokens.colors.overlaySelected,
                    )
                    Text(
                        text = stringResource(
                            Res.string.curio_stats_xp_next,
                            (full.nextLevelXp - full.xp).coerceAtLeast(0L).toString(),
                            full.level + 1,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.colors.textMuted,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(Res.string.curio_stats_ladder_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.colors.textSecondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(CURIO_LEVEL_TITLE_STARTS.indices.toList()) { idx ->
                            val startLvl = CURIO_LEVEL_TITLE_STARTS[idx]
                            val unlocked = full.level >= startLvl
                            val isCurrent = idx == curioLevelTitleIndex(full.level)
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isCurrent) tokens.colors.accent.copy(alpha = 0.2f) else tokens.colors.overlaySelected.copy(alpha = 0.45f))
                                    .border(1.dp, if (isCurrent) tokens.colors.accent else Color.Transparent, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = stringResource(Res.string.curio_stats_lv, startLvl),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (unlocked) tokens.colors.accent else tokens.colors.textMuted,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = levelTitleString(idx),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (unlocked) tokens.colors.textPrimary else tokens.colors.textMuted,
                                )
                            }
                        }
                    }
                }
            }

            // Summary metrics
            item(key = "metrics") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricBox(
                        label = stringResource(Res.string.curio_stats_watch_time),
                        value = formatDuration(currentShown.totalWatchedMs),
                        modifier = Modifier.weight(1f),
                    )
                    MetricBox(
                        label = stringResource(Res.string.curio_stats_titles),
                        value = currentShown.titlesWatched.toString(),
                        modifier = Modifier.weight(1f),
                    )
                    MetricBox(
                        label = stringResource(Res.string.curio_stats_episodes),
                        value = currentShown.episodesWatched.toString(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Movie vs Series balance
            if (currentShown.totalWatchedMs > 0L) {
                item(key = "balance") {
                    StatsCard {
                        Text(
                            text = stringResource(Res.string.curio_stats_balance_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)),
                        ) {
                            if (currentShown.movieShare > 0f) {
                                Box(Modifier.weight(currentShown.movieShare).fillMaxSize().background(tokens.colors.accent))
                            }
                            if (currentShown.seriesShare > 0f) {
                                Box(Modifier.weight(currentShown.seriesShare).fillMaxSize().background(Color(0xFF4ECDC4)))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "${stringResource(Res.string.curio_stats_balance_movies)} · ${(currentShown.movieShare * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.accent,
                            )
                            Text(
                                "${stringResource(Res.string.curio_stats_balance_series)} · ${(currentShown.seriesShare * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF4ECDC4),
                            )
                        }
                    }
                }
            }

            // Taste DNA donut chart + interactive genre breakdown
            item(key = "dna") {
                StatsCard {
                    Text(
                        text = stringResource(Res.string.curio_stats_taste_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    if (currentShown.genres.isEmpty()) {
                        Text(
                            text = stringResource(Res.string.curio_stats_taste_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textMuted,
                        )
                    } else {
                        Text(
                            text = stringResource(Res.string.curio_stats_taste_sub, currentShown.titlesWithGenres),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textMuted,
                        )
                        if (traits.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                traits.forEach { trait ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(tokens.colors.accent.copy(alpha = 0.16f))
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = traitLabel(trait),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.colors.accent,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            TasteDnaDonut(
                                shares = currentShown.genres.map { it.share } + listOfNotNull(currentShown.othersShare.takeIf { it > 0.01f }),
                                modifier = Modifier.size(120.dp),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                currentShown.genres.forEachIndexed { idx, genre ->
                                    val color = TasteDnaPalette[idx % TasteDnaPalette.size]
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { selectedGenre = genre }
                                            .padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                                        Text(
                                            text = genre.genre,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.colors.textPrimary,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "${(genre.share * 100).toInt()}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.colors.textMuted,
                                        )
                                    }
                                }
                                if (currentShown.othersShare > 0.01f) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Box(Modifier.size(10.dp).clip(CircleShape).background(TasteDnaPalette.last()))
                                        Text(
                                            text = stringResource(Res.string.curio_stats_others),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.colors.textMuted,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "${(currentShown.othersShare * 100).toInt()}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.colors.textMuted,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Rated counts tiles
            item(key = "rated_tiles") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RatedTile(
                        label = stringResource(Res.string.curio_stats_rated_loved),
                        count = curioState.loved.size,
                        icon = { DoubleThumbUpIcon(tint = tokens.colors.accent, size = 16.dp) },
                        onClick = { openedRated = RatedKind.Loved },
                        modifier = Modifier.weight(1f),
                    )
                    RatedTile(
                        label = stringResource(Res.string.curio_stats_rated_liked),
                        count = curioState.liked.size,
                        icon = { Icon(Icons.Filled.ThumbUp, null, tint = Color(0xFF4ECDC4), modifier = Modifier.size(16.dp)) },
                        onClick = { openedRated = RatedKind.Liked },
                        modifier = Modifier.weight(1f),
                    )
                    RatedTile(
                        label = stringResource(Res.string.curio_stats_rated_not),
                        count = curioState.dismissed.size,
                        icon = { Icon(Icons.Filled.ThumbDown, null, tint = tokens.colors.textMuted, modifier = Modifier.size(16.dp)) },
                        onClick = { openedRated = RatedKind.NotForMe },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Your taste (from Curio engine)
            taste?.let { summary ->
                item(key = "taste_summary") { TasteSummaryCard(summary) }
            }

            // How Curio is doing
            health?.let { h ->
                item(key = "health") { HealthCard(h) }
            }
        }
    }

    selectedGenre?.let { genre ->
        Dialog(onDismissRequest = { selectedGenre = null }) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = tokens.colors.surface,
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(genre.genre, style = MaterialTheme.typography.titleLarge, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold)
                            Text(
                                text = pluralStringResource(Res.plurals.curio_stats_genre_sub, genre.titles, (genre.share * 100).toInt(), genre.titles),
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                            )
                        }
                        IconButton(onClick = { selectedGenre = null }) {
                            Icon(Icons.Filled.Close, null, tint = tokens.colors.textMuted)
                        }
                    }
                    if (genre.examples.isNotEmpty()) {
                        Text(stringResource(Res.string.curio_stats_watched_in_taste), style = MaterialTheme.typography.labelMedium, color = tokens.colors.textMuted)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(genre.examples) { ex ->
                                Column(Modifier.width(72.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (!ex.poster.isNullOrBlank()) {
                                        NuvioAsyncImage(
                                            imageUrl = ex.poster,
                                            contentDescription = ex.name,
                                            modifier = Modifier.size(width = 72.dp, height = 108.dp).clip(RoundedCornerShape(8.dp)),
                                            contentScale = ContentScale.Crop,
                                        )
                                    }
                                    Text(ex.name, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Button(
                        onClick = {
                            val name = genre.genre
                            selectedGenre = null
                            onRollGenre(name)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = tokens.colors.accent),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Casino, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(Res.string.curio_stats_roll_like), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    openedRated?.let { kind ->
        val keys = when (kind) {
            RatedKind.Loved -> curioState.loved
            RatedKind.Liked -> curioState.liked
            RatedKind.NotForMe -> curioState.dismissed
        }
        val known: List<CurioRatedTitle> = remember(keys) { CurioModule.picksSource.ratedTitles(keys) }
        Dialog(onDismissRequest = { openedRated = null }) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = tokens.colors.surface,
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(
                                when (kind) {
                                    RatedKind.Loved -> Res.string.curio_stats_rated_loved
                                    RatedKind.Liked -> Res.string.curio_stats_rated_liked
                                    RatedKind.NotForMe -> Res.string.curio_stats_rated_not
                                },
                            ),
                            style = MaterialTheme.typography.titleLarge,
                            color = tokens.colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { openedRated = null }) {
                            Icon(Icons.Filled.Close, null, tint = tokens.colors.textMuted)
                        }
                    }
                    when {
                        keys.isEmpty() -> Text(stringResource(Res.string.curio_stats_rated_empty), color = tokens.colors.textMuted)
                        known.isEmpty() -> Text(stringResource(Res.string.curio_stats_rated_unknown), color = tokens.colors.textMuted)
                        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(known, key = { it.key }) { item ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    if (!item.poster.isNullOrBlank()) {
                                        NuvioAsyncImage(
                                            imageUrl = item.poster,
                                            contentDescription = item.name,
                                            modifier = Modifier.size(width = 36.dp, height = 54.dp).clip(RoundedCornerShape(6.dp)),
                                            contentScale = ContentScale.Crop,
                                        )
                                    }
                                    Text(item.name, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textPrimary, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsCard(content: @Composable () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(tokens.colors.surface)
            .border(1.dp, tokens.colors.borderDefault, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

@Composable
private fun MetricBox(label: String, value: String, modifier: Modifier = Modifier) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tokens.colors.surface)
            .border(1.dp, tokens.colors.borderDefault, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RatedTile(
    label: String,
    count: Int,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tokens.colors.surface)
            .border(1.dp, tokens.colors.borderDefault, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon()
        Text(count.toString(), style = MaterialTheme.typography.titleMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TasteDnaDonut(shares: List<Float>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val total = shares.sum().coerceAtLeast(0.001f)
        var start = -90f
        shares.forEachIndexed { idx, s ->
            val sweep = (s / total) * 360f
            drawArc(
                color = TasteDnaPalette[idx % TasteDnaPalette.size],
                startAngle = start,
                sweepAngle = sweep - 2f,
                useCenter = false,
                style = Stroke(width = 18.dp.toPx(), cap = StrokeCap.Butt),
            )
            start += sweep
        }
    }
}

@Composable
private fun TasteSummaryCard(summary: CurioTasteSummary) {
    val tokens = MaterialTheme.nuvio
    StatsCard {
        Text(
            text = stringResource(Res.string.curio_taste_title),
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.textPrimary,
            fontWeight = FontWeight.Bold,
        )
        summary.lately?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = tokens.colors.accent)
        }
        if (summary.genres.isEmpty() && summary.decades.isEmpty() && summary.languages.isEmpty()) {
            Text(stringResource(Res.string.curio_taste_learning), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
        } else {
            if (summary.genres.isNotEmpty()) TasteBarsBlock(stringResource(Res.string.curio_taste_genres), summary.genres)
            if (summary.decades.isNotEmpty()) TasteBarsBlock(stringResource(Res.string.curio_taste_decades), summary.decades)
            if (summary.languages.isNotEmpty()) TasteBarsBlock(stringResource(Res.string.curio_taste_languages), summary.languages)
        }
        if (summary.people.isNotEmpty()) {
            Text(stringResource(Res.string.curio_taste_people), style = MaterialTheme.typography.labelMedium, color = tokens.colors.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                summary.people.forEach { person ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp)) {
                        if (!person.photo.isNullOrBlank()) {
                            NuvioAsyncImage(
                                imageUrl = person.photo,
                                contentDescription = person.name,
                                modifier = Modifier.size(48.dp).clip(CircleShape),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        Text(person.name, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun TasteBarsBlock(title: String, bars: List<com.nuvio.app.features.curio.contract.CurioTasteBar>) {
    val tokens = MaterialTheme.nuvio
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = tokens.colors.textSecondary)
        bars.forEach { bar ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(bar.label, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textPrimary, modifier = Modifier.width(88.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(
                    progress = { bar.share.coerceIn(0f, 1f) },
                    modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = tokens.colors.accent,
                    trackColor = tokens.colors.overlaySelected,
                )
                Text("${(bar.share * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted)
            }
        }
    }
}

@Composable
private fun HealthCard(health: CurioHealth) {
    val tokens = MaterialTheme.nuvio
    StatsCard {
        Text(stringResource(Res.string.curio_health_title), style = MaterialTheme.typography.titleMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold)
        Text(stringResource(Res.string.curio_health_sub), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
        if (health.shown == 0) {
            Text(stringResource(Res.string.curio_health_none), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                HealthNum(stringResource(Res.string.curio_health_shown), health.shown)
                HealthNum(stringResource(Res.string.curio_health_opened), health.opened)
                HealthNum(stringResource(Res.string.curio_health_played), health.played)
                HealthNum(stringResource(Res.string.curio_health_finished), health.finished)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                HealthNum(stringResource(Res.string.curio_health_rated), health.rated)
                HealthNum(stringResource(Res.string.curio_health_hidden), health.hidden)
            }
        }
    }
}

@Composable
private fun HealthNum(label: String, value: Int) {
    val tokens = MaterialTheme.nuvio
    Column {
        Text(value.toString(), style = MaterialTheme.typography.titleMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted)
    }
}

@Composable
private fun formatDuration(ms: Long): String {
    val totalMinutes = (ms / 60_000L).toInt()
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    return when {
        days > 0 && hours > 0 -> stringResource(Res.string.curio_stats_duration_dh, days, hours)
        days > 0 -> stringResource(Res.string.curio_stats_duration_d, days)
        hours > 0 && minutes > 0 -> stringResource(Res.string.curio_stats_duration_hm, hours, minutes)
        hours > 0 -> stringResource(Res.string.curio_stats_duration_h, hours)
        else -> stringResource(Res.string.curio_stats_duration_m, minutes)
    }
}

@Composable
private fun traitLabel(trait: CurioTrait): String = stringResource(
    when (trait) {
        CurioTrait.Balanced -> Res.string.curio_trait_balanced
        CurioTrait.FilmFan -> Res.string.curio_trait_film_fan
        CurioTrait.SeriesDevotee -> Res.string.curio_trait_series_devotee
        CurioTrait.BingeReady -> Res.string.curio_trait_binge_ready
        CurioTrait.WideTaste -> Res.string.curio_trait_wide_taste
    },
)

@Composable
private fun levelTitleString(index: Int): String = stringResource(
    when (index) {
        0 -> Res.string.curio_level_title_1
        1 -> Res.string.curio_level_title_2
        2 -> Res.string.curio_level_title_3
        3 -> Res.string.curio_level_title_4
        4 -> Res.string.curio_level_title_5
        5 -> Res.string.curio_level_title_6
        6 -> Res.string.curio_level_title_7
        7 -> Res.string.curio_level_title_8
        else -> Res.string.curio_level_title_9
    },
)
