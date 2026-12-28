package com.nuvio.app.features.curio.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.curio.CurioReaction
import com.nuvio.app.features.curio.contract.CurioMoodId
import com.nuvio.app.features.curio.contract.CurioPick
import com.nuvio.app.features.curio.contract.CurioRating
import com.nuvio.app.features.curio.toMetaPreview
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

@Composable
fun CurioScreen(
    modifier: Modifier = Modifier,
    onPosterClick: ((MetaPreview) -> Unit)? = null,
    onPlayClick: ((MetaPreview) -> Unit)? = null,
    onOpenWatchStats: () -> Unit = {},
) {
    LaunchedEffect(Unit) {
        CurioController.start()
        CurioController.refreshLevel()
        CurioDicePreset.take()?.let { genre ->
            CurioController.dice.openWithGenre(genre)
        }
    }

    val page by CurioController.page.collectAsStateWithLifecycle()
    val focusedPick by CurioController.focusedPick.collectAsStateWithLifecycle()
    val focusState by CurioController.focus.collectAsStateWithLifecycle()
    val focusedRating by CurioController.focusedRating.collectAsStateWithLifecycle()
    val levelSummary by CurioController.level.collectAsStateWithLifecycle()

    var showRatingDialog by remember { mutableStateOf(false) }
    var showWhyDialog by remember { mutableStateOf(false) }
    val celebration = remember { RateCelebration() }

    val activePick = remember(page.picks, focusedPick) {
        val current = focusedPick
        if (current != null && page.picks.any { it.key == current.key }) current else page.picks.firstOrNull()
    }

    LaunchedEffect(activePick?.key) {
        val pick = activePick ?: return@LaunchedEffect
        CurioController.selectPick(pick)
        delay(1_000L)
        CurioController.reportShown(pick.key)
    }

    val tokens = MaterialTheme.nuvio
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomOverlay = LocalNuvioBottomNavigationOverlayPadding.current

    Box(modifier = modifier.fillMaxSize()) {
        // Cinematic backdrop behind the screen
        val backdropUrl = activePick?.backdrop
            ?: focusState.backdrop?.takeIf { it.first == activePick?.key }?.second
        if (!backdropUrl.isNullOrBlank()) {
            NuvioAsyncImage(
                imageUrl = backdropUrl,
                contentDescription = "",
                modifier = Modifier.fillMaxWidth().height(420.dp),
                contentScale = ContentScale.Crop,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to tokens.colors.background.copy(alpha = 0.55f),
                            0.55f to tokens.colors.background.copy(alpha = 0.82f),
                            1f to tokens.colors.background,
                        ),
                    ),
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = statusTop + 12.dp,
                bottom = bottomOverlay + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header: Curio logo + Watch stats pill + Roll the dice button
            item(key = "header") {
                CurioHeader(
                    levelText = levelSummary?.let { stringResource(Res.string.curio_stats_lv, it.level) },
                    levelProgress = levelSummary?.progress,
                    building = page.building,
                    onRefresh = { CurioController.retry() },
                    onOpenStats = onOpenWatchStats,
                    onOpenDice = { CurioController.dice.open() },
                )
            }

            // Type tabs: All, Movies, Series, Documentary, Anime
            item(key = "types") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    val types = listOf(
                        CurioTypeChoice.All to Res.string.curio_kind_all,
                        CurioTypeChoice.Films to Res.string.curio_kind_movies,
                        CurioTypeChoice.Series to Res.string.curio_kind_series,
                        CurioTypeChoice.Documentary to Res.string.curio_filter_documentary,
                        CurioTypeChoice.Anime to Res.string.curio_filter_anime,
                    )
                    items(types) { (choice, labelRes) ->
                        val selected = page.typeChoice == choice
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(
                                    if (selected) tokens.colors.accent
                                    else tokens.colors.surface.copy(alpha = 0.82f),
                                )
                                .border(
                                    1.dp,
                                    if (selected) tokens.colors.accent else tokens.colors.borderDefault,
                                    RoundedCornerShape(20.dp),
                                )
                                .clickable { CurioController.setType(choice) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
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

            // Mood carousel (General view only)
            if (page.moodsShown) {
                item(key = "moods") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                        ) {
                            items(CurioMoodId.entries) { mood ->
                                val selected = page.mood == mood
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            if (selected) tokens.colors.overlaySelected
                                            else Color.Transparent,
                                        )
                                        .border(
                                            1.dp,
                                            if (selected) tokens.colors.accent.copy(alpha = 0.7f) else tokens.colors.borderDefault.copy(alpha = 0.5f),
                                            RoundedCornerShape(14.dp),
                                        )
                                        .clickable { CurioController.setMood(mood) }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                ) {
                                    Text(
                                        text = moodLabel(mood),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) tokens.colors.accent else tokens.colors.textSecondary,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    )
                                }
                            }
                        }
                        Text(
                            text = moodDescription(page.mood),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textMuted,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            } else {
                item(key = "moods_off") {
                    Text(
                        text = stringResource(
                            if (page.typeChoice == CurioTypeChoice.Documentary) Res.string.curio_moods_off_documentary
                            else Res.string.curio_moods_off_anime,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }

            if (page.refreshFailed) {
                item(key = "refresh_failed") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(tokens.colors.surface.copy(alpha = 0.9f))
                            .clickable { CurioController.retry() }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Refresh, null, tint = tokens.colors.accent, modifier = Modifier.size(18.dp))
                        Text(
                            text = stringResource(Res.string.curio_update_failed_retry),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textPrimary,
                        )
                    }
                }
            }

            when (page.phase) {
                CurioPageState.Phase.Loading -> item(key = "loading") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 80.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = tokens.colors.accent)
                        Text(
                            text = stringResource(Res.string.curio_updating),
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.colors.textMuted,
                        )
                    }
                }

                CurioPageState.Phase.Failed -> item(key = "failed") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.curio_load_failed),
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Button(
                            onClick = { CurioController.retry() },
                            colors = ButtonDefaults.buttonColors(containerColor = tokens.colors.accent),
                        ) {
                            Text(stringResource(Res.string.curio_retry))
                        }
                    }
                }

                CurioPageState.Phase.Empty -> item(key = "empty") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.curio_empty_shelf),
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedButton(onClick = {
                            CurioController.setType(CurioTypeChoice.All)
                            CurioController.setMood(CurioMoodId.ForYou)
                        }) {
                            Text(stringResource(Res.string.curio_empty_show_all))
                        }
                    }
                }

                CurioPageState.Phase.Ready -> {
                    activePick?.let { pick ->
                        item(key = "hero_${pick.key}") {
                            CurioHeroCard(
                                pick = pick,
                                logoUrl = pick.logo ?: focusState.logo?.takeIf { it.first == pick.key }?.second,
                                inLibrary = focusState.inLibrary,
                                watched = focusState.watched,
                                rating = focusedRating,
                                coldStartSubtitle = page.subtitle,
                                onPlay = {
                                    CurioController.reportOpened(pick.key)
                                    val preview = pick.toMetaPreview()
                                    if (onPlayClick != null) onPlayClick(preview) else onPosterClick?.invoke(preview)
                                },
                                onDetails = {
                                    CurioController.reportOpened(pick.key)
                                    onPosterClick?.invoke(pick.toMetaPreview())
                                },
                                onRate = { showRatingDialog = true },
                                onNotForMe = {
                                    celebration.play(CurioReaction.Hidden)
                                    CurioController.rate(pick, CurioRating.NotForMe)
                                },
                                onWhy = { showWhyDialog = true },
                                onToggleLibrary = { CurioController.toggleLibrary(pick) },
                                onToggleWatched = { CurioController.toggleWatched(pick) },
                            )
                        }
                    }

                    item(key = "shelf_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (page.moodsShown) moodLabel(page.mood) else stringResource(
                                    if (page.typeChoice == CurioTypeChoice.Documentary) Res.string.curio_filter_documentary
                                    else Res.string.curio_filter_anime,
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                color = tokens.colors.textPrimary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = pluralStringResource(Res.plurals.curio_shelf_count, page.picks.size, page.picks.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                            )
                        }
                    }

                    item(key = "shelf_row") {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                        ) {
                            items(page.picks, key = { it.key }) { pick ->
                                val isSelected = pick.key == activePick?.key
                                CurioPosterCard(
                                    pick = pick,
                                    selected = isSelected,
                                    onClick = {
                                        if (isSelected) {
                                            CurioController.reportOpened(pick.key)
                                            onPosterClick?.invoke(pick.toMetaPreview())
                                        } else {
                                            CurioController.selectPick(pick)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Undo toast bar when a title is hidden
        page.undo?.let { notice ->
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = bottomOverlay + 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(tokens.colors.surface.copy(alpha = 0.96f))
                    .border(1.dp, tokens.colors.borderDefault, RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.curio_hidden_notice, notice.title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(Res.string.curio_undo),
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.colors.accent,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { CurioController.undoHide() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        RateCelebrationOverlay(celebration)

        if (showRatingDialog && activePick != null) {
            CurioRatingDialog(
                title = activePick.title,
                posterUrl = activePick.poster,
                currentReaction = focusedRating?.toReaction(),
                onSelect = { reaction ->
                    val rating = when (reaction) {
                        CurioReaction.Loved -> CurioRating.Loved
                        CurioReaction.Liked -> CurioRating.Liked
                        CurioReaction.Hidden -> CurioRating.NotForMe
                        CurioReaction.Cleared -> CurioRating.Cleared
                    }
                    celebration.play(reaction)
                    CurioController.rate(activePick, rating)
                },
                onDismiss = { showRatingDialog = false },
            )
        }

        if (showWhyDialog && activePick != null) {
            CurioWhyDialog(
                pick = activePick,
                onDismiss = { showWhyDialog = false },
            )
        }

        CurioDiceSheet(
            model = CurioController.dice,
            onPlay = { pick ->
                val preview = pick.toMetaPreview()
                if (onPlayClick != null) onPlayClick(preview) else onPosterClick?.invoke(preview)
            },
            onOpenDetails = { pick -> onPosterClick?.invoke(pick.toMetaPreview()) },
        )
    }
}

@Composable
private fun CurioHeader(
    levelText: String?,
    levelProgress: Float?,
    building: Boolean,
    onRefresh: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenDice: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Image(
            painter = painterResource(Res.drawable.curio_logo),
            contentDescription = stringResource(Res.string.curio_title),
            modifier = Modifier.height(30.dp),
            contentScale = ContentScale.Fit,
        )
        if (building) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = tokens.colors.accent,
            )
        }
        Spacer(Modifier.weight(1f))
        // Watch stats pill
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(tokens.colors.surface.copy(alpha = 0.88f))
                .border(1.dp, tokens.colors.borderDefault, RoundedCornerShape(20.dp))
                .clickable(onClick = onOpenStats)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Filled.BarChart, null, tint = tokens.colors.accent, modifier = Modifier.size(16.dp))
            Text(
                text = levelText ?: stringResource(Res.string.curio_stats_button),
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        // Roll the dice pill
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(tokens.colors.accent)
                .clickable(onClick = onOpenDice)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Filled.Casino, null, tint = Color.White, modifier = Modifier.size(16.dp))
            Text(
                text = stringResource(Res.string.curio_dice_button),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
        }
        IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Filled.Refresh, contentDescription = null, tint = tokens.colors.textSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun CurioHeroCard(
    pick: CurioPick,
    logoUrl: String?,
    inLibrary: Boolean,
    watched: Boolean,
    rating: CurioRating?,
    coldStartSubtitle: String?,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
    onRate: () -> Unit,
    onNotForMe: () -> Unit,
    onWhy: () -> Unit,
    onToggleLibrary: () -> Unit,
    onToggleWatched: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!coldStartSubtitle.isNullOrBlank()) {
            Text(
                text = coldStartSubtitle,
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.accent,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (!logoUrl.isNullOrBlank()) {
            NuvioAsyncImage(
                imageUrl = logoUrl,
                contentDescription = pick.title,
                modifier = Modifier.height(54.dp).widthIn(max = 260.dp),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(
                text = pick.title,
                style = MaterialTheme.typography.headlineMedium,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Metadata line
        val meta = buildList {
            add(stringResource(if (pick.kind == com.nuvio.app.features.curio.contract.CurioTitleKind.Series) Res.string.curio_card_series else Res.string.curio_card_film))
            pick.year?.let { add(it.toString()) }
            pick.runtimeMinutes?.let { add("${it / 60}h ${it % 60}m") }
            pick.certification?.takeIf { it.isNotBlank() }?.let { add(it) }
            pick.rating?.let { r ->
                val tenths = (r * 10f).toInt()
                add("★ ${tenths / 10}.${tenths % 10}")
            }
        }.joinToString(" · ")
        Text(
            text = meta,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textMuted,
        )

        // Reason chip with optional source poster
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(tokens.colors.accent.copy(alpha = 0.16f))
                .clickable(onClick = onWhy)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!pick.reasonPoster.isNullOrBlank()) {
                NuvioAsyncImage(
                    imageUrl = pick.reasonPoster,
                    contentDescription = "",
                    modifier = Modifier.size(width = 18.dp, height = 27.dp).clip(RoundedCornerShape(3.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
            Text(
                text = pick.reason,
                style = MaterialTheme.typography.labelLarge,
                color = tokens.colors.accent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Filled.HelpOutline, null, tint = tokens.colors.accent, modifier = Modifier.size(14.dp))
        }

        if (!pick.overview.isNullOrBlank()) {
            Text(
                text = pick.overview,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Primary actions row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onPlay,
                colors = ButtonDefaults.buttonColors(containerColor = tokens.colors.accent),
                modifier = Modifier.height(44.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.curio_action_play), fontWeight = FontWeight.Bold)
            }
            OutlinedButton(onClick = onDetails, modifier = Modifier.height(44.dp)) {
                Icon(Icons.Filled.Info, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.curio_menu_details))
            }
            OutlinedButton(onClick = onRate, modifier = Modifier.height(44.dp)) {
                when (rating) {
                    CurioRating.Loved -> DoubleThumbUpIcon(tint = tokens.colors.accent, size = 14.dp)
                    CurioRating.Liked -> Icon(Icons.Filled.ThumbUp, null, tint = tokens.colors.accent, modifier = Modifier.size(15.dp))
                    CurioRating.NotForMe -> Icon(Icons.Filled.ThumbDown, null, tint = tokens.colors.textMuted, modifier = Modifier.size(15.dp))
                    else -> Icon(Icons.Filled.ThumbUp, null, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(
                        when (rating) {
                            CurioRating.Loved -> Res.string.curio_rate_love
                            CurioRating.Liked -> Res.string.curio_rate_like
                            CurioRating.NotForMe -> Res.string.curio_rate_not_for_me
                            else -> Res.string.curio_action_rate
                        },
                    ),
                    maxLines = 1,
                )
            }
        }

        // Secondary icon actions row
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallCurioAction(
                icon = if (inLibrary) Icons.Filled.Check else Icons.Filled.Add,
                label = if (inLibrary) "Saved" else "Save",
                onClick = onToggleLibrary,
            )
            SmallCurioAction(
                icon = if (watched) Icons.Filled.CheckCircle else Icons.Filled.CheckCircleOutline,
                label = if (watched) "Watched" else "Mark watched",
                onClick = onToggleWatched,
            )
            SmallCurioAction(
                icon = Icons.Filled.ThumbDown,
                label = stringResource(Res.string.curio_rate_not_for_me),
                onClick = onNotForMe,
            )
        }
    }
}

@Composable
private fun SmallCurioAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(tokens.colors.overlaySelected.copy(alpha = 0.5f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, null, tint = tokens.colors.textPrimary, modifier = Modifier.size(15.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textPrimary, maxLines = 1)
    }
}

@Composable
private fun CurioPosterCard(
    pick: CurioPick,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.width(124.dp).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 124.dp, height = 186.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(
                    width = if (selected) 2.dp else 0.dp,
                    color = if (selected) tokens.colors.accent else Color.Transparent,
                    shape = RoundedCornerShape(12.dp),
                )
                .background(tokens.colors.surface),
        ) {
            if (!pick.poster.isNullOrBlank()) {
                NuvioAsyncImage(
                    imageUrl = pick.poster,
                    contentDescription = pick.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            if (pick.isDiscovery) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.curio_something_different),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.colors.accent,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Text(
            text = pick.title,
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
        Text(
            text = pick.reason,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CurioWhyDialog(pick: CurioPick, onDismiss: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = tokens.colors.surface,
            tonalElevation = 8.dp,
            modifier = Modifier.fillMaxWidth().widthIn(max = 380.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(Res.string.curio_menu_why),
                        style = MaterialTheme.typography.titleLarge,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, null, tint = tokens.colors.textMuted)
                    }
                }
                Text(
                    text = pick.reason,
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.colors.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                if (pick.scoreParts.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.curio_why_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textMuted,
                    )
                } else {
                    pick.scoreParts.forEach { part ->
                        val negative = part.value < 0f
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = part.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (negative) tokens.colors.textMuted else tokens.colors.textPrimary,
                                )
                                if (negative) {
                                    Text(
                                        text = stringResource(Res.string.curio_why_holds_back),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFFF6B6B),
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = { abs(part.value).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                color = if (negative) Color(0xFFFF6B6B) else tokens.colors.accent,
                                trackColor = tokens.colors.overlaySelected,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun moodDescription(mood: CurioMoodId): String = stringResource(
    when (mood) {
        CurioMoodId.ForYou -> Res.string.curio_mood_desc_for_you
        CurioMoodId.FeelGood -> Res.string.curio_mood_desc_feel_good
        CurioMoodId.Cozy -> Res.string.curio_mood_desc_cozy
        CurioMoodId.Funny -> Res.string.curio_mood_desc_funny
        CurioMoodId.Romantic -> Res.string.curio_mood_desc_romantic
        CurioMoodId.Moving -> Res.string.curio_mood_desc_moving
        CurioMoodId.Scary -> Res.string.curio_mood_desc_scary
        CurioMoodId.Thriller -> Res.string.curio_mood_desc_thriller
        CurioMoodId.Gritty -> Res.string.curio_mood_desc_gritty
        CurioMoodId.MindBending -> Res.string.curio_mood_desc_mind_bending
        CurioMoodId.Strange -> Res.string.curio_mood_desc_strange
        CurioMoodId.HiddenGems -> Res.string.curio_mood_desc_hidden_gems
        CurioMoodId.Family -> Res.string.curio_mood_desc_family
        CurioMoodId.International -> Res.string.curio_mood_desc_international
        CurioMoodId.Quick -> Res.string.curio_mood_desc_quick
    },
)
