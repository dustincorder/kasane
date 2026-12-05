package cord.kasane.desktop.ui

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
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.outlined.VolumeDown
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
}

@Composable
private fun SeekBar(
    state: PlayerState,
    controls: PlayerControls,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationSec.coerceAtLeast(0.0)
    val textStyle = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium
    val timeWidth = if (compact) 40.dp else 44.dp
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
    ) {
        Text(
            formatTime(dragging?.toDouble() ?: state.positionSec),
            style = textStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.width(timeWidth),
        )
        KasaneSlider(
            value = (dragging ?: state.positionSec.toFloat()).coerceIn(0f, duration.toFloat().coerceAtLeast(0.01f)),
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { controls.seek(it.toDouble()) }; dragging = null },
            valueRange = 0f..duration.toFloat().coerceAtLeast(0.01f),
            enabled = duration > 0,
            compact = compact,
            modifier = Modifier.weight(1f),
        )
        Text(
            formatTime(duration),
            style = textStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Start,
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
            IconButton(onClick = controls::toggleShuffle, modifier = Modifier.size(sideButtonSize)) {
                Icon(
                    Icons.Filled.Shuffle,
                    if (state.shuffle) "Shuffle on" else "Shuffle off",
                    modifier = Modifier.size(sideIconSize),
                    tint = if (state.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(
            onClick = controls::previous,
            enabled = state.current != null,
            modifier = Modifier.size(skipButtonSize),
        ) {
            Icon(Icons.Filled.SkipPrevious, "Previous", modifier = Modifier.size(skipIconSize))
        }
        FilledIconButton(
            onClick = controls::toggle,
            enabled = state.current != null,
            modifier = Modifier.size(playSize),
        ) {
            if (state.isLoading) {
                CircularProgressIndicator(
                    Modifier.size(playSize * 0.48f),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Icon(
                    if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (state.isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(playIconSize),
                )
            }
        }
        IconButton(
            onClick = controls::next,
            enabled = state.canNext,
            modifier = Modifier.size(skipButtonSize),
        ) {
            Icon(Icons.Filled.SkipNext, "Next", modifier = Modifier.size(skipIconSize))
        }
        if (!compact) {
            IconButton(onClick = controls::cycleRepeat, modifier = Modifier.size(sideButtonSize)) {
                Icon(
                    if (state.repeat == RepeatMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                    "Repeat ${state.repeat.name.lowercase()}",
                    modifier = Modifier.size(sideIconSize),
                    tint = if (state.repeat != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compact = maxWidth < 960.dp
                Row(
                    Modifier.fillMaxWidth().height(78.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val track = state.current
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        if (track != null) {
                            Box(Modifier.weight(1f, fill = false)) {
                            // Right-click anywhere on the track block opens the same menu the track
                            // rows use; left-click still expands the full player.
                            TrackMenu(track, actions) {
                            val hover = remember { MutableInteractionSource() }
                            val hovered by hover.collectIsHoveredAsState()
                            // Same rule as the track rows: links resolve on hover and only paint
                            // primary once the destination is real.
                            LaunchedEffect(hovered, track.id) { if (hovered) actions.loadLinks(track) }
                            val links = actions.linksFor(track.id)
                            Row(
                                Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .hoverable(hover)
                                    .clickable(onClick = onExpand)
                                    .padding(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Artwork(track.thumbnailUri, 48.dp, MaterialTheme.shapes.small)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.widthIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val artistLink = links?.artist
                                    val artistHover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                                    val artistHovered by artistHover.collectIsHoveredAsState()
                                    Text(
                                        track.artist,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            textDecoration = if (artistHovered && artistLink != null) androidx.compose.ui.text.style.TextDecoration.Underline else null,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (artistHovered && artistLink != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = if (artistLink != null) Modifier.clip(MaterialTheme.shapes.extraSmall).hoverable(artistHover).pointerHoverIcon(PointerIcon.Hand).clickable { actions.open(artistLink) } else Modifier,
                                    )
                                }
                            }
                            }
                            }
                            LikeButton(track, actions)
                        } else {
                            Text("Nothing playing", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Column(
                        Modifier.weight(if (compact) 2.2f else 1.4f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        TransportButtons(state, controls, playSize = 38.dp, compact = compact)
                        SeekBar(
                            state = state,
                            controls = controls,
                            compact = true,
                            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                        )
                    }

                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (deviceLabel != null && !compact) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.padding(end = 4.dp),
                            ) {
                                Text(
                                    deviceLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 140.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        workChip()
                        if (!compact) automixChip()
                        if (lyricsOpen) {
                            FilledTonalIconButton(onClick = onToggleLyrics, enabled = track != null, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Outlined.Lyrics, "Close lyrics", modifier = Modifier.size(20.dp))
                            }
                        } else {
                            IconButton(onClick = onToggleLyrics, enabled = track != null, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    Icons.Outlined.Lyrics,
                                    "Show lyrics",
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (queueOpen) {
                            FilledTonalIconButton(onClick = onToggleQueue, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.AutoMirrored.Filled.QueueMusic, "Close queue", modifier = Modifier.size(20.dp))
                            }
                        } else {
                            IconButton(onClick = onToggleQueue, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    Icons.AutoMirrored.Filled.QueueMusic,
                                    "Open queue",
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        deviceButton()
                        if (!compact) {
                            var volumeDrag by remember { mutableStateOf<Float?>(null) }
                            // Pending wheel value — the player's state.volume lags behind fast scrolling.
                            var volumeWheel by remember { mutableStateOf<Float?>(null) }
                            // Live during the drag; coalesced so a remote target is not flooded.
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
                                        // Scroll up = louder; one wheel notch steps 5%.
                                        val next = ((volumeWheel ?: state.volume) - delta * 0.05f).coerceIn(0f, 1f)
                                        volumeWheel = next
                                        sendVolume(next)
                                        event.changes.forEach { it.consume() }
                                    }
                                },
                            ) {
                            IconButton(
                                onClick = {
                                    if (currentVol > 0.01f) {
                                        preMuteVolume = currentVol
                                        controls.setVolume(0f)
                                    } else {
                                        controls.setVolume(preMuteVolume.coerceAtLeast(0.2f))
                                    }
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    when {
                                        currentVol <= 0.01f -> Icons.AutoMirrored.Outlined.VolumeOff
                                        currentVol < 0.5f -> Icons.AutoMirrored.Outlined.VolumeDown
                                        else -> Icons.AutoMirrored.Outlined.VolumeUp
                                    },
                                    if (currentVol <= 0.01f) "Unmute" else "Mute",
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            KasaneSlider(
                                value = currentVol,
                                compact = true,
                                onValueChange = { volumeDrag = it; sendVolume(it) },
                                onValueChangeFinished = { volumeDrag?.let(controls::setVolume); volumeDrag = null },
                                modifier = Modifier.width(96.dp),
                            )
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        IconButton(
                            onClick = onExpand,
                            enabled = track != null,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Outlined.OpenInFull,
                                "Expand Now Playing",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (state.error != null && state.current != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Can't play this song.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { controls.playIndex(state.index) }) { Text("Retry") }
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
    IconButton(
        onClick = { actions.toggleLike(track) },
        enabled = !actions.isLikePending(track.id) && state != CloudLikeState.LOADING,
        modifier = Modifier.size(36.dp),
    ) {
        Icon(
            if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            if (liked) "Remove YouTube Music like" else "Like on YouTube Music",
            modifier = Modifier.size(20.dp),
            tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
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
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = if (headerTrailing != null) 8.dp else 16.dp, top = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Queue", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Text(
                if (state.shuffle) "Shuffle on" else "${state.queue.size} tracks",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = if (headerTrailing != null) 4.dp else 0.dp),
            )
            headerTrailing?.invoke()
        }
        if (state.queue.isEmpty()) {
            Text(
                "Nothing is queued. Play a song and Kasane builds a radio from it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            return@Column
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(bottom = 16.dp)) {
            item(key = "h-now") {
                Text(
                    "Now playing",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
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
                            onPlay = {},
                        )
                    }
                }
            }
            item(key = "h-up") {
                Text(
                    if (sections.upNext.isEmpty()) "Up next · nothing yet" else "Up next",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            itemsIndexed(sections.upNext, key = { pos, qi -> "q:${state.queue[qi].id}#$pos" }) { position, queueIndex ->
                val track = state.queue[queueIndex]
                val queueOps = buildList {
                    if (!state.shuffle) {
                        if (position > 0) add(MenuEntry("Move up", icon = Icons.Outlined.ArrowUpward, group = 0) { controls.move(queueIndex, queueIndex - 1) })
                        if (position < sections.upNext.lastIndex) add(MenuEntry("Move down", icon = Icons.Outlined.ArrowDownward, group = 0) { controls.move(queueIndex, queueIndex + 1) })
                    }
                    add(MenuEntry("Remove from queue", icon = Icons.Outlined.RemoveCircleOutline, group = 0) { controls.remove(queueIndex) })
                }
                Box(Modifier.padding(horizontal = 6.dp)) {
                    TrackRow(
                        track,
                        actions,
                        menuExtras = queueOps,
                        showMoodTag = true,
                        autoAdded = track.id in state.autoAddedIds,
                        transitionInfo = state.queueTransitionInfo[track.id],
                        onPlay = { controls.playIndex(queueIndex) },
                    )
                }
            }
            if (sections.played.isNotEmpty()) {
                item(key = "h-played") {
                    Row(
                        Modifier.fillMaxWidth().clickable { showPlayed = !showPlayed }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Played · ${sections.played.size}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        Icon(
                            if (showPlayed) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            if (showPlayed) "Hide played" else "Show played",
                        )
                    }
                }
                if (showPlayed) itemsIndexed(sections.played, key = { pos, qi -> "p:${state.queue[qi].id}#$pos" }) { _, queueIndex ->
                    Box(Modifier.padding(horizontal = 6.dp)) {
                        TrackRow(
                            state.queue[queueIndex],
                            actions,
                            menuExtras = listOf(MenuEntry("Remove from queue", icon = Icons.Outlined.RemoveCircleOutline, group = 0) { controls.remove(queueIndex) }),
                            onPlay = { controls.playIndex(queueIndex) },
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
            IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Close, "Close queue", modifier = Modifier.size(20.dp))
            }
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
    workChip: @Composable () -> Unit = {},
    automixChip: @Composable () -> Unit = {},
    sessionMood: SessionMood? = null,
    onOpenMood: (() -> Unit)? = null,
    onResetMood: (() -> Unit)? = null,
) {
    val track = state.current
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(track?.id) {
        if (track != null) actions.loadLinks(track)
    }

    val activePane: Int? = when {
        lyricsOpen && lyricsContent != null -> 1
        queueOpen -> 0
        else -> null
    }
    var lastPane by remember { mutableStateOf(0) }
    if (activePane != null) lastPane = activePane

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
            scope.launch { dismissOffset.animateTo(0f, spring()) }
        }
    }

    Surface(
        color = colors.background,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = dismissOffset.value
                alpha = (1f - (dismissOffset.value / 560f)).coerceIn(0.35f, 1f)
            },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compactTopBar = maxWidth < 860.dp
            val sidePaneWidth = (maxWidth * 0.31f).coerceIn(320.dp, 408.dp)

            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp)) {
                // Subtle pill handle + top bar (draggable downwards to dismiss)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(dragDismissState, Orientation.Vertical, onDragStopped = onDragStopped),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(bottom = 6.dp)
                            .width(36.dp)
                            .height(4.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(colors.outlineVariant),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Filled.KeyboardArrowDown, "Minimize player")
                        }
                        Text(
                            "Now playing",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (deviceLabel != null) {
                            Surface(
                                color = colors.primaryContainer,
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Text(
                                    deviceLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 180.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        workChip()
                        automixChip()
                        if (sessionMood != null && onOpenMood != null) {
                            SessionMoodChip(
                                session = sessionMood,
                                onClick = onOpenMood,
                                onResetToAuto = onResetMood,
                            )
                        }
                        if (lyricsContent != null) {
                            NowPlayingPaneToggle(
                                active = activePane == 1,
                                icon = Icons.Outlined.Lyrics,
                                label = if (compactTopBar) null else "Lyrics",
                                contentDescription = if (activePane == 1) "Hide lyrics" else "Show lyrics",
                                onClick = onToggleLyrics,
                            )
                        }
                        NowPlayingPaneToggle(
                            active = activePane == 0,
                            icon = Icons.AutoMirrored.Filled.QueueMusic,
                            label = if (compactTopBar) null else "Queue · ${state.queue.size}",
                            contentDescription = if (activePane == 0) "Hide queue" else "Show queue",
                            onClick = onToggleQueue,
                        )
                        deviceButton()
                    }
                }

                Spacer(Modifier.height(12.dp))

                if (track == null) return@Column

                Row(Modifier.weight(1f).fillMaxWidth()) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .draggable(dragDismissState, Orientation.Vertical, onDragStopped = onDragStopped),
                        contentAlignment = Alignment.Center,
                    ) {
                        val stageW = maxWidth
                        val stageH = maxHeight
                        val sideBySide = stageW >= 680.dp && stageH >= 360.dp

                        if (sideBySide) {
                            val artSize = minOf(
                                stageH - 36.dp,
                                stageW * 0.43f,
                            ).coerceIn(248.dp, 436.dp)
                            val deckWidth = (stageW - artSize - 44.dp).coerceIn(310.dp, 472.dp)

                            Row(
                                modifier = Modifier
                                    .widthIn(max = 980.dp)
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally),
                            ) {
                                Box(
                                    Modifier.border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), MaterialTheme.shapes.large),
                                ) {
                                    Artwork(track.thumbnailUri, artSize, MaterialTheme.shapes.large)
                                }
                                NowPlayingControlDeck(
                                    track = track,
                                    state = state,
                                    controls = controls,
                                    actions = actions,
                                    onCloseAndOpen = { item -> onClose(); actions.open(item) },
                                    modifier = Modifier.width(deckWidth),
                                )
                            }
                        } else {
                            val short = stageH < 540.dp
                            val artSize = minOf(
                                (stageH - 270.dp).coerceAtLeast(if (short) 148.dp else 200.dp),
                                stageW - 32.dp,
                            ).coerceAtMost(332.dp)
                            val deckWidth = (stageW - 24.dp).coerceIn(260.dp, 440.dp)

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (short) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                                    .padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
                            ) {
                                Box(
                                    Modifier.border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), MaterialTheme.shapes.large),
                                ) {
                                    Artwork(track.thumbnailUri, artSize, MaterialTheme.shapes.large)
                                }
                                NowPlayingControlDeck(
                                    track = track,
                                    state = state,
                                    controls = controls,
                                    actions = actions,
                                    onCloseAndOpen = { item -> onClose(); actions.open(item) },
                                    modifier = Modifier.width(deckWidth),
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = activePane != null,
                        enter = expandHorizontally(tween(200), expandFrom = Alignment.Start) + fadeIn(tween(170)),
                        exit = shrinkHorizontally(tween(180), shrinkTowards = Alignment.Start) + fadeOut(tween(130)),
                    ) {
                        Row(Modifier.fillMaxHeight()) {
                            Spacer(Modifier.width(20.dp))
                            Surface(
                                color = colors.surfaceContainerLow,
                                shape = MaterialTheme.shapes.large,
                                modifier = Modifier
                                    .width(sidePaneWidth)
                                    .fillMaxHeight()
                                    .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.large)
                                    .clip(MaterialTheme.shapes.large),
                            ) {
                                AnimatedContent(
                                    targetState = lastPane,
                                    transitionSpec = {
                                        fadeIn(tween(130, delayMillis = 60)) togetherWith fadeOut(tween(90))
                                    },
                                    label = "nowPlayingSidePane",
                                ) { pane ->
                                    if (pane == 1 && lyricsContent != null) {
                                        lyricsContent()
                                    } else {
                                        QueuePanel(
                                            state = state,
                                            controls = controls,
                                            actions = actions,
                                            onClose = onToggleQueue,
                                        )
                                    }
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
private fun NowPlayingPaneToggle(
    active: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String?,
    contentDescription: String,
    onClick: () -> Unit,
) {
    if (label == null) {
        if (active) {
            FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
                Icon(icon, contentDescription, modifier = Modifier.size(19.dp))
            }
        } else {
            IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
                Icon(icon, contentDescription, modifier = Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else if (active) {
        FilledTonalButton(
            onClick = onClick,
            shape = MaterialTheme.shapes.small,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.height(36.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.height(36.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
        }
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
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val links = actions.linksFor(track.id)
    val currentMood = remember(track.id) { actions.trackMood(track.id) }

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
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        TrackMenu(track, actions) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (currentMood != null) {
                        TrackMoodTag(currentMood)
                    }
                    Text(
                        track.title,
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val albumName = track.album?.takeIf(String::isNotBlank) ?: links?.album?.title
                    TrackByline(
                        artist = track.artist,
                        album = albumName,
                        links = links,
                        style = MaterialTheme.typography.titleMedium,
                        onOpen = onCloseAndOpen,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LikeButton(track, actions)
                    var menuOpen by remember { mutableStateOf(false) }
                    LaunchedEffect(menuOpen) { if (menuOpen) actions.loadLinks(track) }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                            Icon(
                                Icons.Outlined.MoreVert,
                                "More options for ${track.title}",
                                modifier = Modifier.size(22.dp),
                                tint = colors.onSurfaceVariant,
                            )
                        }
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
            Surface(
                color = colors.errorContainer.copy(alpha = 0.45f),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Can't play this song.",
                        color = colors.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { controls.playIndex(state.index) }) { Text("Retry") }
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
            TransportButtons(state, controls, playSize = 64.dp, large = true)
        }

        Surface(
            color = colors.surfaceContainerLow,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), MaterialTheme.shapes.medium)
                .onPointerEvent(PointerEventType.Scroll) { event ->
                    val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                    if (delta != 0f) {
                        val next = ((npVolWheel ?: state.volume) - delta * 0.05f).coerceIn(0f, 1f)
                        npVolWheel = next
                        sendNpVol(next)
                        event.changes.forEach { it.consume() }
                    }
                },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(
                    onClick = {
                        if (npVol > 0.01f) { npPreMute = npVol; controls.setVolume(0f) }
                        else controls.setVolume(npPreMute.coerceAtLeast(0.2f))
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        when {
                            npVol <= 0.01f -> Icons.AutoMirrored.Outlined.VolumeOff
                            npVol < 0.5f -> Icons.AutoMirrored.Outlined.VolumeDown
                            else -> Icons.AutoMirrored.Outlined.VolumeUp
                        },
                        if (npVol <= 0.01f) "Unmute" else "Mute",
                        modifier = Modifier.size(20.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
                KasaneSlider(
                    value = npVol,
                    compact = true,
                    onValueChange = { npVolDrag = it; sendNpVol(it) },
                    onValueChangeFinished = { npVolDrag?.let(controls::setVolume); npVolDrag = null },
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${(npVol * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(38.dp).padding(end = 4.dp),
                )
            }
        }
    }
}
