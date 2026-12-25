package cord.kasane.ui.screens



import cord.kasane.studio.components.StudioChip
import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cord.kasane.music.automix.AutomixTools
import cord.kasane.music.model.Track
import cord.kasane.music.playback.QueuePolicy
import cord.kasane.music.profile.MoodVector
import cord.kasane.ui.components.MenuEntry
import cord.kasane.ui.components.TrackListItem
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** What the queue screen renders; both platforms project their player into this. */
data class QueueUiState(
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    /** Queue indices in the order they will actually play after the current item (follows shuffle). */
    val upcomingOrder: List<Int> = emptyList(),
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val shuffle: Boolean = false,
    /** Queue indices the Smart Mix engine appended — honest "Auto" marking, entry-level. */
    val autoAddedIndices: Set<Int> = emptySet(),
    /** Per-queue-index transition explainability (BPM, % Match, TransitionTool, autoAdded). */
    val transitionInfo: Map<Int, AutomixTools.QueueTransitionInfo> = emptyMap(),
    /** Radio tuner filter chips (`All`, `Familiar`, `Discover`, ...) for the active radio queue. */
    val radioChips: List<cord.kasane.music.provider.RadioChip> = emptyList(),
)

/**
 * The queue as the player really plays it: the current track, then "Up next" in true play order, then what
 * already played. Reordering is only offered when shuffle is off (with shuffle the order is not the list order);
 * removing and the Move up / Move down menu entries work in every mode, so no action needs a drag gesture.
 */
@OptIn(ExperimentalFoundationApi::class, )
@Composable
fun QueueContent(
    state: QueueUiState,
    onPlayIndex: (Int) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
    trackMood: ((String) -> MoodVector?)? = null,
    headerTrailing: (@Composable () -> Unit)? = null,
    onSelectRadioChip: ((cord.kasane.music.provider.RadioChip) -> Unit)? = null,
) {
    val sections = remember(state.queue.size, state.currentIndex, state.upcomingOrder) {
        QueuePolicy.sections(state.queue.size, state.currentIndex, state.upcomingOrder)
    }
    val reorderable = !state.shuffle
    var upNext by remember(sections.upNext, state.queue.map { it.id }) { mutableStateOf(sections.upNext) }
    var dragStartIndex by remember { mutableStateOf<Int?>(null) }
    var showPlayed by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val playedItemCount = if (sections.played.isNotEmpty()) 1 + (if (showPlayed) sections.played.size else 0) else 0
    val headerCount = playedItemCount + 3
    val currentHeaderCount by rememberUpdatedState(headerCount)
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val f = from.index - currentHeaderCount; val t = to.index - currentHeaderCount
        if (f in upNext.indices && t in upNext.indices) upNext = upNext.toMutableList().apply { add(t, removeAt(f)) }
    }
    val haptics = LocalHapticFeedback.current
    val idsUnique = remember(state.queue) { state.queue.map { it.id }.toSet().size == state.queue.size }
    fun key(prefix: String, queueIndex: Int) = if (idsUnique) prefix + state.queue[queueIndex].id else "$prefix#$queueIndex"
    BoxWithConstraints(modifier.fillMaxWidth()) {
    val compactBadges = maxWidth < 560.dp
    Column(Modifier.fillMaxWidth()) {
        cord.kasane.ui.screens.QueueHeading(state.queue.size, state.shuffle, headerTrailing)
        if (state.radioChips.isNotEmpty() && onSelectRadioChip != null) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                state.radioChips.forEach { chip ->
                    StudioChip(
                        text = chip.label,
                        selected = chip.selected,
                        onClick = { onSelectRadioChip(chip) },
                    )
                }
            }
        }
        if (state.queue.isEmpty()) return@Column
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (sections.played.isNotEmpty()) {
                item(key = "h-played") {
                    Row(Modifier.fillMaxWidth().clickable { showPlayed = !showPlayed }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        StudioText("Played · ${sections.played.size}", style = Studio.type.label, color = Studio.colors.inkSecondary, modifier = Modifier.weight(1f))
                        StudioIcon(if (showPlayed) KasaneIcons.ChevronUp else KasaneIcons.ChevronDown, Studio.colors.inkSecondary, contentDescription = if (showPlayed) "Hide played" else "Show played")
                    }
                }
                if (showPlayed) itemsIndexed(sections.played, key = { _, i -> key("p:", i) }) { _, queueIndex ->
                    TrackListItem(state.queue[queueIndex], onClick = { onPlayIndex(queueIndex) },
                        menu = listOf(MenuEntry("Remove from queue", icon = KasaneIcons.RemoveCircle) { onRemove(queueIndex) }))
                }
            }
            item(key = "h-now") { SectionLabel("Now playing") }
            item(key = "current") {
                val current = state.queue.getOrNull(sections.currentIndex)
                if (current != null) {
                    TrackListItem(
                        current,
                        onClick = { onPlayIndex(sections.currentIndex) },
                        isPlaying = state.isPlaying,
                        isLoading = state.isLoading,
                        mood = trackMood?.invoke(current.id),
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .clip(StudioShapes.round8),
                    )
                }
            }
            item(key = "h-up") { UpNextHeading(upNext.size) }
            itemsIndexed(upNext, key = { _, queueIndex -> key("q:", queueIndex) }) { position, queueIndex ->
                val track = state.queue[queueIndex]
                ReorderableItem(reorderState, key = key("q:", queueIndex)) { dragging ->
                    val menu = buildList {
                        if (reorderable && position > 0) add(MenuEntry("Move up", icon = KasaneIcons.ArrowUp) { onMove(queueIndex, queueIndex - 1) })
                        if (reorderable && position < upNext.lastIndex) add(MenuEntry("Move down", icon = KasaneIcons.ArrowDown) { onMove(queueIndex, queueIndex + 1) })
                        add(MenuEntry("Remove from queue", icon = KasaneIcons.RemoveCircle) { onRemove(queueIndex) })
                    }
                    QueueRemovalSwipe(onRemove = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onRemove(queueIndex)
                    }) {
                        val rowTransition = state.transitionInfo[queueIndex]
                            ?: if (queueIndex in state.autoAddedIndices) AutomixTools.QueueTransitionInfo(autoAdded = true) else null
                        TrackListItem(
                            track,
                            onClick = { onPlayIndex(queueIndex) },
                            menu = menu,
                            mood = trackMood?.invoke(track.id),
                            subtitleExtra = rowTransition?.takeIf { it.hasAnySignal }?.let { info ->
                                {
                                    QueueTransitionBadges(
                                        info = info,
                                        compact = compactBadges,
                                        trackTitle = track.title,
                                        trackArtist = track.artist,
                                    )
                                }
                            },
                            modifier = Modifier
                                .background(if (dragging) Studio.colors.track else Studio.colors.ground)
                                .then(
                                    if (reorderable) Modifier.longPressDraggableHandle(
                                        onDragStarted = { dragStartIndex = queueIndex; haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                                        onDragStopped = {
                                            val start = dragStartIndex; dragStartIndex = null
                                            val now = upNext.indexOf(queueIndex)
                                            if (start != null && now >= 0) {
                                                val target = sections.currentIndex + 1 + now
                                                if (target != start) onMove(start, target)
                                            }
                                        },
                                    ) else Modifier
                                ),
                            trailing = if (reorderable) ({
                                StudioIcon(KasaneIcons.DragHandle, Studio.colors.inkSecondary, modifier = Modifier.size(40.dp).padding(10.dp).draggableHandle(
                                        onDragStarted = { dragStartIndex = queueIndex; haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                                        onDragStopped = {
                                            val start = dragStartIndex; dragStartIndex = null
                                            val now = upNext.indexOf(queueIndex)
                                            if (start != null && now >= 0) {
                                                val target = sections.currentIndex + 1 + now
                                                if (target != start) onMove(start, target)
                                            }
                                        }), contentDescription = "Reorder ${track.title}")
                            }) else null,
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun SectionLabel(text: String) {
    StudioText(text, style = Studio.type.label, color = Studio.colors.inkSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
}

@Composable
private fun QueueRemovalSwipe(onRemove: () -> Unit, content: @Composable () -> Unit) {
    var distance by remember { mutableFloatStateOf(0f) }
    var rowWidth by remember { mutableFloatStateOf(0f) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dragState = rememberDraggableState { delta ->
        distance = (distance + delta).coerceIn(0f, rowWidth)
    }
    Box {
        if (distance > 0f) {
            Box(
                Modifier.matchParentSize().background(Studio.colors.error.copy(alpha = 0.16f)).padding(end = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                StudioText("Remove", style = Studio.type.label, color = Studio.colors.error)
            }
        }
        Box(
            Modifier.onSizeChanged { rowWidth = it.width.toFloat() }
                .graphicsLayer { translationX = if (rtl) distance else -distance }
                .draggable(dragState, Orientation.Horizontal, reverseDirection = !rtl, onDragStopped = {
                    val remove = distance > rowWidth * 0.4f
                    distance = 0f
                    if (remove) onRemove()
                }),
        ) { content() }
    }
}

@Composable
fun UpNextHeading(count: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        StudioText(if (count == 0) "End of queue" else "Up next", Modifier.weight(1f),
            style = Studio.type.label, color = Studio.colors.inkSecondary)
        if (count > 0) StudioText(count.toString(), style = Studio.type.label, color = Studio.colors.inkSecondary)
    }
}

@Composable
fun QueueHeading(count: Int, shuffle: Boolean, trailing: (@Composable () -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = if (trailing == null) 16.dp else 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StudioText("Queue", Modifier.weight(1f), style = Studio.type.h2)
        if (count > 0) {
            val label = if (count == 1) "1 track" else "$count tracks"
            StudioText(if (shuffle) "$label · Shuffle on" else label,
                style = Studio.type.label, color = Studio.colors.inkSecondary)
        }
        trailing?.invoke()
    }
    if (count == 0) {
        cord.kasane.ui.components.KasaneEmptyState(
            icon = KasaneIcons.QueueMusic,
            title = "Your queue is empty",
            subtitle = "Play a song or add it to the queue from its menu.",
            compact = true,
        )
    }
}
