package com.nuvio.app.features.curio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.curio.contract.CurioDiceEra
import com.nuvio.app.features.curio.contract.CurioDiceFilter
import com.nuvio.app.features.curio.contract.CurioDiceLength
import com.nuvio.app.features.curio.contract.CurioMoodId
import com.nuvio.app.features.curio.contract.CurioPick
import com.nuvio.app.features.curio.contract.CurioTitleKind
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CurioDiceSheet(
    model: CurioDiceModel,
    onPlay: (CurioPick) -> Unit,
    onOpenDetails: (CurioPick) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    if (!state.open) return
    val tokens = MaterialTheme.nuvio

    Dialog(
        onDismissRequest = { model.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = tokens.colors.surface,
            tonalElevation = 10.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 540.dp)
                .heightIn(max = 680.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Casino,
                        contentDescription = null,
                        tint = tokens.colors.accent,
                        modifier = Modifier.size(26.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.curio_dice_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = tokens.colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(Res.string.curio_dice_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textMuted,
                        )
                    }
                    IconButton(onClick = { model.close() }) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = tokens.colors.textMuted)
                    }
                }

                AnimatedContent(
                    targetState = state.phase to state.step,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "dice_phase",
                ) { (phase, step) ->
                    when (phase) {
                        DicePhase.Filters -> DiceFiltersView(state, step, model)
                        DicePhase.Spinning -> DiceSpinningView(state)
                        DicePhase.Reveal -> DiceRevealView(state, model, onPlay, onOpenDetails)
                        DicePhase.NoMatch -> DiceNoMatchView(state, model)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiceFiltersView(
    state: DiceState,
    step: DiceStep,
    model: CurioDiceModel,
) {
    val tokens = MaterialTheme.nuvio
    val filter = state.filter

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (step != DiceStep.Ready) {
            val idx = state.questions.indexOf(step).coerceAtLeast(0)
            Text(
                text = stringResource(Res.string.curio_dice_step_of, idx + 1, state.questions.size),
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.accent,
                fontWeight = FontWeight.SemiBold,
            )
        }

        when (step) {
            DiceStep.Type -> {
                Text(
                    text = stringResource(Res.string.curio_dice_q_type),
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                DiceOptionCard(
                    title = stringResource(Res.string.curio_dice_films),
                    subtitle = stringResource(Res.string.curio_dice_type_sub_films),
                    selected = !filter.anime && filter.kind == CurioTitleKind.Movie,
                    onClick = { model.answer(filter.copy(kind = CurioTitleKind.Movie, anime = false)) },
                )
                DiceOptionCard(
                    title = stringResource(Res.string.curio_dice_series),
                    subtitle = stringResource(Res.string.curio_dice_type_sub_series),
                    selected = !filter.anime && filter.kind == CurioTitleKind.Series,
                    onClick = { model.answer(filter.copy(kind = CurioTitleKind.Series, anime = false)) },
                )
                DiceOptionCard(
                    title = stringResource(Res.string.curio_dice_both),
                    subtitle = stringResource(Res.string.curio_dice_type_sub_both),
                    selected = !filter.anime && filter.kind == null,
                    onClick = { model.answer(filter.copy(kind = null, anime = false)) },
                )
                DiceOptionCard(
                    title = stringResource(Res.string.curio_dice_anime),
                    subtitle = stringResource(Res.string.curio_dice_type_sub_anime),
                    selected = filter.anime,
                    onClick = { model.answer(filter.copy(kind = null, anime = true)) },
                )
            }

            DiceStep.Mood -> {
                Text(
                    text = stringResource(Res.string.curio_dice_q_mood),
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DiceFilterChip(
                        label = stringResource(Res.string.curio_dice_any_mood),
                        selected = filter.mood == null || filter.mood == CurioMoodId.ForYou,
                        onClick = { model.answer(filter.copy(mood = null)) },
                    )
                    CurioMoodId.entries.filter { it != CurioMoodId.ForYou }.forEach { mood ->
                        DiceFilterChip(
                            label = moodLabel(mood),
                            selected = filter.mood == mood,
                            onClick = { model.answer(filter.copy(mood = mood)) },
                        )
                    }
                }
            }

            DiceStep.Length -> {
                Text(
                    text = stringResource(Res.string.curio_dice_q_length),
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                DiceOptionCard(
                    title = stringResource(Res.string.curio_dice_len_short),
                    subtitle = stringResource(Res.string.curio_dice_len_sub_short),
                    selected = filter.length == CurioDiceLength.Under90,
                    onClick = { model.answer(filter.copy(length = CurioDiceLength.Under90)) },
                )
                DiceOptionCard(
                    title = stringResource(Res.string.curio_dice_len_mid),
                    subtitle = stringResource(Res.string.curio_dice_len_sub_mid),
                    selected = filter.length == CurioDiceLength.From90To120,
                    onClick = { model.answer(filter.copy(length = CurioDiceLength.From90To120)) },
                )
                DiceOptionCard(
                    title = stringResource(Res.string.curio_dice_len_long),
                    subtitle = stringResource(Res.string.curio_dice_len_sub_long),
                    selected = filter.length == CurioDiceLength.Over120,
                    onClick = { model.answer(filter.copy(length = CurioDiceLength.Over120)) },
                )
                DiceOptionCard(
                    title = stringResource(Res.string.curio_dice_any_length),
                    subtitle = stringResource(Res.string.curio_dice_len_sub_any),
                    selected = filter.length == null,
                    onClick = { model.answer(filter.copy(length = null)) },
                )
            }

            DiceStep.Genre -> {
                Text(
                    text = stringResource(Res.string.curio_dice_q_genre),
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DiceFilterChip(
                        label = stringResource(Res.string.curio_dice_any_genre),
                        selected = filter.genre == null,
                        onClick = { model.answer(filter.copy(genre = null)) },
                    )
                    state.genres.forEach { genre ->
                        DiceFilterChip(
                            label = genre,
                            selected = filter.genre.equals(genre, ignoreCase = true),
                            onClick = { model.answer(filter.copy(genre = genre)) },
                        )
                    }
                }
            }

            DiceStep.Era -> {
                Text(
                    text = stringResource(Res.string.curio_dice_q_era),
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DiceFilterChip(
                        label = stringResource(Res.string.curio_dice_any_era),
                        selected = filter.era == null,
                        onClick = { model.answer(filter.copy(era = null)) },
                    )
                    CurioDiceEra.entries.forEach { era ->
                        DiceFilterChip(
                            label = eraLabel(era),
                            selected = filter.era == era,
                            onClick = { model.answer(filter.copy(era = era)) },
                        )
                    }
                }
            }

            DiceStep.Ready -> {
                Text(
                    text = stringResource(Res.string.curio_dice_ready_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = when {
                        state.matches == 0 -> stringResource(Res.string.curio_dice_no_matches)
                        state.fewMatches -> pluralStringResource(Res.plurals.curio_dice_only_matches, state.matches, state.matches)
                        else -> pluralStringResource(Res.plurals.curio_dice_matches, state.matches, state.matches)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.matches == 0) tokens.colors.textMuted else tokens.colors.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DiceFilterChip(
                        label = when {
                            filter.anime -> stringResource(Res.string.curio_dice_anime)
                            filter.kind == CurioTitleKind.Movie -> stringResource(Res.string.curio_dice_films)
                            filter.kind == CurioTitleKind.Series -> stringResource(Res.string.curio_dice_series)
                            else -> stringResource(Res.string.curio_dice_any_type)
                        },
                        selected = true,
                        onClick = { model.goToStep(DiceStep.Type) },
                    )
                    DiceFilterChip(
                        label = filter.mood?.let { moodLabel(it) } ?: stringResource(Res.string.curio_dice_any_mood),
                        selected = filter.mood != null,
                        onClick = { model.goToStep(DiceStep.Mood) },
                    )
                    DiceFilterChip(
                        label = filter.length?.let { lengthLabel(it) } ?: stringResource(Res.string.curio_dice_any_length),
                        selected = filter.length != null,
                        onClick = { model.goToStep(DiceStep.Length) },
                    )
                    if (state.more || filter.genre != null) {
                        DiceFilterChip(
                            label = filter.genre ?: stringResource(Res.string.curio_dice_any_genre),
                            selected = filter.genre != null,
                            onClick = { model.goToStep(DiceStep.Genre) },
                        )
                    }
                    if (state.more || filter.era != null) {
                        DiceFilterChip(
                            label = filter.era?.let { eraLabel(it) } ?: stringResource(Res.string.curio_dice_any_era),
                            selected = filter.era != null,
                            onClick = { model.goToStep(DiceStep.Era) },
                        )
                    }
                    if (!state.more) {
                        DiceFilterChip(
                            label = "+ ${stringResource(Res.string.curio_dice_more)}",
                            selected = false,
                            onClick = { model.moreFilters() },
                        )
                    }
                }
                if (state.preview.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.preview.forEach { p ->
                            if (!p.poster.isNullOrBlank()) {
                                NuvioAsyncImage(
                                    imageUrl = p.poster,
                                    contentDescription = p.title,
                                    modifier = Modifier.size(width = 64.dp, height = 96.dp).clip(RoundedCornerShape(8.dp)),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                    }
                }
                state.loosen?.let { loosen ->
                    OutlinedButton(onClick = { model.loosen() }) {
                        Text(stringResource(Res.string.curio_dice_try_without, fieldLabel(loosen.field)))
                    }
                }
                Button(
                    onClick = { model.roll() },
                    enabled = state.canRoll,
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.colors.accent),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) {
                    Icon(Icons.Filled.Casino, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.curio_dice_roll_the_dice), fontWeight = FontWeight.Bold)
                }
            }
        }

        if (step != DiceStep.Ready) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pluralStringResource(Res.plurals.curio_dice_matches, state.matches, state.matches),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
                if (step != DiceStep.Type) {
                    OutlinedButton(onClick = { model.back() }) {
                        Text(stringResource(Res.string.curio_menu_back))
                    }
                }
            }
        }
    }
}

@Composable
private fun DiceSpinningView(state: DiceState) {
    val tokens = MaterialTheme.nuvio
    val reel = remember(state.rollId) {
        (state.reel + listOfNotNull(state.landing)).filter { !it.poster.isNullOrBlank() }
    }
    val progress = remember(state.rollId) { Animatable(0f) }
    LaunchedEffect(state.rollId) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = CurioDiceModel.REEL_MS.toInt(),
                easing = CubicBezierEasing(0.18f, 0.85f, 0.25f, 1f),
            ),
        )
    }

    val shownIndex = if (reel.isEmpty()) 0 else {
        (progress.value * (reel.size - 1)).toInt().coerceIn(0, reel.lastIndex)
    }
    val shown = reel.getOrNull(shownIndex) ?: state.landing

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 160.dp, height = 240.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(2.dp, tokens.colors.accent, RoundedCornerShape(16.dp))
                .background(tokens.colors.overlaySelected),
            contentAlignment = Alignment.Center,
        ) {
            shown?.poster?.let { url ->
                NuvioAsyncImage(
                    imageUrl = url,
                    contentDescription = shown.title,
                    modifier = Modifier.matchParentSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Text(
            text = stringResource(Res.string.curio_dice_rolling),
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.accent,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun DiceRevealView(
    state: DiceState,
    model: CurioDiceModel,
    onPlay: (CurioPick) -> Unit,
    onOpenDetails: (CurioPick) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val pick = state.current ?: return

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!pick.poster.isNullOrBlank()) {
                NuvioAsyncImage(
                    imageUrl = pick.poster,
                    contentDescription = pick.title,
                    modifier = Modifier
                        .size(width = 110.dp, height = 165.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = pick.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = buildList {
                    pick.year?.let { add(it.toString()) }
                    pick.runtimeMinutes?.let { add("${it / 60}h ${it % 60}m") }
                    pick.rating?.let { r ->
                        val tenths = (r * 10f).toInt()
                        add("★ ${tenths / 10}.${tenths % 10}")
                    }
                }.joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
                }
                Text(
                    text = pick.reason,
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.colors.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!pick.overview.isNullOrBlank()) {
                    Text(
                        text = pick.overview,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textSecondary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    model.reportOpened(pick)
                    model.close()
                    onPlay(pick)
                },
                colors = ButtonDefaults.buttonColors(containerColor = tokens.colors.accent),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.curio_dice_play), fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = {
                    model.reportOpened(pick)
                    model.close()
                    onOpenDetails(pick)
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.Info, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.curio_dice_details))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { model.roll() }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.curio_dice_roll_again))
            }
            OutlinedButton(onClick = { model.notForMe() }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.ThumbDown, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.curio_dice_not_for_me), maxLines = 1)
            }
        }

        if (state.showHistory) {
            Text(
                text = stringResource(Res.string.curio_dice_rolled_before),
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.textMuted,
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                items(state.history.reversed(), key = { it.key }) { old ->
                    if (!old.poster.isNullOrBlank()) {
                        NuvioAsyncImage(
                            imageUrl = old.poster,
                            contentDescription = old.title,
                            modifier = Modifier
                                .size(width = 56.dp, height = 84.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { model.goTo(old) },
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        }

        Text(
            text = stringResource(Res.string.curio_dice_change_answers),
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.accent,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(8.dp))
                .clickable { model.back() }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun DiceNoMatchView(state: DiceState, model: CurioDiceModel) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(Res.string.curio_dice_nomatch_title),
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.textPrimary,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(Res.string.curio_dice_nomatch_body),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textMuted,
        )
        state.loosen?.let { loosen ->
            Button(
                onClick = { model.loosen() },
                colors = ButtonDefaults.buttonColors(containerColor = tokens.colors.accent),
            ) {
                Text(stringResource(Res.string.curio_dice_try_without, fieldLabel(loosen.field)))
            }
        }
        OutlinedButton(onClick = { model.back() }) {
            Text(stringResource(Res.string.curio_dice_change_answers))
        }
    }
}

@Composable
private fun DiceOptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val bg = if (selected) tokens.colors.accent.copy(alpha = 0.18f) else tokens.colors.overlaySelected.copy(alpha = 0.45f)
    val border = if (selected) tokens.colors.accent else Color.Transparent
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
    }
}

@Composable
private fun DiceFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) tokens.colors.accent else tokens.colors.overlaySelected.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) Color.White else tokens.colors.textPrimary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
internal fun moodLabel(mood: CurioMoodId): String = stringResource(
    when (mood) {
        CurioMoodId.ForYou -> Res.string.curio_mood_for_you
        CurioMoodId.FeelGood -> Res.string.curio_mood_feel_good
        CurioMoodId.Cozy -> Res.string.curio_mood_cozy
        CurioMoodId.Funny -> Res.string.curio_mood_funny
        CurioMoodId.Romantic -> Res.string.curio_mood_romantic
        CurioMoodId.Moving -> Res.string.curio_mood_moving
        CurioMoodId.Scary -> Res.string.curio_mood_scary
        CurioMoodId.Thriller -> Res.string.curio_mood_thriller
        CurioMoodId.Gritty -> Res.string.curio_mood_gritty
        CurioMoodId.MindBending -> Res.string.curio_mood_mind_bending
        CurioMoodId.Strange -> Res.string.curio_mood_strange
        CurioMoodId.HiddenGems -> Res.string.curio_mood_hidden_gems
        CurioMoodId.Family -> Res.string.curio_mood_family
        CurioMoodId.International -> Res.string.curio_mood_international
        CurioMoodId.Quick -> Res.string.curio_mood_quick
    },
)

@Composable
private fun eraLabel(era: CurioDiceEra): String = stringResource(
    when (era) {
        CurioDiceEra.Seventies -> Res.string.curio_dice_era_70s
        CurioDiceEra.Eighties -> Res.string.curio_dice_era_80s
        CurioDiceEra.Nineties -> Res.string.curio_dice_era_90s
        CurioDiceEra.TwoThousands -> Res.string.curio_dice_era_2000s
        CurioDiceEra.TwentyTens -> Res.string.curio_dice_era_2010s
        CurioDiceEra.Recent -> Res.string.curio_dice_era_recent
    },
)

@Composable
private fun lengthLabel(length: CurioDiceLength): String = stringResource(
    when (length) {
        CurioDiceLength.Under90 -> Res.string.curio_dice_len_short
        CurioDiceLength.From90To120 -> Res.string.curio_dice_len_mid
        CurioDiceLength.Over120 -> Res.string.curio_dice_len_long
    },
)

@Composable
private fun fieldLabel(field: String): String = stringResource(
    when (field) {
        "genre" -> Res.string.curio_dice_field_genre
        "era" -> Res.string.curio_dice_field_era
        "length" -> Res.string.curio_dice_field_length
        "mood" -> Res.string.curio_dice_field_mood
        else -> Res.string.curio_dice_field_type
    },
)
