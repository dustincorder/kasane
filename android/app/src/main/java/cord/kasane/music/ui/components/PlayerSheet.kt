package cord.kasane.music.ui.components

import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.rememberScrollState

import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.components.StudioText

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.lerp as lerpOffset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.Track
import cord.kasane.music.playback.PlaybackUiState
import cord.kasane.music.profile.MoodVector
import cord.kasane.music.profile.SessionMood
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.components.SessionMoodChip
import cord.kasane.ui.components.TrackMoodTag
import cord.kasane.ui.theme.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Expansion of the player: 0 = mini-player docked above the navigation bar, 1 = full screen.
 * It is one continuous value driven by dragging, tapping or Back, so the transition is always interruptible
 * and the cover is a single element that grows from the mini-player thumbnail to the large artwork.
 */
@Stable
class PlayerSheetState(private val scope: CoroutineScope) {
    /** Bounded: a spring or a fling can never push the sheet outside 0..1 (overshoot produced negative padding). */
    val progress = Animatable(0f).apply { updateBounds(0f, 1f) }
    val isExpanded: Boolean get() = progress.targetValue >= 0.5f
    val isVisibleExpanded: Boolean get() = progress.value > 0.02f
    private val spec = cord.kasane.ui.theme.KasaneMotion.spatialSlow<Float>()
    fun expand() { scope.launch { progress.animateTo(1f, spec) } }
    fun collapse() { scope.launch { progress.animateTo(0f, spec) } }
    internal suspend fun dragTo(value: Float) { progress.snapTo(value.coerceIn(0f, 1f)) }
    internal suspend fun settle(velocityFraction: Float) {
        val target = when { velocityFraction > 1.2f -> 1f; velocityFraction < -1.2f -> 0f; progress.value >= 0.5f -> 1f; else -> 0f }
        progress.animateTo(target, spec, initialVelocity = velocityFraction)
    }
}

/**
 * All sizes of the player at a given expansion. Every value is clamped, so no progress value (including spring
 * overshoot or a hostile window size such as split screen) can produce a negative padding or size. Compose throws
 * on negative padding, which crashed the whole process when the sheet settled at full screen.
 */
data class PlayerGeometry(
    val progress: Float, val sheetHeight: Dp, val sidePadding: Dp, val bottomPadding: Dp, val corner: Dp,
    val cover: Dp, val coverSize: Dp, val coverX: Dp, val coverY: Dp, val coverTop: Dp,
    /** Spare height in the expanded layout is spread over the gaps instead of left as one hole. */
    val gapTop: Dp, val gap: Dp, val sideBySide: Boolean = false,
) {
    companion object {
        val MiniHeight = 64.dp
        val TopBar = 56.dp
        private val MiniCover = 44.dp

        fun of(rawProgress: Float, width: Dp, height: Dp, statusTop: Dp, navBottom: Dp, dockedBottom: Dp): PlayerGeometry {
            val p = if (rawProgress.isNaN()) 0f else rawProgress.coerceIn(0f, 1f)
            val w = width.coerceAtLeast(0.dp); val h = height.coerceAtLeast(MiniHeight)
            // Fixed chrome below the cover: title 64 + seek 56 + controls 72 + queue 40 + padding 12 + gaps.
            val available = h - statusTop.coerceAtLeast(0.dp) - TopBar - navBottom.coerceAtLeast(0.dp)
            // Width-aware cap: phones keep the big-artwork feel (width-driven), tablets hold a
            // fixed performer-sized cover instead of scaling it with the screen — the freed width
            // is margin, not more artwork (YTM tablet density reference).
            val coverCap = if (w >= 840.dp) 380.dp else if (w >= 600.dp) 340.dp else 480.dp
            val sideBySide = w >= 520.dp && w > h
            val cover = if (sideBySide) {
                minOf(w * 0.4f, available - 16.dp, coverCap).coerceAtLeast(0.dp)
            } else minOf(w - 48.dp, available - 310.dp - 8.dp, coverCap).coerceAtLeast(150.dp)
            val extra = (available - 310.dp - 8.dp - cover).coerceAtLeast(0.dp)
            val gapTop = if (sideBySide) ((available - cover) / 2).coerceAtLeast(0.dp)
                else 8.dp + (extra * 0.3f).coerceAtMost(56.dp)
            val gap = if (sideBySide) 8.dp else 12.dp + (extra * 0.7f / 4f).coerceAtMost(36.dp)
            val coverStart = if (sideBySide) 24.dp else (w - cover) / 2
            val coverTop = statusTop.coerceAtLeast(0.dp) + TopBar + gapTop
            fun mix(a: Dp, b: Dp) = lerp(a.value, b.value, p).dp.coerceAtLeast(0.dp)
            return PlayerGeometry(
                progress = p,
                sheetHeight = mix(MiniHeight, h),
                sidePadding = mix(8.dp, 0.dp),
                bottomPadding = mix(dockedBottom.coerceAtLeast(0.dp) + 6.dp, 0.dp),
                corner = mix(10.dp, 0.dp),
                cover = cover,
                coverSize = mix(MiniCover, cover),
                coverX = lerp(10f, coverStart.value, p).dp,
                coverY = lerp(10f, coverTop.value, p).dp,
                coverTop = coverTop, gapTop = gapTop, gap = gap, sideBySide = sideBySide,
            )
        }
    }
}

@Composable
fun rememberPlayerSheetState(): PlayerSheetState {
    val scope = rememberCoroutineScope()
    return remember { PlayerSheetState(scope) }
}

class PlayerActions(
    val togglePlay: () -> Unit, val next: () -> Unit, val previous: () -> Unit, val seekTo: (Long) -> Unit,
    val shuffle: () -> Unit, val repeat: () -> Unit, val retry: () -> Unit, val dismissError: () -> Unit,
    val toggleFavorite: () -> Unit, val openQueue: () -> Unit,
    val openLyrics: (() -> Unit)? = null,
)

/**
 * Swipe-to-skip: a track changes only when the gesture is confirmed — dragged past the distance
 * threshold, or flung fast enough in the direction already travelled. Anything else springs the
 * content back, so pulling back or a short accidental drag never switches. Evaluated once at
 * release, so a single gesture can switch at most one track.
 */
/**
 * -1 = next (left), +1 = previous (right), 0 = cancelled. Distance past the threshold always
 * confirms; a fast fling confirms only when it agrees with the direction already dragged, so
 * pulling back and releasing never switches tracks.
 */
internal fun swipeSkipDirection(offsetPx: Float, velocityPxPerSec: Float, minDistancePx: Float, flingPxPerSec: Float): Int = when {
    offsetPx <= -minDistancePx -> -1
    offsetPx >= minDistancePx -> 1
    abs(offsetPx) >= minDistancePx * 0.35f && abs(velocityPxPerSec) >= flingPxPerSec &&
        (offsetPx < 0f) == (velocityPxPerSec < 0f) -> if (offsetPx < 0f) -1 else 1
    else -> 0
}

@Composable
private fun Modifier.swipeToSkip(
    enabled: Boolean, canNext: Boolean, canPrev: Boolean,
    offsetX: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, minDistancePx: Float, flingPxPerSec: Float,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback, scope: CoroutineScope,
    onNext: () -> Unit, onPrevious: () -> Unit,
): Modifier {
    val drag = rememberDraggableState { delta ->
        scope.launch { offsetX.snapTo((offsetX.value + delta).coerceIn(-minDistancePx * 2f, minDistancePx * 2f)) }
    }
    return draggable(drag, Orientation.Horizontal, enabled = enabled, onDragStopped = { velocity ->
        when (swipeSkipDirection(offsetX.value, velocity, minDistancePx, flingPxPerSec)) {
            -1 -> if (canNext) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onNext() }
            1 -> if (canPrev) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onPrevious() }
        }
        scope.launch { offsetX.animateTo(0f, cord.kasane.ui.theme.KasaneMotion.spatialSlow()) }
    })
}

/**
 * Mini-player and full-screen Now Playing as one surface. [dockedBottom] is the height of whatever sits below the
 * collapsed player (the navigation bar), which slides away as the sheet opens.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun PlayerSheet(
    state: PlaybackUiState,
    sheet: PlayerSheetState,
    actions: PlayerActions,
    isFavorite: Boolean,
    dockedBottom: Dp,
    remoteName: String? = null,
    onOpenDevices: (() -> Unit)? = null,
    sessionMood: SessionMood? = null,
    onOpenMood: (() -> Unit)? = null,
    onResetMood: (() -> Unit)? = null,
    trackMood: MoodVector? = null,
    modifier: Modifier = Modifier,
    dockedStart: Dp = 0.dp,
) {
    val track = state.currentTrack ?: return
    val colors = Studio.colors
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val g = PlayerGeometry.of(sheet.progress.value, maxWidth, maxHeight, statusTop, navBottom, dockedBottom)
        val p = g.progress
        val miniHeight = PlayerGeometry.MiniHeight
        val height = maxHeight
        val width = maxWidth
        val cover = g.cover
        val travel = with(density) { (height - miniHeight - dockedBottom).toPx() }.coerceAtLeast(1f)
        val scope = rememberCoroutineScope()
        val drag = rememberDraggableState { delta -> scope.launch { sheet.dragTo(sheet.progress.value - delta / travel) } }

        Box(Modifier.align(Alignment.BottomCenter).padding(start = dockedStart * (1f - p))
                .padding(horizontal = g.sidePadding).padding(bottom = g.bottomPadding)
                .fillMaxWidth().height(g.sheetHeight)
                .draggable(drag, Orientation.Vertical, onDragStopped = { velocity -> scope.launch { sheet.settle(-velocity / travel) } }).studioSurface(lerpColor(Color.Transparent, colors.ground, p), RoundedCornerShape(lerp(18f, 0f, p).dp), border = null), propagateMinConstraints = true) {
            Box(Modifier.fillMaxSize()) {
                if (p < 0.6f) {
                    val miniModifier = Modifier.height(miniHeight).graphicsLayer { alpha = (1f - p * 2.2f).coerceIn(0f, 1f) }
                    MiniContentStudio(state, track, actions, remoteName, miniModifier, onOpen = sheet::expand, onOpenDevices = onOpenDevices)
                }
                if (p > 0.02f) FullContent(state, track, actions, isFavorite, remoteName, onOpenDevices, onCollapse = sheet::collapse,
                    topInset = statusTop, bottomInset = navBottom, coverSize = cover, gapTop = g.gapTop, gap = g.gap, sideBySide = g.sideBySide,
                    sessionMood = sessionMood, onOpenMood = onOpenMood, onResetMood = onResetMood, trackMood = trackMood,
                    // Measure the controls at their final size; the animated surface clips the reveal.
                    modifier = Modifier.wrapContentSize(Alignment.TopCenter, unbounded = true)
                        .requiredSize(width, height)
                        .graphicsLayer { alpha = ((sheet.progress.value - 0.35f) / 0.65f).coerceIn(0f, 1f) })

                // One artwork element for both states: it grows and travels, it is never swapped.
                val coverSwipe = remember(track.id) { Animatable(0f) }
                val coverPx = with(density) { cover.roundToPx() }
                CoverArtwork(track, state.liveTransition, state.queueIndex, g.coverSize, state.isPlaying || state.isLoading, p,
                    Modifier.offset(g.coverX, g.coverY).graphicsLayer { translationX = coverSwipe.value }
                        .swipeToSkip(p > 0.5f, state.canSkipNext, state.canSkipPrevious, coverSwipe,
                            minDistancePx = coverPx * 0.3f, flingPxPerSec = with(density) { 400.dp.toPx() },
                            haptics = LocalHapticFeedback.current, scope = scope,
                            onNext = actions.next, onPrevious = actions.previous),
                    pixels = coverPx)
            }
        }
    }
}

@Composable
private fun CoverArtwork(track: Track, transition: cord.kasane.music.automix.LiveTransition?, queueIndex: Int, size: Dp, playing: Boolean, progress: Float, modifier: Modifier, pixels: Int) {
    // Changing track slides the cover in the direction of travel; the scale only breathes when the sheet is open.
    val breathe by androidx.compose.animation.core.animateFloatAsState(if (playing || progress < 0.5f) 1f else 0.94f,
        cord.kasane.ui.theme.KasaneMotion.spatialDefault(), label = "cover")
    AnimatedContent(
        targetState = track.id to queueIndex, modifier = modifier.size(size).graphicsLayer { scaleX = breathe; scaleY = breathe },
        transitionSpec = {
            val forward = targetState.second >= initialState.second
            (slideInHorizontally(cord.kasane.ui.theme.KasaneMotion.spatialDefault()) { if (forward) it / 3 else -it / 3 } + fadeIn()) togetherWith
                (slideOutHorizontally(cord.kasane.ui.theme.KasaneMotion.spatialDefault()) { if (forward) -it / 3 else it / 3 } + fadeOut())
        }, label = "coverSwap"
    ) { _ ->
        cord.kasane.ui.components.MixingArtwork(track.thumbnailUri, transition, Modifier.fillMaxSize(), shape = RoundedCornerShape(lerp(6f, 12f, progress).dp), minPixels = pixels)
    }
}

/** The Studio 2.0 floating mini-player. The artwork element of the sheet floats over its cover slot. */
@Composable
private fun MiniContentStudio(state: PlaybackUiState, track: Track, actions: PlayerActions, remoteName: String?, modifier: Modifier, onOpen: () -> Unit,
    onOpenDevices: (() -> Unit)? = null) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val swipeX = remember(track.id) { Animatable(0f) }
    var rowWidth by remember(track.id) { mutableFloatStateOf(1f) }
    fun clock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }
    cord.kasane.studio.brand.StudioMiniPlayer(
        title = track.title,
        artist = state.errorMessage ?: remoteName?.let { "$it · ${track.artist}" } ?: track.artist,
        position = clock(state.currentPositionMs), duration = clock(state.durationMs),
        fraction = if (state.durationMs > 0) (state.currentPositionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f,
        playing = state.isPlaying, loading = state.isLoading, canNext = state.canSkipNext, showTime = state.durationMs > 0,
        subtitleIsError = state.errorMessage != null,
        onOpen = onOpen, onPlayPause = actions.togglePlay, onNext = actions.next,
        onDevices = if (remoteName != null) onOpenDevices else null,
        height = 64.dp, cornerRadius = 0.dp, explicit = track.isExplicit, coverImage = {},
        modifier = modifier.graphicsLayer { translationX = swipeX.value }
            .onSizeChanged { rowWidth = it.width.toFloat().coerceAtLeast(1f) }
            .swipeToSkip(enabled = true, canNext = state.canSkipNext, canPrev = state.canSkipPrevious, offsetX = swipeX,
                minDistancePx = (rowWidth * 0.3f).coerceAtLeast(with(density) { 88.dp.toPx() }), flingPxPerSec = with(density) { 400.dp.toPx() },
                haptics = haptics, scope = scope, onNext = actions.next, onPrevious = actions.previous),
    )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FullContent(
    state: PlaybackUiState, track: Track, actions: PlayerActions, isFavorite: Boolean,
    remoteName: String?, onOpenDevices: (() -> Unit)?, onCollapse: () -> Unit,
    topInset: Dp, bottomInset: Dp, coverSize: Dp, gapTop: Dp, gap: Dp, sideBySide: Boolean,
    sessionMood: SessionMood? = null, onOpenMood: (() -> Unit)? = null, onResetMood: (() -> Unit)? = null,
    trackMood: MoodVector? = null,
    modifier: Modifier,
) {
    val colors = Studio.colors
    var menuOpen by remember { mutableStateOf(false) }
    var automixDialogOpen by remember { mutableStateOf(false) }
    val appCtx = LocalContext.current.applicationContext as? cord.kasane.music.KasaneApplication
    val mixMode = appCtx?.settings?.automixMode?.collectAsState()?.value ?: cord.kasane.music.automix.MixMode.OFF
    val mixFade = appCtx?.settings?.automixCrossfadeSec?.collectAsState()?.value ?: 8.0
    val mixAgg = appCtx?.settings?.automixAggression?.collectAsState()?.value ?: cord.kasane.music.automix.MixAggression.BALANCED
    val mixOnline = appCtx?.settings?.automixOnlineCandidates?.collectAsState()?.value ?: true
    val mixStrict = appCtx?.settings?.automixMoodStrictness?.collectAsState()?.value ?: cord.kasane.music.automix.MoodStrictness.BALANCED
    val mixVibe = appCtx?.settings?.automixVibe?.collectAsState()?.value ?: cord.kasane.music.automix.SmartMixVibe.AUTO
    val automixCfg = cord.kasane.music.automix.AutomixSettings(
        mode = mixMode,
        crossfadeSec = mixFade,
        aggression = mixAgg,
        onlineCandidates = mixOnline,
        moodStrictness = mixStrict,
        vibe = mixVibe,
    )
    if (automixDialogOpen && appCtx != null) {
        cord.kasane.ui.screens.AutomixQuickDialog(
            settings = automixCfg,
            onChange = appCtx.settings::applyAutomixSettings,
            onDismiss = { automixDialogOpen = false },
        )
    }
    val navigation = LocalTrackNavigation.current
    val allLinks by key(navigation) { (navigation?.links ?: kotlinx.coroutines.flow.MutableStateFlow(emptyMap())).collectAsState() }
    val links = allLinks[track.id]
    val controls: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(track.id, Modifier.weight(1f), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "titles") { _ ->
                Column {
                    StudioText(track.title, style = (if (sideBySide) Studio.type.h2 else Studio.type.stage).copy(color = colors.inkPrimary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    // Real metadata only: the track's own names, completed by the linked names YouTube supplied. Nothing generic.
                    val artistLink = links?.artist
                    val artistName = track.artist.takeIf { it.isNotBlank() } ?: artistLink?.title
                    val albumLink = links?.album
                    val albumName = track.album?.takeIf { it.isNotBlank() } ?: albumLink?.title
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (track.isExplicit) {
                            cord.kasane.studio.brand.StudioExplicitBadge()
                            Spacer(Modifier.width(6.dp))
                        }
                        if (artistName != null) PlayerLinkText(artistName, artistLink, "Open artist $artistName", navigation?.open, Modifier.weight(1f, fill = false))
                        if (albumName != null) {
                            if (artistName != null) StudioText(" · ", style = Studio.type.body.copy(color = colors.inkSecondary))
                            PlayerLinkText(albumName, albumLink, "Open album $albumName", navigation?.open, Modifier.weight(1f, fill = false))
                        }
                        if (trackMood != null) {
                            Spacer(Modifier.width(8.dp))
                            TrackMoodTag(trackMood, compact = true)
                        }
                    }
                }
            }
            TrackLikeButton(track, isFavorite, actions.toggleFavorite, refreshOnEnter = true)
        }
        if (state.errorMessage != null) Box(Modifier.fillMaxWidth().padding(top = 10.dp).studioSurface(colors.error.copy(alpha = 0.16f), StudioShapes.round12), propagateMinConstraints = true) {
            Column(Modifier.padding(12.dp)) {
                StudioText(state.errorMessage, style = Studio.type.body, color = colors.error)
                Row { StudioButton("Retry", actions.retry, kind = StudioButtonKind.Quiet); StudioButton("Dismiss", actions.dismissError, kind = StudioButtonKind.Quiet) }
            }
        } else state.noticeMessage?.let {
            cord.kasane.ui.components.KasaneBanner(it, modifier = Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(gap))
        val duration = state.durationMs
        val position = state.currentPositionMs.coerceIn(0, duration.coerceAtLeast(1))
        var scrub by remember(track.id) { mutableStateOf<Float?>(null) }
        cord.kasane.studio.components.StudioSlider(
            fraction = scrub ?: if (duration > 0) position.toFloat() / duration else 0f,
            enabled = duration > 0,
            onChange = { scrub = it },
            onChangeFinished = { scrub?.let { actions.seekTo((it * duration).toLong()) }; scrub = null },
            label = "Seek",
            modifier = Modifier.fillMaxWidth(),
        )
        val shown = scrub?.let { (it * duration).toLong() } ?: position
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            StudioText(formatDuration(shown / 1000.0), style = Studio.type.label.copy(color = Studio.colors.inkSecondary))
            StudioText(if (state.isLoading && duration == 0L) "Buffering…" else if (duration > 0) "−" + formatDuration((duration - shown).coerceAtLeast(0) / 1000.0) else formatDuration(0.0), style = Studio.type.label.copy(color = Studio.colors.inkSecondary))
        }
        Spacer(Modifier.height(gap / 2))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            cord.kasane.studio.components.StudioIconButton(KasaneIcons.Shuffle, "Shuffle", actions.shuffle, toggled = state.shuffleEnabled, tint = colors.inkSecondary, modifier = Modifier.semantics { stateDescription = if (state.shuffleEnabled) "On" else "Off" })
            cord.kasane.studio.components.StudioIconButton(KasaneIcons.SkipPrevious, "Previous track", actions.previous, enabled = state.canSkipPrevious, tint = colors.inkPrimary, hit = 56.dp, glyph = 32.dp)
            Box(contentAlignment = Alignment.Center) {
                cord.kasane.studio.components.StudioPlayButton(state.isPlaying, actions.togglePlay, KasaneIcons.Play, KasaneIcons.Pause, "Play", "Pause", size = if (sideBySide) 64.dp else 76.dp)
                if (state.isLoading) cord.kasane.studio.brand.StudioSpinner(androidx.compose.ui.graphics.Color.White, Modifier.size(34.dp))
            }
            cord.kasane.studio.components.StudioIconButton(KasaneIcons.SkipNext, "Next track", actions.next, enabled = state.canSkipNext, tint = colors.inkPrimary, hit = 56.dp, glyph = 32.dp)
            cord.kasane.studio.components.StudioIconButton(if (state.repeatMode == 1) KasaneIcons.RepeatOne else KasaneIcons.Repeat, "Repeat", actions.repeat, toggled = state.repeatMode != 0, tint = colors.inkSecondary,
                modifier = Modifier.semantics { stateDescription = when (state.repeatMode) { 1 -> "Repeat one"; 2 -> "Repeat all"; else -> "Off" } })
        }
        if (sideBySide) Spacer(Modifier.height(6.dp)) else Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            (LocalContext.current.applicationContext as? cord.kasane.music.KasaneApplication)?.let { app ->
                BackgroundWorkChip(app.backgroundWork.bus)
                Spacer(Modifier.width(4.dp))
                if (automixCfg.mode != cord.kasane.music.automix.MixMode.OFF) {
                    cord.kasane.ui.screens.AutomixStatusPill(
                        settings = automixCfg,
                        onClick = { automixDialogOpen = true },
                    )
                    Spacer(Modifier.width(6.dp))
                }
            }
        }
        // Lyrics, queue and output stay in the thumb zone; status chips never squeeze their targets.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Which device plays, bottom-left like Spotify; a tap opens Connect.
            if (onOpenDevices != null) {
                cord.kasane.studio.components.StudioIconButton(KasaneIcons.Devices, remoteName ?: if (cord.kasane.music.connect.AndroidConnect.isTablet(LocalContext.current)) "This tablet" else "This phone",
                    onOpenDevices, toggled = remoteName != null, tint = colors.inkSecondary)
                Spacer(Modifier.width(8.dp))
            }
            actions.openLyrics?.let { open ->
                Spacer(Modifier.weight(1f))
                cord.kasane.studio.components.StudioIconButton(KasaneIcons.Lyrics, "Lyrics", open, tint = colors.inkSecondary)
            }
            if (actions.openLyrics == null) Spacer(Modifier.weight(1f))
            cord.kasane.studio.components.StudioIconButton(KasaneIcons.QueueMusic, if (state.queue.size > 1) "Up next, ${state.queue.size} songs" else "Up next", actions.openQueue, tint = colors.inkSecondary)
        }
    }
    Column(modifier.fillMaxSize().padding(bottom = bottomInset + 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // Title is centred on the screen, independent of how wide the action group is.
        Box(Modifier.fillMaxWidth().padding(top = topInset).height(56.dp).padding(horizontal = 4.dp)) {
            cord.kasane.studio.components.StudioIconButton(KasaneIcons.ChevronDown, "Minimize player", onCollapse, modifier = Modifier.align(Alignment.CenterStart), tint = colors.inkPrimary)
            if (sessionMood != null && onOpenMood != null) {
                SessionMoodChip(
                    session = sessionMood,
                    onClick = onOpenMood,
                    onResetToAuto = onResetMood,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                StudioText("Now playing", Modifier.align(Alignment.Center),
                    style = Studio.type.label, textAlign = TextAlign.Center)
            }
            Row(Modifier.align(Alignment.CenterEnd)) {
                Box {
                    StudioIconButton(KasaneIcons.MoreVert, "More options", { menuOpen = true }, tint = Studio.colors.inkSecondary)
                    val playerExtras = if (appCtx != null) listOf(
                        MenuEntry(
                            label = "Automix · ${cord.kasane.ui.screens.automixSummary(automixCfg)}",
                            icon = KasaneIcons.CompareArrows,
                            group = MenuEntry.GROUP_PLAYBACK,
                        ) { automixDialogOpen = true }
                    ) else emptyList()
                    TrackContextMenu(track, menuOpen, { menuOpen = false }, onPlay = { if (!state.isPlaying) actions.togglePlay() },
                        onLocalFavorite = actions.toggleFavorite, localFavorite = isFavorite, extra = playerExtras)
                }
            }
        }
        if (sideBySide) {
            Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp)) {
                Spacer(Modifier.width(coverSize + 24.dp))
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                    content = controls,
                )
            }
        } else {
            Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().fillMaxHeight().padding(horizontal = 24.dp)) {
                // PlayerSheet draws the shared artwork over this slot.
                Spacer(Modifier.height(gapTop + coverSize + gap).fillMaxWidth())
                controls()
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
fun PlayerSheetCollapsedPreview() {
    KasaneTheme(dynamicColor = false) {
        val sheet = rememberPlayerSheetState()
        Box(Modifier.fillMaxSize().background(Studio.colors.ground)) {
            PlayerSheet(previewState(), sheet, previewActions(), false, dockedBottom = 80.dp)
        }
    }
}

@Preview(name = "360", showBackground = true, widthDp = 360, heightDp = 780)
@Preview(name = "412", showBackground = true, widthDp = 412, heightDp = 892)
@Preview(name = "700", showBackground = true, widthDp = 700, heightDp = 900)
@Composable
fun PlayerSheetExpandedPreview() {
    KasaneTheme(dynamicColor = false) {
        val sheet = rememberPlayerSheetState()
        LaunchedEffect(Unit) { sheet.progress.snapTo(1f) }
        Box(Modifier.fillMaxSize().background(Studio.colors.ground)) { PlayerSheet(previewState(), sheet, previewActions(), true, dockedBottom = 80.dp) }
    }
}

private fun previewState() = PlaybackUiState(currentTrack = Track("preview", "Midnight City Lights with a very long title", "Aether"), durationMs = 240000,
    currentPositionMs = 65000, isPlaying = true, canSkipNext = true, canSkipPrevious = true, queue = List(8) { Track("q$it", "T$it", "A") }, queueIndex = 0)
private fun previewActions() = PlayerActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {})

@Composable
private fun PlayerLinkText(text: String, link: CatalogItem?, clickLabel: String, onOpen: ((CatalogItem) -> Unit)?, modifier: Modifier) {
    val colors = Studio.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    StudioText(
        text,
        style = Studio.type.body.copy(color = if (link != null && pressed) colors.inkPrimary else colors.inkSecondary),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.then(
            if (link != null) Modifier.clip(StudioShapes.round4)
                .clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClickLabel = clickLabel) { onOpen?.invoke(link) }
            else Modifier,
        ),
    )
}
