package com.nuvio.app.features.curio.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.curio.CurioReaction
import com.nuvio.app.features.curio.CurioStore
import com.nuvio.app.features.curio.contract.CurioRating
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.curio_action_rate
import nuvio.composeapp.generated.resources.curio_rate_clear
import nuvio.composeapp.generated.resources.curio_rate_like
import nuvio.composeapp.generated.resources.curio_rate_love
import nuvio.composeapp.generated.resources.curio_rate_not_for_me
import nuvio.composeapp.generated.resources.curio_rate_question
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Clock

@Composable
fun DoubleThumbUpIcon(
    tint: Color = Color.White,
    size: Dp = 18.dp,
) {
    Box(Modifier.size(width = size + maxOf(6.dp, size * 0.375f), height = size + 2.dp)) {
        Icon(
            imageVector = Icons.Filled.ThumbUp,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size).align(Alignment.CenterStart),
        )
        Icon(
            imageVector = Icons.Filled.ThumbUp,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size).align(Alignment.CenterEnd),
        )
    }
}

fun CurioRating.toReaction(): CurioReaction = when (this) {
    CurioRating.NotForMe -> CurioReaction.Hidden
    CurioRating.Liked -> CurioReaction.Liked
    CurioRating.Loved -> CurioReaction.Loved
    CurioRating.Cleared -> CurioReaction.Cleared
}

@Stable
class RateCelebration {
    data class Run(val number: Int, val reaction: CurioReaction)

    var run by mutableStateOf<Run?>(null)
        private set
    private var count = 0

    fun play(reaction: CurioReaction) {
        run = if (reaction == CurioReaction.Cleared) null else Run(++count, reaction)
    }

    fun finished(done: Run) {
        if (run == done) run = null
    }
}

@Composable
fun RateCelebrationOverlay(
    celebration: RateCelebration,
    modifier: Modifier = Modifier,
) {
    val run = celebration.run ?: return
    val accent = MaterialTheme.nuvio.colors.accent
    Box(modifier.fillMaxSize().zIndex(50f), contentAlignment = Alignment.Center) {
        key(run.number) {
            RatedBurstIcon(
                reaction = run.reaction,
                accent = accent,
                onDone = { celebration.finished(run) },
            )
        }
    }
}

@Composable
private fun RatedBurstIcon(
    reaction: CurioReaction,
    accent: Color,
    onDone: () -> Unit,
) {
    val grow = remember { Animatable(0.3f) }
    val burst = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    val good = reaction != CurioReaction.Hidden

    LaunchedEffect(Unit) {
        coroutineScope {
            launch { grow.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow)) }
            if (good) launch {
                delay(180)
                burst.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
            }
        }
        delay(160)
        fade.animateTo(1f, tween(220))
        onDone()
    }

    Box(
        modifier = Modifier
            .size(180.dp)
            .drawBehind {
                val t = burst.value
                if (t in 0.01f..0.99f) {
                    val reach = 52.dp.toPx() * (0.6f + 0.9f * t)
                    val alpha = 1f - t
                    drawCircle(accent.copy(alpha = 0.7f * alpha), radius = reach * 0.8f, style = Stroke(4.dp.toPx() * alpha))
                    for (i in 0 until 10) {
                        val angle = 2 * PI * i / 10
                        drawCircle(
                            color = if (i % 2 == 0) accent.copy(alpha = alpha) else Color.White.copy(alpha = alpha * 0.7f),
                            radius = (if (i % 2 == 0) 5.dp else 3.5.dp).toPx(),
                            center = center + androidx.compose.ui.geometry.Offset(
                                cos(angle).toFloat() * reach,
                                sin(angle).toFloat() * reach,
                            ),
                        )
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .graphicsLayer {
                    scaleX = grow.value
                    scaleY = grow.value
                    alpha = 1f - fade.value
                }
                .clip(RoundedCornerShape(44.dp))
                .background(if (good) accent.copy(alpha = 0.92f) else Color(0xFF3A3A3C).copy(alpha = 0.94f)),
            contentAlignment = Alignment.Center,
        ) {
            when (reaction) {
                CurioReaction.Loved -> DoubleThumbUpIcon(tint = Color.White, size = 34.dp)
                CurioReaction.Liked -> Icon(Icons.Filled.ThumbUp, null, tint = Color.White, modifier = Modifier.size(34.dp))
                CurioReaction.Hidden -> Icon(Icons.Filled.ThumbDown, null, tint = Color.White, modifier = Modifier.size(34.dp))
                CurioReaction.Cleared -> Unit
            }
        }
    }
}

/** Dialog shown from poster long-press menus or Curio page to rate a title. */
@Composable
fun CurioRatingDialog(
    title: String,
    posterUrl: String?,
    currentReaction: CurioReaction?,
    onSelect: (CurioReaction) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = tokens.colors.surface,
            tonalElevation = 8.dp,
            modifier = Modifier.fillMaxWidth().widthIn(max = 360.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!posterUrl.isNullOrBlank()) {
                        NuvioAsyncImage(
                            imageUrl = posterUrl,
                            contentDescription = title,
                            modifier = Modifier.size(width = 48.dp, height = 72.dp).clip(RoundedCornerShape(8.dp)),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.curio_action_rate),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.colors.accent,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = tokens.colors.textMuted)
                    }
                }

                RatingOptionRow(
                    label = stringResource(Res.string.curio_rate_love),
                    selected = currentReaction == CurioReaction.Loved,
                    icon = { tint -> DoubleThumbUpIcon(tint = tint, size = 18.dp) },
                    onClick = {
                        onSelect(if (currentReaction == CurioReaction.Loved) CurioReaction.Cleared else CurioReaction.Loved)
                        onDismiss()
                    },
                )
                RatingOptionRow(
                    label = stringResource(Res.string.curio_rate_like),
                    selected = currentReaction == CurioReaction.Liked,
                    icon = { tint -> Icon(Icons.Filled.ThumbUp, null, tint = tint, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        onSelect(if (currentReaction == CurioReaction.Liked) CurioReaction.Cleared else CurioReaction.Liked)
                        onDismiss()
                    },
                )
                RatingOptionRow(
                    label = stringResource(Res.string.curio_rate_not_for_me),
                    selected = currentReaction == CurioReaction.Hidden,
                    icon = { tint -> Icon(Icons.Filled.ThumbDown, null, tint = tint, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        onSelect(if (currentReaction == CurioReaction.Hidden) CurioReaction.Cleared else CurioReaction.Hidden)
                        onDismiss()
                    },
                )
                if (currentReaction != null) {
                    Text(
                        text = stringResource(Res.string.curio_rate_clear),
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.colors.textMuted,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                onSelect(CurioReaction.Cleared)
                                onDismiss()
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RatingOptionRow(
    label: String,
    selected: Boolean,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val bg = if (selected) tokens.colors.accent.copy(alpha = 0.18f) else tokens.colors.overlaySelected.copy(alpha = 0.5f)
    val border = if (selected) tokens.colors.accent else Color.Transparent
    val tint = if (selected) tokens.colors.accent else tokens.colors.textPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon(tint)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = tint,
        )
    }
}

/** Bus for triggering "How was it?" post-playback rating card from the player. */
object CurioRatingPromptBus {
    data class Request(
        val title: String,
        val reactionKey: String,
        val promptKey: String,
        val logo: String? = null,
        val atMs: Long = Clock.System.now().toEpochMilliseconds(),
    )

    private val _request = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = _request.asStateFlow()

    fun request(request: Request) { _request.value = request }
    fun consume() { _request.value = null }

    const val REQUEST_LIFETIME_MS = 15_000L
}

private val promptScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private const val CARD_SECONDS = 20

@Composable
fun CurioRatingPromptHost() {
    val request by CurioRatingPromptBus.request.collectAsStateWithLifecycle()
    val current = request ?: return
    val tooOld = remember(current) {
        Clock.System.now().toEpochMilliseconds() - current.atMs > CurioRatingPromptBus.REQUEST_LIFETIME_MS
    }
    if (tooOld) {
        LaunchedEffect(current) { CurioRatingPromptBus.consume() }
        return
    }
    var rated by remember(current) { mutableStateOf<CurioReaction?>(null) }
    val celebration = remember { RateCelebration() }

    LaunchedEffect(current, rated) {
        if (rated != null) {
            delay(1_100L)
            CurioRatingPromptBus.consume()
            return@LaunchedEffect
        }
        delay(CARD_SECONDS * 1_000L)
        CurioStore.markPrompted(current.promptKey)
        CurioRatingPromptBus.consume()
    }

    Box(Modifier.fillMaxSize().zIndex(40f)) {
        if (rated == null) {
            CurioRatingCard(
                title = current.title,
                logo = current.logo,
                seconds = CARD_SECONDS,
                onReaction = { reaction ->
                    rated = reaction
                    celebration.play(reaction)
                    promptScope.launch {
                        CurioStore.react(current.reactionKey, reaction, promptKey = current.promptKey)
                    }
                },
                onDismiss = {
                    promptScope.launch { CurioStore.markPrompted(current.promptKey) }
                    CurioRatingPromptBus.consume()
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        RateCelebrationOverlay(celebration)
    }
}

@Composable
fun CurioRatingCard(
    title: String,
    logo: String?,
    seconds: Int,
    onReaction: (CurioReaction) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val timeLeft = remember { Animatable(1f) }
    LaunchedEffect(title) {
        timeLeft.snapTo(1f)
        timeLeft.animateTo(0f, tween(seconds * 1_000, easing = LinearEasing))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.verticalGradient(
                    listOf(tokens.colors.surface.copy(alpha = 0.96f), Color.Black.copy(alpha = 0.94f)),
                ),
            )
            .border(1.dp, tokens.colors.borderDefault, RoundedCornerShape(20.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(Res.string.curio_rate_question),
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, null, tint = tokens.colors.textMuted)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickCardButton(
                label = stringResource(Res.string.curio_rate_love),
                icon = { DoubleThumbUpIcon(tint = Color.White, size = 16.dp) },
                onClick = { onReaction(CurioReaction.Loved) },
                modifier = Modifier.weight(1f),
                highlight = true,
            )
            QuickCardButton(
                label = stringResource(Res.string.curio_rate_like),
                icon = { Icon(Icons.Filled.ThumbUp, null, tint = tokens.colors.textPrimary, modifier = Modifier.size(16.dp)) },
                onClick = { onReaction(CurioReaction.Liked) },
                modifier = Modifier.weight(1f),
            )
            QuickCardButton(
                label = stringResource(Res.string.curio_rate_not_for_me),
                icon = { Icon(Icons.Filled.ThumbDown, null, tint = tokens.colors.textPrimary, modifier = Modifier.size(16.dp)) },
                onClick = { onReaction(CurioReaction.Hidden) },
                modifier = Modifier.weight(1f),
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .drawBehind {
                    drawRect(Color.White.copy(alpha = 0.16f))
                    drawRect(tokens.colors.accent, size = size.copy(width = size.width * timeLeft.value))
                },
        )
    }
}

@Composable
private fun QuickCardButton(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (highlight) tokens.colors.accent else tokens.colors.overlaySelected)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (highlight) Color.White else tokens.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
