package cord.kasane.desktop.ui

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.components.StudioProgressBar
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind
import cord.kasane.studio.components.StudioChip
import cord.kasane.studio.components.StudioIconButton



import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.zIndex
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import cord.kasane.desktop.playback.PlayerState
import cord.kasane.desktop.playback.RepeatMode
import cord.kasane.music.model.Track
import cord.kasane.music.playback.QueuePolicy
import cord.kasane.music.profile.SessionMood
import cord.kasane.music.provider.CloudLikeState
import cord.kasane.ui.components.KasaneSlider
import cord.kasane.ui.components.MenuEntry
import cord.kasane.ui.components.SessionMoodChip
import cord.kasane.ui.components.TrackMoodTag
import kotlinx.coroutines.launch

/** Everything the player surfaces need; routes to local playback or, later, a Connect target. */
interface PlayerControls {
    fun toggle(); fun next(); fun previous(); fun seek(sec: Double); fun setVolume(v: Float)
    fun toggleShuffle(); fun cycleRepeat(); fun playIndex(i: Int); fun remove(i: Int); fun move(from: Int, to: Int)
    fun selectRadioChip(chip: cord.kasane.music.provider.RadioChip) {}
}

@Composable
private fun SeekBar(
    state: PlayerState,
    controls: PlayerControls,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    var dragging by remember(state.current?.id) { mutableStateOf<Float?>(null) }
    val duration = state.durationSec.coerceAtLeast(0.0)
    val textStyle = if (compact) Studio.type.tiny else Studio.type.label
    val timeWidth = if (compact) 40.dp else 44.dp
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
    ) {
        StudioText(
            formatTime(dragging?.toDouble() ?: state.positionSec),
            style = textStyle,
            color = Studio.colors.inkSecondary,
            textAlign = if (compact) TextAlign.End else TextAlign.Start,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(timeWidth),
        )
        val mixProgress = state.transitionProgress
        if (mixProgress != null) {
            val nextTitle = state.transitionNext?.title
            val clamped = mixProgress.coerceIn(0f, 1f)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    StudioText(
                        text = if (nextTitle != null) "Mixing into $nextTitle" else "Mixing…",
                        style = if (compact) Studio.type.tiny else Studio.type.small,
                        color = Studio.colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!compact) {
                        StudioText(
                            text = "${(clamped * 100f).toInt()}%",
                            style = Studio.type.tiny,
                            color = Studio.colors.sung,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .height(if (compact) 3.dp else 4.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(Studio.colors.track),
                ) {
                    Box(
                        Modifier.fillMaxHeight()
                            .fillMaxWidth(clamped)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(Studio.colors.sung),
                    )
                }
            }
        } else {
            KasaneSlider(
                value = (dragging ?: state.positionSec.toFloat()).coerceIn(0f, duration.toFloat().coerceAtLeast(0.01f)),
                onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let { controls.seek(it.toDouble()) }; dragging = null },
                valueRange = 0f..duration.toFloat().coerceAtLeast(0.01f),
                enabled = duration > 0,
                compact = compact,
                expressive = !compact,
                modifier = Modifier.weight(1f),
            )
        }
        StudioText(
            formatTime(duration),
            style = textStyle,
            color = Studio.colors.inkSecondary,
            textAlign = if (compact) TextAlign.Start else TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(timeWidth),
        )
    }
}

@Composable
private fun TransportButtons(
    state: PlayerState,
    controls: PlayerControls,
    playSize: Dp = 40.dp,
    compact: Boolean = false,
    large: Boolean = false,
) {
    val sideButtonSize = if (large) 44.dp else 34.dp
    val skipButtonSize = if (large) 48.dp else 36.dp
    val sideIconSize = if (large) 22.dp else 18.dp
    val skipIconSize = if (large) 28.dp else 22.dp
    val playIconSize = if (large) 30.dp else 22.dp

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (large) 12.dp else 6.dp),
    ) {
        if (!compact) {
            StudioIconButton(KasaneIcons.Shuffle, if (state.shuffle) "Shuffle on" else "Shuffle off", controls::toggleShuffle, modifier = Modifier.size(sideButtonSize), tint = if (state.shuffle) Studio.colors.inkPrimary else Studio.colors.inkSecondary)
        }
        StudioIconButton(KasaneIcons.SkipPrevious, "Previous", controls::previous, modifier = Modifier.size(skipButtonSize), tint = Studio.colors.inkSecondary, enabled = state.current != null)
        cord.kasane.ui.components.KasaneMorphPlayButton(
            isPlaying = state.isPlaying, isLoading = state.isLoading,
            onClick = controls::toggle, enabled = state.current != null,
            size = playSize, iconSize = playIconSize,
        )
        StudioIconButton(KasaneIcons.SkipNext, "Next", controls::next, modifier = Modifier.size(skipButtonSize), tint = Studio.colors.inkSecondary, enabled = state.canNext)
        if (!compact) {
            StudioIconButton(if (state.repeat == RepeatMode.ONE) KasaneIcons.RepeatOne else KasaneIcons.Repeat, "Repeat ${state.repeat.name.lowercase()}", controls::cycleRepeat, modifier = Modifier.size(sideButtonSize), tint = if (state.repeat != RepeatMode.OFF) Studio.colors.inkPrimary else Studio.colors.inkSecondary)
        }
    }
}

/** Bottom bar: track on the left, transport in the middle, queue/device/volume on the right. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerBar(
    state: PlayerState,
    controls: PlayerControls,
    actions: Actions,
    queueOpen: Boolean,
    onToggleQueue: () -> Unit,
    onExpand: () -> Unit,
    deviceButton: @Composable () -> Unit,
    deviceLabel: String?,
    lyricsOpen: Boolean = false,
    onToggleLyrics: () -> Unit = {},
    workChip: @Composable () -> Unit = {},
    automixChip: @Composable () -> Unit = {},
) {
    var preMuteVolume by remember { mutableFloatStateOf(0.8f) }
    Box(Modifier.studioSurface(Studio.colors.raised), propagateMinConstraints = true) {
        Column {
            StudioDivider()
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val barWidth = maxWidth
                val track = state.current
                val miniMode = barWidth < 560.dp
                val showShuffleRepeat = barWidth >= 680.dp
                val showVolume = barWidth >= 860.dp
                val showAutomixChip = barWidth >= 860.dp
                val showWorkAndDeviceChips = showAutomixChip
                // Desktop hit targets are 32–36 dp per design-system.md; overriding M3's 48 dp mobile
                // floor inside PlayerBar prevents hidden 48 dp boxes from pushing Expand/Volume off-screen.
            if (miniMode) {
                val progress = if (state.durationSec > 0.0) (state.positionSec / state.durationSec).toFloat().coerceIn(0f, 1f) else 0f
                Column(Modifier.fillMaxWidth()) {
                    StudioProgressBar(progress, modifier = Modifier.fillMaxWidth().height(2.dp), color = Studio.colors.sung, track = Studio.colors.line)
                    Row(
                        Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            Modifier
                                .weight(1f)
                                .clip(StudioShapes.round8)
                                .clickable(enabled = track != null, onClick = onExpand)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (track != null) {
                                cord.kasane.ui.components.MixingArtwork(track.thumbnailUri, state.liveTransition, Modifier.size(42.dp), StudioShapes.round8)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    StudioText(track.title, style = Studio.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        if (track.isExplicit) cord.kasane.studio.brand.StudioExplicitBadge()
                                        StudioText(track.artist, style = Studio.type.small, color = Studio.colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            } else {
                                StudioText("Nothing playing", style = Studio.type.body, color = Studio.colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (barWidth >= 380.dp) {
                            StudioIconButton(KasaneIcons.SkipPrevious, "Previous", controls::previous, modifier = Modifier.size(32.dp), tint = Studio.colors.inkSecondary, enabled = track != null)
                        }
                        cord.kasane.ui.components.KasaneMorphPlayButton(
                            isPlaying = state.isPlaying,
                            isLoading = state.isLoading,
                            onClick = controls::toggle,
                            enabled = track != null,
                            size = 38.dp,
                            iconSize = 20.dp,
                        )
                        StudioIconButton(KasaneIcons.SkipNext, "Next", controls::next, modifier = Modifier.size(32.dp), tint = Studio.colors.inkSecondary, enabled = state.canNext)
                        if (queueOpen) {
                            StudioIconButton(KasaneIcons.QueueMusic, "Close queue", onToggleQueue, modifier = Modifier.size(32.dp), glyph = 18.dp, tint = Studio.colors.inkSecondary)
                        } else {
                            StudioIconButton(KasaneIcons.QueueMusic, "Open queue", onToggleQueue, modifier = Modifier.size(32.dp), tint = Studio.colors.inkSecondary)
                        }
                        StudioIconButton(KasaneIcons.Expand, "Expand Now Playing", onExpand, modifier = Modifier.size(32.dp), tint = Studio.colors.inkSecondary, enabled = track != null)
                    }
                }
            } else {
                val symmetricSides = barWidth >= 1220.dp
                val barHeight = if (showAutomixChip || showWorkAndDeviceChips) 86.dp else 78.dp
                Row(
                    Modifier.fillMaxWidth().height(barHeight).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        if (symmetricSides) Modifier.width(332.dp) else Modifier.widthIn(max = if (barWidth < 860.dp) 180.dp else 230.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (track != null) {
                            Box(Modifier.weight(1f, fill = false)) {
                            TrackMenu(track, actions) {
                            val hover = remember { MutableInteractionSource() }
                            val hovered by hover.collectIsHoveredAsState()
                            LaunchedEffect(hovered, track.id) { if (hovered) actions.loadLinks(track) }
                            val links = actions.linksFor(track.id)
                            Row(
                                Modifier
                                    .clip(StudioShapes.round8)
                                    .hoverable(hover)
                                    .clickable(onClick = onExpand)
                                    .padding(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                cord.kasane.ui.components.MixingArtwork(track.thumbnailUri, state.liveTransition, Modifier.size(46.dp), StudioShapes.round8)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.widthIn(max = 240.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    StudioText(track.title, style = Studio.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        if (track.isExplicit) cord.kasane.studio.brand.StudioExplicitBadge()
                                        TrackByline(track.artist, null, links, Studio.type.small, actions::open)
                                    }
                                }
                            }
                            }
                            }
                            LikeButton(track, actions)
                        } else {
                            StudioText("Nothing playing", style = Studio.type.body, color = Studio.colors.inkSecondary)
                        }
                    }

                    Column(
                        Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        TransportButtons(state, controls, playSize = 38.dp, compact = !showShuffleRepeat)
                        SeekBar(
                            state = state,
                            controls = controls,
                            compact = true,
                            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                        )
                    }

                    Column(
                        modifier = if (showAutomixChip) Modifier.width(332.dp) else Modifier,
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                    ) {
                        if (showAutomixChip || showWorkAndDeviceChips) Row(
                            Modifier.fillMaxWidth().heightIn(max = 32.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                        ) {
                            if (showWorkAndDeviceChips) workChip()
                            if (showAutomixChip) automixChip()
                            if (deviceLabel != null && barWidth >= 1480.dp) {
                                Box(Modifier.padding(end = 4.dp).studioSurface(Studio.colors.control, StudioShapes.round8), propagateMinConstraints = true) {
                                    StudioText(
                                        deviceLabel,
                                        style = Studio.type.label,
                                        color = Studio.colors.inkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 72.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StudioIconButton(
                                KasaneIcons.Lyrics,
                                if (lyricsOpen) "Close lyrics" else "Show lyrics",
                                onToggleLyrics,
                                modifier = Modifier.size(34.dp),
                                toggled = lyricsOpen,
                                glyph = if (lyricsOpen) 19.dp else 24.dp,
                                tint = if (lyricsOpen) Studio.colors.inkPrimary else Studio.colors.inkSecondary,
                                enabled = track != null,
                            )
                            StudioIconButton(
                                KasaneIcons.QueueMusic,
                                if (queueOpen) "Close queue" else "Open queue",
                                onToggleQueue,
                                modifier = Modifier.size(34.dp),
                                toggled = queueOpen,
                                glyph = if (queueOpen) 19.dp else 24.dp,
                                tint = if (queueOpen) Studio.colors.inkPrimary else Studio.colors.inkSecondary,
                            )
                            deviceButton()
                            if (showVolume) {
                                var volumeDrag by remember { mutableStateOf<Float?>(null) }
                                var volumeWheel by remember { mutableStateOf<Float?>(null) }
                                val sendVolume = rememberCoalesced<Float>(80) { controls.setVolume(it) }
                                LaunchedEffect(state.volume) {
                                    volumeWheel?.let { if (kotlin.math.abs(state.volume - it) < 0.02f) volumeWheel = null }
                                }
                                val currentVol = volumeDrag ?: volumeWheel ?: state.volume
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.onPointerEvent(PointerEventType.Scroll) { event ->
                                        val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                        if (delta != 0f) {
                                            val next = ((volumeWheel ?: state.volume) - delta * 0.05f).coerceIn(0f, 1f)
                                            volumeWheel = next
                                            sendVolume(next)
                                            event.changes.forEach { it.consume() }
                                        }
                                    },
                                ) {
                                    StudioIconButton(when {
                                                currentVol <= 0.01f -> KasaneIcons.VolumeOff
                                                currentVol < 0.5f -> KasaneIcons.VolumeDown
                                                else -> KasaneIcons.VolumeUp
                                            }, if (currentVol <= 0.01f) "Unmute" else "Mute", {
                                            if (currentVol > 0.01f) {
                                                preMuteVolume = currentVol
                                                controls.setVolume(0f)
                                            } else {
                                                controls.setVolume(preMuteVolume.coerceAtLeast(0.2f))
                                            }
                                        }, modifier = Modifier.size(34.dp), tint = Studio.colors.inkSecondary)
                                    KasaneSlider(
                                        value = currentVol,
                                        compact = true,
                                        onValueChange = { volumeDrag = it; sendVolume(it) },
                                        onValueChangeFinished = { volumeDrag?.let(controls::setVolume); volumeDrag = null },
                                        modifier = Modifier.width(if (barWidth >= 1120.dp) 100.dp else 80.dp),
                                    )
                                }
                                Spacer(Modifier.width(2.dp))
                            }
                            StudioIconButton(KasaneIcons.Expand, "Expand Now Playing", onExpand, modifier = Modifier.size(34.dp), tint = Studio.colors.inkSecondary, enabled = track != null)
                        }
                    }
                }
            }
            }
            if (state.error != null && state.current != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StudioText(
                        "Can't play this song.",
                        color = Studio.colors.error,
                        style = Studio.type.small,
                    )
                    StudioButton("Retry", { controls.playIndex(state.index) }, kind = StudioButtonKind.Quiet)
                }
            }
        }
    }
}

/** The YouTube Music heart: only for signed-in YouTube tracks; hidden for guests and local files. */
@Composable
private fun LikeButton(track: Track, actions: Actions) {
    if (!actions.likesEnabled || track.isLocal || track.sourceProvider != "youtube") return
    val state = actions.likeState(track.id)
    val liked = state == CloudLikeState.LIKED
    StudioIconButton(if (liked) KasaneIcons.FavoriteFilled else KasaneIcons.Favorite, if (liked) "Remove YouTube Music like" else "Like on YouTube Music", { actions.toggleLike(track) }, modifier = Modifier.size(36.dp), tint = if (liked) Studio.colors.sung else Studio.colors.inkSecondary, enabled = !actions.isLikePending(track.id) && state != CloudLikeState.LOADING)
}

/**
 * The queue in real play order — Now playing, Up next, Played — via the shared [QueuePolicy].
 * Rows carry both queue operations and the full track menu; reordering is offered as menu moves.
 */
@Composable
fun QueueList(
    state: PlayerState,
    controls: PlayerControls,
    actions: Actions,
    modifier: Modifier = Modifier,
    headerTrailing: (@Composable () -> Unit)? = null,
) {
    val sections = remember(state.queue.size, state.index) {
        QueuePolicy.sections(
            state.queue.size,
            state.index,
            if (state.index >= 0) (state.index + 1 until state.queue.size).toList() else emptyList(),
        )
    }
    var showPlayed by remember { mutableStateOf(false) }
    var upNext by remember(sections.upNext, state.queue.map { it.id }) { mutableStateOf(sections.upNext) }
    var dragStartIndex by remember { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()
    val playedItemCount = if (sections.played.isNotEmpty()) 1 + (if (showPlayed) sections.played.size else 0) else 0
    val headerCount = playedItemCount + 3
    val currentHeaderCount by rememberUpdatedState(headerCount)
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val f = from.index - currentHeaderCount
        val t = to.index - currentHeaderCount
        if (f in upNext.indices && t in upNext.indices) {
            upNext = upNext.toMutableList().apply { add(t, removeAt(f)) }
        }
    }
    Column(modifier.fillMaxWidth()) {
        cord.kasane.ui.screens.QueueHeading(state.queue.size, state.shuffle, headerTrailing)
        if (state.radioChips.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                state.radioChips.forEach { chip ->
                    StudioChip(
                        text = chip.label,
                        selected = chip.selected,
                        onClick = { controls.selectRadioChip(chip) },
                    )
                }
            }
        }
        if (state.queue.isEmpty()) return@Column
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (sections.played.isNotEmpty()) {
                item(key = "h-played") {
                    Row(
                        Modifier.fillMaxWidth().clickable { showPlayed = !showPlayed }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StudioText("Played · ${sections.played.size}", style = Studio.type.label, color = Studio.colors.inkSecondary, modifier = Modifier.weight(1f))
                        StudioIcon(if (showPlayed) KasaneIcons.ChevronUp else KasaneIcons.ChevronDown, Studio.colors.inkSecondary, contentDescription = if (showPlayed) "Hide played" else "Show played")
                    }
                }
                if (showPlayed) itemsIndexed(sections.played, key = { pos, qi -> "p:${state.queue[qi].id}#$pos" }) { _, queueIndex ->
                    Box(Modifier.padding(horizontal = 6.dp)) {
                        TrackRow(
                            state.queue[queueIndex],
                            actions,
                            menuExtras = listOf(MenuEntry("Remove from queue", icon = KasaneIcons.RemoveCircle, group = 0) { controls.remove(queueIndex) }),
                            onPlay = { controls.playIndex(queueIndex) },
                        )
                    }
                }
            }
            item(key = "h-now") {
                StudioText(
                    "Now playing",
                    style = Studio.type.label,
                    color = Studio.colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item(key = "current") {
                val current = state.queue.getOrNull(sections.currentIndex)
                if (current != null) {
                    Box(Modifier.padding(horizontal = 6.dp)) {
                        TrackRow(
                            current,
                            actions,
                            current = true,
                            showMoodTag = true,
                            autoAdded = current.id in state.autoAddedIds,
                            transitionInfo = state.queueTransitionInfo[current.id],
                            onPlay = controls::toggle,
                        )
                    }
                }
            }
            item(key = "h-up") {
                cord.kasane.ui.screens.UpNextHeading(upNext.size)
            }
            itemsIndexed(upNext, key = { _, qi -> "q:${state.queue[qi].id}#$qi" }) { position, queueIndex ->
                val track = state.queue[queueIndex]
                val itemKey = "q:${track.id}#$queueIndex"
                val canDrag = upNext.size > 1
                ReorderableItem(reorderState, key = itemKey) { dragging ->
                    val onStartDrag: () -> Unit = { dragStartIndex = queueIndex }
                    val onStopDrag: () -> Unit = {
                        val start = dragStartIndex
                        dragStartIndex = null
                        val nowPos = upNext.indexOf(queueIndex)
                        if (start != null && nowPos >= 0) {
                            val target = sections.currentIndex + 1 + nowPos
                            if (target != start) controls.move(start, target)
                        }
                    }
                    val queueOps = buildList {
                        if (position > 0) add(MenuEntry("Move up", icon = KasaneIcons.ArrowUp, group = 0) { controls.move(queueIndex, queueIndex - 1) })
                        if (position < upNext.lastIndex) add(MenuEntry("Move down", icon = KasaneIcons.ArrowDown, group = 0) { controls.move(queueIndex, queueIndex + 1) })
                        add(MenuEntry("Remove from queue", icon = KasaneIcons.RemoveCircle, group = 0) { controls.remove(queueIndex) })
                    }
                    val dragRowModifier = if (canDrag) {
                        Modifier
                            .zIndex(if (dragging) 1f else 0f)
                            .then(
                                if (dragging) Modifier
                                    .background(Studio.colors.track, StudioShapes.round8)
                                    .border(1.dp, Studio.colors.line, StudioShapes.round8)
                                else Modifier
                            )
                            .draggableHandle(
                                onDragStarted = { onStartDrag() },
                                onDragStopped = { onStopDrag() },
                            )
                    } else Modifier
                    Box(Modifier.padding(horizontal = 6.dp)) {
                        TrackRow(
                            track,
                            actions,
                            menuExtras = queueOps,
                            showMoodTag = true,
                            autoAdded = track.id in state.autoAddedIds,
                            transitionInfo = state.queueTransitionInfo[track.id],
                            onPlay = { controls.playIndex(queueIndex) },
                            rowModifier = dragRowModifier,
                            dragHandle = if (canDrag) ({
                                StudioIcon(
                                    KasaneIcons.DragHandle,
                                    Studio.colors.inkSecondary,
                                    contentDescription = "Reorder ${track.title}",
                                    modifier = Modifier
                                        .size(28.dp)
                                        .padding(4.dp)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .draggableHandle(
                                            onDragStarted = { onStartDrag() },
                                            onDragStopped = { onStopDrag() },
                                        ),
                                )
                            }) else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun QueuePanel(state: PlayerState, controls: PlayerControls, actions: Actions, onClose: () -> Unit) {
    QueueList(
        state = state,
        controls = controls,
        actions = actions,
        modifier = Modifier.fillMaxSize(),
        headerTrailing = {
            StudioIconButton(KasaneIcons.Close, "Close queue", onClose, modifier = Modifier.size(36.dp), tint = Studio.colors.inkSecondary)
        },
    )
}

/**
 * Full-window desktop Now Playing stage:
 * - Balanced horizontal 2-column hero (large square artwork up to 436 dp on the left + full-width
 *   metadata, seek, large transport, and volume deck on the right) on desktop widths, falling back
 *   to a centered vertical stack when resized narrow.
 * - Independent toggleable right-side Queue / Lyrics panel: opening or closing Queue or Lyrics
 *   never collapses Now Playing, and the hero stage smoothly re-centers in the available width.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NowPlaying(
    state: PlayerState,
    controls: PlayerControls,
    actions: Actions,
    onClose: () -> Unit,
    deviceButton: @Composable () -> Unit,
    deviceLabel: String? = null,
    queueOpen: Boolean = false,
    onToggleQueue: () -> Unit = {},
    lyricsOpen: Boolean = false,
    onToggleLyrics: () -> Unit = {},
    lyricsContent: (@Composable () -> Unit)? = null,
    detailsContent: (@Composable () -> Unit)? = null,
    stageLyrics: (@Composable (onClose: () -> Unit) -> Unit)? = null,
    workChip: @Composable () -> Unit = {},
    automixChip: @Composable () -> Unit = {},
    sessionMood: SessionMood? = null,
    onOpenMood: (() -> Unit)? = null,
    onResetMood: (() -> Unit)? = null,
) {
    val track = state.current
    val colors = Studio.colors
    LaunchedEffect(track?.id) {
        if (track != null) actions.loadLinks(track)
    }

    var detailsOpen by remember { mutableStateOf(false) }

    // Vertical drag-to-dismiss scoped to the top bar and hero stage (never the scrollable Queue/Lyrics side pane
    // and orthogonal to horizontal Seek/Volume sliders) so dragging down smoothly collapses NowPlaying.
    val scope = rememberCoroutineScope()
    val dismissOffset = remember { Animatable(0f) }
    val dismissThresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 110.dp.toPx() }
    val dragDismissState = rememberDraggableState { delta ->
        scope.launch {
            dismissOffset.snapTo((dismissOffset.value + delta).coerceAtLeast(0f))
        }
    }
    val onDragStopped: suspend kotlinx.coroutines.CoroutineScope.(Float) -> Unit = { velocity ->
        if (dismissOffset.value > dismissThresholdPx || velocity > 1200f) {
            dismissOffset.snapTo(0f)
            onClose()
        } else {
            scope.launch { dismissOffset.animateTo(0f, cord.kasane.ui.theme.KasaneMotion.spatialSlow()) }
        }
    }

    Box(Modifier
            .fillMaxSize()
            .offset { androidx.compose.ui.unit.IntOffset(0, dismissOffset.value.toInt()) }
            .graphicsLayer {
                alpha = (1f - (dismissOffset.value / 560f)).coerceIn(0.35f, 1f)
            }.studioSurface(colors.ground), propagateMinConstraints = true) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val npWidth = maxWidth
            val wide = npWidth >= 1180.dp && maxHeight >= 640.dp && stageLyrics != null
            val centerLyrics = wide && lyricsOpen
            val activePane: Int? = when {
                detailsOpen && detailsContent != null -> 2
                !wide && lyricsOpen && lyricsContent != null -> 1
                queueOpen -> 0
                else -> null
            }
            var lastPane by remember { mutableStateOf(0) }
            if (activePane != null) lastPane = activePane
            val showLyrics = centerLyrics || activePane == 1
            val showQueue = activePane == 0
            val toggleQueue = {
                if (detailsOpen) {
                    detailsOpen = false
                    if (!queueOpen) onToggleQueue()
                } else {
                    onToggleQueue()
                }
            }
            val toggleLyrics = {
                if (wide) {
                    onToggleLyrics()
                } else if (detailsOpen) {
                    detailsOpen = false
                    if (!lyricsOpen) onToggleLyrics()
                } else {
                    onToggleLyrics()
                }
            }
            val compactTopBar = npWidth < 860.dp
            val overlayPane = npWidth < 840.dp
            val shortWindow = maxHeight < 420.dp
            val hPad = if (npWidth < 520.dp) 12.dp else 24.dp
            val vPad = if (shortWindow) 6.dp else 12.dp
            val sidePaneWidth = (npWidth * 0.28f).coerceIn(280.dp, 360.dp)

            Column(Modifier.fillMaxSize().padding(horizontal = hPad, vertical = vPad)) {
                // Subtle pill handle + top bar (draggable downwards to dismiss)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(dragDismissState, Orientation.Vertical, onDragStopped = onDragStopped),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (!shortWindow) {
                        Box(
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .width(36.dp)
                                .height(4.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(colors.line),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StudioIconButton(KasaneIcons.ChevronDown, "Minimize player", onClose, modifier = Modifier.size(36.dp), tint = Studio.colors.inkSecondary)
                        if (npWidth >= 420.dp) {
                            StudioText(
                                "Now playing",
                                style = Studio.type.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (deviceLabel != null && !compactTopBar) {
                                Box(Modifier.studioSurface(colors.control, StudioShapes.round8), propagateMinConstraints = true) {
                                    StudioText(
                                        deviceLabel,
                                        style = Studio.type.label,
                                        color = colors.inkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 160.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            if (!compactTopBar) workChip()
                            if (npWidth >= 520.dp) automixChip()
                            if (sessionMood != null && onOpenMood != null && npWidth >= 480.dp) {
                                SessionMoodChip(
                                    session = sessionMood,
                                    onClick = onOpenMood,
                                    onResetToAuto = onResetMood,
                                )
                            }
                            if (lyricsContent != null) {
                                NowPlayingPaneToggle(
                                    active = showLyrics,
                                    icon = KasaneIcons.Lyrics,
                                    label = if (compactTopBar) null else "Lyrics",
                                    contentDescription = if (showLyrics) "Hide lyrics" else "Show lyrics",
                                    onClick = toggleLyrics,
                                )
                            }
                            NowPlayingPaneToggle(
                                active = showQueue,
                                icon = KasaneIcons.QueueMusic,
                                label = if (compactTopBar) null else "Queue · ${state.queue.size}",
                                contentDescription = if (showQueue) "Hide queue" else "Show queue",
                                onClick = toggleQueue,
                            )
                            if (detailsContent != null) NowPlayingPaneToggle(
                                active = activePane == 2,
                                icon = KasaneIcons.Info,
                                label = if (compactTopBar) null else "Details",
                                contentDescription = if (activePane == 2) "Hide track details" else "Show track details",
                                onClick = { detailsOpen = !detailsOpen },
                            )
                            deviceButton()
                        }
                    }
                }

                Spacer(Modifier.height(if (shortWindow) 4.dp else 12.dp))

                if (track == null) return@Column

                val paneContent: @Composable () -> Unit = {
                    AnimatedContent(
                        targetState = lastPane,
                        transitionSpec = {
                            fadeIn(cord.kasane.ui.theme.KasaneMotion.effectsDefault()) togetherWith fadeOut(cord.kasane.ui.theme.KasaneMotion.effectsDefault())
                        },
                        label = "nowPlayingSidePane",
                    ) { pane ->
                        if (pane == 2 && detailsContent != null) {
                            detailsContent()
                        } else if (pane == 1 && lyricsContent != null) {
                            lyricsContent()
                        } else {
                            QueuePanel(
                                state = state,
                                controls = controls,
                                actions = actions,
                                onClose = toggleQueue,
                            )
                        }
                    }
                }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Row(Modifier.fillMaxSize()) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .then(if (centerLyrics) Modifier.width((npWidth * 0.32f).coerceAtMost(480.dp)) else Modifier.weight(1f))
                                .fillMaxHeight()
                                .draggable(dragDismissState, Orientation.Vertical, onDragStopped = onDragStopped),
                            contentAlignment = Alignment.Center,
                        ) {
                            val stageW = maxWidth.coerceAtLeast(1.dp)
                            val stageH = maxHeight.coerceAtLeast(1.dp)
                            // Wide-short tiles (e.g. 1280x340) MUST use side-by-side so controls stay beside the cover
                            val sideBySide = !centerLyrics && stageW >= 540.dp
                            val compactVert = stageH < 420.dp || (!sideBySide && stageH < 620.dp)

                            if (sideBySide) {
                                val maxArt = minOf(
                                    (stageH - 16.dp).coerceAtLeast(72.dp),
                                    (stageW * 0.40f).coerceAtLeast(72.dp),
                                )
                                val artSize = maxArt.coerceAtMost(436.dp)
                                val deckWidth = (stageW - artSize - 28.dp).coerceAtLeast(160.dp).coerceAtMost(472.dp)

                                Row(
                                    modifier = Modifier
                                        .widthIn(max = 980.dp)
                                        .padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(if (stageW < 680.dp) 18.dp else 32.dp, Alignment.CenterHorizontally),
                                ) {
                                    Box(
                                        Modifier.border(1.dp, colors.line.copy(alpha = 0.6f), StudioShapes.round16),
                                    ) {
                                        cord.kasane.ui.components.MixingArtwork(track.thumbnailUri, state.liveTransition, Modifier.size(artSize), StudioShapes.round16, minPixels = 800)
                                    }
                                    NowPlayingControlDeck(
                                        track = track,
                                        state = state,
                                        controls = controls,
                                        actions = actions,
                                        onCloseAndOpen = { item -> onClose(); actions.open(item) },
                                        compactVertical = compactVert,
                                        modifier = Modifier.width(deckWidth).verticalScroll(rememberScrollState()),
                                    )
                                }
                            } else {
                                val showArt = stageH >= 300.dp
                                val artSize = minOf(
                                    (stageH - if (compactVert) 260.dp else 340.dp).coerceAtLeast(80.dp),
                                    (stageW - 24.dp).coerceAtLeast(80.dp),
                                ).coerceAtMost(if (centerLyrics) 440.dp else 300.dp)
                                val deckWidth = if (showArt && artSize >= 260.dp) artSize else (stageW - 8.dp).coerceAtLeast(140.dp).coerceAtMost(440.dp)

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                        .padding(vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(if (compactVert) 10.dp else 18.dp, Alignment.CenterVertically),
                                ) {
                                    if (showArt) {
                                        Box(
                                            Modifier.border(1.dp, colors.line.copy(alpha = 0.6f), StudioShapes.round16),
                                        ) {
                                            cord.kasane.ui.components.MixingArtwork(track.thumbnailUri, state.liveTransition, Modifier.size(artSize), StudioShapes.round16, minPixels = 800)
                                        }
                                    }
                                    NowPlayingControlDeck(
                                        track = track,
                                        state = state,
                                        controls = controls,
                                        actions = actions,
                                        onCloseAndOpen = { item -> onClose(); actions.open(item) },
                                        compactVertical = compactVert,
                                        modifier = Modifier.width(deckWidth),
                                    )
                                }
                            }
                        }

                        if (centerLyrics && stageLyrics != null) {
                            Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 16.dp)) {
                                stageLyrics { onToggleLyrics() }
                            }
                        }
                        // Inline side-by-side Queue/Lyrics ONLY on ≥840 dp windows
                        AnimatedVisibility(
                            visible = activePane != null && !overlayPane,
                            enter = expandHorizontally(cord.kasane.ui.theme.KasaneMotion.spatialDefault(), expandFrom = Alignment.Start) + fadeIn(cord.kasane.ui.theme.KasaneMotion.effectsDefault()),
                            exit = shrinkHorizontally(cord.kasane.ui.theme.KasaneMotion.spatialDefault(), shrinkTowards = Alignment.Start) + fadeOut(cord.kasane.ui.theme.KasaneMotion.effectsDefault()),
                        ) {
                            Row(Modifier.fillMaxHeight()) {
                                Spacer(Modifier.width(20.dp))
                                Box(Modifier
                                        .width(sidePaneWidth)
                                        .fillMaxHeight()
                                        .border(1.dp, colors.line, StudioShapes.round16)
                                        .clip(StudioShapes.round16).studioSurface(colors.raised, StudioShapes.round16), propagateMinConstraints = true) {
                                    paneContent()
                                }
                            }
                        }
                    }

                    // Bounded full-stage overlay drawer on <840 dp windows (prevents negative-width crashes!)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = activePane != null && overlayPane,
                        enter = fadeIn(cord.kasane.ui.theme.KasaneMotion.effectsDefault()),
                        exit = fadeOut(cord.kasane.ui.theme.KasaneMotion.effectsDefault()),
                    ) {
                        Box(Modifier
                                .fillMaxSize()
                                .border(1.dp, colors.line, StudioShapes.round16)
                                .clip(StudioShapes.round16).studioSurface(colors.raised, StudioShapes.round16), propagateMinConstraints = true) {
                            paneContent()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NowPlayingPaneToggle(
    active: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String?,
    contentDescription: String,
    onClick: () -> Unit,
) {
    if (label == null) {
        StudioIconButton(
            icon,
            contentDescription,
            onClick,
            modifier = Modifier.size(36.dp),
            toggled = active,
            glyph = if (active) 19.dp else 24.dp,
            tint = if (active) Studio.colors.inkPrimary else Studio.colors.inkSecondary,
        )
    } else {
        StudioButton(
            label,
            onClick,
            kind = if (active) StudioButtonKind.Paper else StudioButtonKind.Quiet,
            icon = icon,
            height = 36.dp,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun NowPlayingControlDeck(
    track: Track,
    state: PlayerState,
    controls: PlayerControls,
    actions: Actions,
    onCloseAndOpen: (cord.kasane.music.model.CatalogItem) -> Unit,
    compactVertical: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = Studio.colors
    val links = actions.linksFor(track.id)
    val currentMood = remember(track.id, actions) { actions.trackMood(track.id) }

    var npPreMute by remember { mutableFloatStateOf(0.8f) }
    var npVolDrag by remember { mutableStateOf<Float?>(null) }
    var npVolWheel by remember { mutableStateOf<Float?>(null) }
    val sendNpVol = rememberCoalesced<Float>(80) { controls.setVolume(it) }
    LaunchedEffect(state.volume) {
        npVolWheel?.let { if (kotlin.math.abs(state.volume - it) < 0.02f) npVolWheel = null }
    }
    val npVol = npVolDrag ?: npVolWheel ?: state.volume

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compactVertical) 8.dp else 18.dp),
    ) {
        TrackMenu(track, actions) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(if (compactVertical) 2.dp else 6.dp),
                ) {
                    if (currentMood != null && !compactVertical) {
                        TrackMoodTag(currentMood)
                    }
                    StudioText(
                        track.title,
                        style = if (compactVertical) Studio.type.h2.copy(fontWeight = FontWeight.Bold)
                        else Studio.type.hero,
                        color = colors.inkPrimary,
                        maxLines = if (compactVertical) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val albumName = links?.album?.title?.takeIf(String::isNotBlank) ?: track.album
                    val linkedArtist = links?.artist?.title?.takeIf(String::isNotBlank)
                    val artistName = if (track.artist.isBlank() || track.artist.equals(albumName, ignoreCase = true))
                        linkedArtist.orEmpty() else track.artist
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (track.isExplicit) cord.kasane.studio.brand.StudioExplicitBadge()
                        TrackByline(
                            artist = artistName,
                            album = albumName?.takeIf { artistName.isNotBlank() },
                            links = links,
                            style = if (compactVertical) Studio.type.body else Studio.type.title,
                            onOpen = onCloseAndOpen,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LikeButton(track, actions)
                    var menuOpen by remember { mutableStateOf(false) }
                    LaunchedEffect(menuOpen) { if (menuOpen) actions.loadLinks(track) }
                    Box {
                        StudioIconButton(KasaneIcons.MoreVert, "More options for ${track.title}", { menuOpen = true }, modifier = Modifier.size(40.dp), tint = colors.inkSecondary)
                        TrackDropdownMenu(
                            entries = trackMenuItems(track, actions, includePlay = false),
                            expanded = menuOpen,
                            onDismiss = { menuOpen = false },
                        )
                    }
                }
            }
        }

        state.error?.let {
            Box(Modifier.fillMaxWidth().studioSurface(colors.error.copy(alpha = 0.16f).copy(alpha = 0.45f), StudioShapes.round8), propagateMinConstraints = true) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StudioText(
                        "Can't play this song.",
                        color = colors.error,
                        style = Studio.type.body,
                        modifier = Modifier.weight(1f),
                    )
                    StudioButton("Retry", { controls.playIndex(state.index) }, kind = StudioButtonKind.Quiet)
                }
            }
        }

        SeekBar(
            state = state,
            controls = controls,
            compact = false,
            modifier = Modifier.fillMaxWidth(),
        )

        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TransportButtons(
                state = state,
                controls = controls,
                playSize = if (compactVertical) 46.dp else 72.dp,
                large = !compactVertical,
            )
        }

        Box(Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = 280.dp)
                .fillMaxWidth()
                .onPointerEvent(PointerEventType.Scroll) { event ->
                    val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                    if (delta != 0f) {
                        val next = ((npVolWheel ?: state.volume) - delta * 0.05f).coerceIn(0f, 1f)
                        npVolWheel = next
                        sendNpVol(next)
                        event.changes.forEach { it.consume() }
                    }
                }.studioSurface(colors.ground, StudioShapes.round12), propagateMinConstraints = true) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StudioIconButton(when {
                            npVol <= 0.01f -> KasaneIcons.VolumeOff
                            npVol < 0.5f -> KasaneIcons.VolumeDown
                            else -> KasaneIcons.VolumeUp
                        }, if (npVol <= 0.01f) "Unmute" else "Mute", {
                        if (npVol > 0.01f) { npPreMute = npVol; controls.setVolume(0f) }
                        else controls.setVolume(npPreMute.coerceAtLeast(0.2f))
                    }, modifier = Modifier.size(36.dp), tint = colors.inkSecondary)
                KasaneSlider(
                    value = npVol,
                    compact = true,
                    onValueChange = { npVolDrag = it; sendNpVol(it) },
                    onValueChangeFinished = { npVolDrag?.let(controls::setVolume); npVolDrag = null },
                    modifier = Modifier.weight(1f),
                )
                StudioText(
                    "${(npVol * 100f).roundToInt()}%",
                    style = Studio.type.label,
                    color = colors.inkSecondary,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.width(48.dp),
                )
            }
        }
    }
}
