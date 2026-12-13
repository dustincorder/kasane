package cord.kasane.desktop.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.onPointerEvent
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.Track
import cord.kasane.music.profile.MoodVector
import cord.kasane.music.provider.CloudLikeState
import cord.kasane.music.provider.TrackLinks
import cord.kasane.music.automix.AutomixTools
import cord.kasane.ui.components.LikedSongsArtwork
import cord.kasane.ui.components.TrackMoodTag
import cord.kasane.ui.components.buildCollectionMenuEntries
import cord.kasane.ui.components.displaySubtitle
import cord.kasane.ui.components.isCollectionMenuEligible
import cord.kasane.ui.components.MenuEntry
import cord.kasane.ui.screens.QueueTransitionBadges
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** What a track or catalog entry can do; one implementation routes it to the player or navigation. */
interface Actions {
    fun play(track: Track)
    fun playNext(track: Track)
    fun addToQueue(track: Track)
    fun startRadio(track: Track)
    fun open(item: CatalogItem)
    /** A list in its own order (album, playlist, liked songs); shuffle picks the start. */
    fun playList(tracks: List<Track>, index: Int = 0, shuffle: Boolean = false)
    /** Play a non-track card (playlist/album): resolves its tracks and queues them in order. */
    fun playItem(item: CatalogItem) = open(item)
    /** Shuffle-play a playlist or album. */
    fun shuffleItem(item: CatalogItem) = playItem(item)
    /** Insert a playlist or album's tracks immediately after the playing track. */
    fun playItemNext(item: CatalogItem) {}
    /** Append a playlist or album's tracks to the end of the queue. */
    fun addItemToQueue(item: CatalogItem) {}
    /** Start YouTube Music radio from a playlist or album. */
    fun startItemRadio(item: CatalogItem) {}
    /** Download all tracks of a playlist or album for offline playback. */
    fun saveItemOffline(item: CatalogItem) {}
    /** Copy the canonical YouTube Music share URL of a playlist or album to clipboard. */
    fun shareItem(item: CatalogItem) {}
    /** YouTube Music ratings; false for guests, offline and local tracks — surfaces then hide the actions. */
    val likesEnabled: Boolean
    fun likeState(id: String): CloudLikeState?
    fun isLikePending(id: String): Boolean
    fun toggleLike(track: Track)
    fun toggleDislike(track: Track)
    fun addToPlaylist(track: Track)
    /** Open the synced-lyrics panel for this track. */
    fun lyrics(track: Track)
    fun share(track: Track)
    /** Album/artist destinations already resolved for this track, or null until [loadLinks] fills them in. */
    fun linksFor(id: String): TrackLinks?
    fun loadLinks(track: Track)
    /** Saved/downloading/failed state like Android's OfflineBadge; null when offline save does not apply. */
    fun offlineBadge(track: Track): cord.kasane.desktop.offline.OfflineBadge?
    fun saveOffline(track: Track)
    fun removeOffline(track: Track)
    fun retryOffline(track: Track)
    /** Offline Only refuses every network call — surfaces hide online-only actions (radio, cloud pages). */
    val offlineOnly: Boolean
    /** Analyzed musical mood vector of a track, or null when unanalyzed. */
    fun trackMood(id: String): MoodVector? = null
}

/** Rating labels with Android's TrackMenuPolicy semantics: nothing for guests and local files. */
private fun ratingLabels(enabled: Boolean, track: Track, state: CloudLikeState?): Pair<String?, String?> =
    if (!enabled || track.isLocal || track.sourceProvider != "youtube") null to null else Pair(
        when (state) {
            CloudLikeState.LIKED -> "Remove YouTube Music like"
            CloudLikeState.LOADING -> "Loading YouTube Music rating…"
            CloudLikeState.UNKNOWN, null -> "Like on YouTube Music (status unknown)"
            else -> "Like on YouTube Music"
        },
        if (state == CloudLikeState.DISLIKED) "Remove YouTube Music dislike" else "Dislike on YouTube Music")

private const val MENU_GROUP_QUEUE = 0
private const val MENU_GROUP_PLAYBACK = 1
private const val MENU_GROUP_LIBRARY = 2
private const val MENU_GROUP_NAVIGATE = 3

/** The shared action list for a track: context menu and overflow button render these same entries. */
fun trackMenuItems(
    track: Track,
    actions: Actions,
    includePlay: Boolean = true,
    /** Entries prepended for a specific surface, e.g. queue operations. */
    extraTop: List<MenuEntry> = emptyList(),
): List<MenuEntry> {
    val state = actions.likeState(track.id)
    val pending = actions.isLikePending(track.id)
    val (likeLabel, dislikeLabel) = ratingLabels(actions.likesEnabled, track, state)
    val links = actions.linksFor(track.id)
    val youtube = !track.isLocal && track.sourceProvider == "youtube" && track.id.matches(Regex("[A-Za-z0-9_-]{11}"))
    return buildList {
        addAll(extraTop)
        if (includePlay) add(MenuEntry("Play", icon = Icons.Outlined.PlayArrow, group = MENU_GROUP_PLAYBACK) { actions.play(track) })
        add(MenuEntry("Play next", icon = Icons.Outlined.SkipNext, group = MENU_GROUP_PLAYBACK) { actions.playNext(track) })
        add(MenuEntry("Add to queue", icon = Icons.AutoMirrored.Outlined.QueueMusic, group = MENU_GROUP_PLAYBACK) { actions.addToQueue(track) })
        // Radio pages come from YouTube — unreachable under Offline Only, so the entry is hidden
        // rather than dead (a detected network failure still lets the radio call fail loudly).
        if (youtube && !actions.offlineOnly) add(MenuEntry("Start radio", icon = Icons.Outlined.Radio, group = MENU_GROUP_PLAYBACK) { actions.startRadio(track) })
        likeLabel?.let { label ->
            add(MenuEntry(
                label = label,
                enabled = !pending && state != CloudLikeState.LOADING,
                icon = if (state == CloudLikeState.LIKED) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                group = MENU_GROUP_LIBRARY,
            ) { actions.toggleLike(track) })
        }
        dislikeLabel?.let { label ->
            add(MenuEntry(
                label = label,
                enabled = !pending,
                icon = if (state == CloudLikeState.DISLIKED) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                group = MENU_GROUP_LIBRARY,
            ) { actions.toggleDislike(track) })
        }
        if (youtube && actions.likesEnabled) {
            add(MenuEntry("Add to playlist", icon = Icons.AutoMirrored.Outlined.PlaylistAdd, group = MENU_GROUP_LIBRARY) { actions.addToPlaylist(track) })
        }
        when (actions.offlineBadge(track)) {
            cord.kasane.desktop.offline.OfflineBadge.SAVED ->
                add(MenuEntry("Remove from offline", icon = Icons.Outlined.DownloadDone, group = MENU_GROUP_LIBRARY) { actions.removeOffline(track) })
            cord.kasane.desktop.offline.OfflineBadge.DOWNLOADING, cord.kasane.desktop.offline.OfflineBadge.QUEUED ->
                add(MenuEntry("Cancel download", icon = Icons.Outlined.Close, group = MENU_GROUP_LIBRARY) { actions.removeOffline(track) })
            cord.kasane.desktop.offline.OfflineBadge.FAILED ->
                add(MenuEntry("Retry saving offline", icon = Icons.Outlined.Refresh, group = MENU_GROUP_LIBRARY) { actions.retryOffline(track) })
            else -> if (youtube) add(MenuEntry("Save offline", icon = Icons.Outlined.Download, group = MENU_GROUP_LIBRARY) { actions.saveOffline(track) })
        }
        links?.album?.let { album ->
            add(MenuEntry("Go to album", icon = Icons.Outlined.Album, group = MENU_GROUP_NAVIGATE) { actions.open(album) })
        }
        links?.artist?.let { artist ->
            add(MenuEntry("Go to artist", icon = Icons.Outlined.Person, group = MENU_GROUP_NAVIGATE) { actions.open(artist) })
        }
        add(MenuEntry("Lyrics", icon = Icons.Outlined.Lyrics, group = MENU_GROUP_NAVIGATE) { actions.lyrics(track) })
        if (youtube) {
            add(MenuEntry("Share link", icon = Icons.Outlined.Share, group = MENU_GROUP_NAVIGATE) { actions.share(track) })
        }
    }
}

/**
 * Coalesces rapid calls (slider drags) to at most one per [intervalMs]; the latest value
 * always lands. Used where each call crosses the wire or a heavy backend.
 */
@Composable
fun <T> rememberCoalesced(intervalMs: Long = 80L, block: (T) -> Unit): (T) -> Unit {
    val latestBlock = rememberUpdatedState(block)
    val pending = remember { kotlinx.coroutines.flow.MutableStateFlow<T?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val v = pending.filterNotNull().first()
            if (pending.compareAndSet(v, null)) latestBlock.value(v)
            kotlinx.coroutines.delay(intervalMs)
        }
    }
    return remember { { v: T -> pending.value = v } }
}

/**
 * Viewport-aware popup positioner (SCREEN_SPEC cross-screen contract):
 * - Prefers opening below/right of [anchorBounds];
 * - Flips upward when [popupContentSize] would clip the bottom edge and there is more room above;
 * - Shifts left when [popupContentSize] would clip the right edge;
 * - Strictly clamps final `(x, y)` inside `[marginPx .. windowSize - popupContentSize - marginPx]`
 *   so no menu item ever lands outside the visible window.
 */
internal class SmartMenuPositionProvider(
    private val marginPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
        val rawX = if (anchorBounds.left + popupContentSize.width <= windowSize.width - marginPx) {
            anchorBounds.left
        } else if (anchorBounds.width > 4) {
            anchorBounds.right - popupContentSize.width
        } else {
            anchorBounds.left - popupContentSize.width
        }
        val x = rawX.coerceIn(marginPx, maxX)

        val spaceBelow = windowSize.height - anchorBounds.bottom - marginPx
        val spaceAbove = anchorBounds.top - marginPx
        val maxY = (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
        val rawY = when {
            popupContentSize.height <= spaceBelow -> anchorBounds.bottom + 2
            popupContentSize.height <= spaceAbove -> anchorBounds.top - popupContentSize.height - 2
            spaceAbove > spaceBelow -> anchorBounds.top - popupContentSize.height - 2
            else -> anchorBounds.bottom + 2
        }
        val y = rawY.coerceIn(marginPx, maxY)
        return IntOffset(x, y)
    }
}

/**
 * Unified, solid Material 3 context menu for right-click and overflow triggers across Desktop:
 * - Single opaque `surfaceContainerHigh` card with `1.dp` `outlineVariant` border and subtle
 *   internal group dividers (never split into disconnected floating islands).
 * - Dynamic viewport height cap (`windowHeight - 16.dp`, never a static 520.dp cutoff in tall windows)
 *   paired with [SmartMenuPositionProvider] flip/shift clamping.
 * - When a short tiling window forces internal scrolling, displays both a `VerticalScrollbar` and
 *   top/bottom chevron fade strips so hidden items are unmistakably discoverable.
 */
@Composable
fun TrackDropdownMenu(
    entries: List<MenuEntry>,
    expanded: Boolean,
    onDismiss: () -> Unit,
) {
    if (!expanded || entries.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val marginPx = with(density) { 8.dp.roundToPx() }
    val maxMenuHeight = with(density) {
        val winH = if (containerSize.height > 0) containerSize.height else 768.dp.roundToPx()
        (winH - marginPx * 2).coerceAtLeast(120.dp.roundToPx()).toDp()
    }
    val maxMenuWidth = with(density) {
        val winW = if (containerSize.width > 0) containerSize.width else 1024.dp.roundToPx()
        (winW - marginPx * 2).coerceIn(180.dp.roundToPx(), 308.dp.roundToPx()).toDp()
    }
    val positionProvider = remember(marginPx) { SmartMenuPositionProvider(marginPx) }
    val scrollState = rememberScrollState()

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        androidx.compose.material3.Surface(
            color = colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.medium,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier
                .widthIn(min = minOf(228.dp, maxMenuWidth), max = maxMenuWidth)
                .heightIn(max = maxMenuHeight),
        ) {
            val isScrollable = scrollState.maxValue > 0
            Box {
                Column(
                    modifier = Modifier
                        .verticalScroll(scrollState)
                        .padding(
                            top = 6.dp,
                            bottom = 6.dp,
                            start = 4.dp,
                            end = if (isScrollable) 12.dp else 4.dp,
                        ),
                ) {
                    val groups = entries.groupBy { it.group }.toSortedMap().values.toList()
                    groups.forEachIndexed { groupIdx, group ->
                        if (groupIdx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                color = colors.outlineVariant.copy(alpha = 0.65f),
                            )
                        }
                        group.forEach { item ->
                            val rowHover = remember { MutableInteractionSource() }
                            val hovered by rowHover.collectIsHoveredAsState()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 36.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(
                                        if (hovered && item.enabled) colors.secondaryContainer.copy(alpha = 0.65f)
                                        else Color.Transparent,
                                    )
                                    .hoverable(rowHover)
                                    .clickable(enabled = item.enabled, role = Role.Button) {
                                        onDismiss()
                                        item.action()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (item.icon != null) {
                                    Icon(
                                        imageVector = item.icon!!,
                                        contentDescription = null,
                                        modifier = Modifier.size(19.dp),
                                        tint = if (item.enabled) colors.onSurfaceVariant else colors.onSurface.copy(alpha = 0.38f),
                                    )
                                }
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (item.enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                        }
                    }
                }

                if (isScrollable) {
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(scrollState),
                        style = androidx.compose.foundation.defaultScrollbarStyle().copy(
                            unhoverColor = colors.onSurfaceVariant.copy(alpha = 0.45f),
                            hoverColor = colors.primary.copy(alpha = 0.85f),
                        ),
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(vertical = 6.dp, horizontal = 3.dp)
                            .width(5.dp),
                    )
                    if (scrollState.canScrollBackward) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(20.dp)
                                .background(
                                    androidx.compose.ui.graphics.Brush.verticalGradient(
                                        listOf(colors.surfaceContainerHigh, Color.Transparent),
                                    ),
                                ),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            Icon(
                                Icons.Filled.KeyboardArrowUp,
                                contentDescription = "More items above",
                                modifier = Modifier.size(14.dp),
                                tint = colors.onSurfaceVariant,
                            )
                        }
                    }
                    if (scrollState.canScrollForward) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(20.dp)
                                .background(
                                    androidx.compose.ui.graphics.Brush.verticalGradient(
                                        listOf(Color.Transparent, colors.surfaceContainerHigh),
                                    ),
                                ),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = "Scroll for more items",
                                modifier = Modifier.size(14.dp),
                                tint = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

fun formatTime(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackMenu(
    track: Track,
    actions: Actions,
    extraTop: List<MenuEntry> = emptyList(),
    content: @Composable () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var offset by remember { mutableStateOf(DpOffset.Zero) }
    LaunchedEffect(open, track.id) {
        if (open) actions.loadLinks(track)
    }
    Box(
        Modifier.pointerInput(track.id) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                        val pos = event.changes.first().position
                        event.changes.forEach { it.consume() }
                        offset = DpOffset(pos.x.toDp(), pos.y.toDp())
                        open = true
                    }
                }
            }
        },
    ) {
        content()
        if (open) {
            Box(Modifier.offset(x = offset.x, y = offset.y).size(0.dp)) {
                TrackDropdownMenu(
                    entries = trackMenuItems(track, actions, includePlay = true, extraTop = extraTop),
                    expanded = open,
                    onDismiss = { open = false },
                )
            }
        }
    }
}

/** A song row: click plays, right-click or overflow button opens the unified Material 3 menu. */
@Composable
fun TrackRow(
    track: Track,
    actions: Actions,
    index: Int? = null,
    current: Boolean = false,
    menuExtras: List<MenuEntry> = emptyList(),
    showMoodTag: Boolean = false,
    autoAdded: Boolean = false,
    transitionInfo: AutomixTools.QueueTransitionInfo? = null,
    onPlay: () -> Unit = { actions.play(track) },
) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val colors = MaterialTheme.colorScheme
    TrackMenu(track, actions, menuExtras) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .background(
                    when {
                        current -> colors.secondaryContainer.copy(alpha = 0.65f)
                        hovered -> colors.surfaceContainerHigh
                        else -> Color.Transparent
                    }
                )
                .hoverable(hover)
                .clickable(onClick = onPlay)
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (index != null) {
                Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                    when {
                        current -> Icon(Icons.Filled.GraphicEq, "Playing", Modifier.size(18.dp), tint = colors.primary)
                        hovered -> Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(18.dp), tint = colors.onSurface)
                        else -> Text("${index + 1}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                Artwork(track.thumbnailUri, 44.dp, MaterialTheme.shapes.small)
                if (current && index == null) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(Color.Black.copy(alpha = 0.5f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.GraphicEq, "Playing", tint = colors.primary, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (current) colors.primary else colors.onSurface,
                )
                // Artist/album become page links once the row is hovered and [loadLinks] resolves;
                // at rest they stay neutral onSurfaceVariant, highlighting with underline on hover.
                val links = actions.linksFor(track.id)
                LaunchedEffect(hovered, track.id) { if (hovered) actions.loadLinks(track) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TrackByline(
                        artist = track.artist,
                        album = track.album,
                        links = links,
                        style = MaterialTheme.typography.bodySmall,
                        onOpen = actions::open,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (showMoodTag) {
                        val mood = remember(track.id, actions) { actions.trackMood(track.id) }
                        TrackMoodTag(mood, compact = true, singleLabelWhenCompact = true)
                    }
                }
                val badgeInfo = transitionInfo ?: if (autoAdded) AutomixTools.QueueTransitionInfo(autoAdded = true) else null
                if (badgeInfo != null && badgeInfo.hasAnySignal) {
                    QueueTransitionBadges(
                        info = badgeInfo,
                        compact = true,
                        trackTitle = track.title,
                        trackArtist = track.artist,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            val state = actions.likeState(track.id)
            val liked = state == CloudLikeState.LIKED
            val likesOn = actions.likesEnabled && !track.isLocal && track.sourceProvider == "youtube"
            if (likesOn && (hovered || liked)) {
                IconButton(
                    onClick = { actions.toggleLike(track) },
                    enabled = !actions.isLikePending(track.id),
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        if (liked) "Unlike" else "Like",
                        tint = if (liked) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (track.durationSeconds > 0) {
                Text(
                    formatTime(track.durationSeconds),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(min = 42.dp).padding(horizontal = 4.dp),
                )
            }
            var menuOpen by remember { mutableStateOf(false) }
            LaunchedEffect(menuOpen) { if (menuOpen) actions.loadLinks(track) }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Outlined.MoreVert,
                        "More options for ${track.title}",
                        Modifier.size(18.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
                TrackDropdownMenu(
                    entries = trackMenuItems(track, actions, includePlay = false, extraTop = menuExtras),
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                )
            }
        }
    }
}

@Composable
private fun BylineSegment(name: String, link: CatalogItem?, style: TextStyle, onOpen: (CatalogItem) -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (link == null) {
        Text(name, style = style, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    } else {
        val segHover = remember { MutableInteractionSource() }
        val segHovered by segHover.collectIsHoveredAsState()
        Text(
            name,
            style = style.copy(textDecoration = if (segHovered) TextDecoration.Underline else null),
            color = if (segHovered) colors.primary else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clip(MaterialTheme.shapes.extraSmall)
                .hoverable(segHover)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable { onOpen(link) },
        )
    }
}

@Composable
fun TrackByline(
    artist: String,
    album: String?,
    links: TrackLinks?,
    style: TextStyle,
    onOpen: (CatalogItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cleanArtist = artist.trim()
    val cleanAlbum = album?.trim().orEmpty()
    if (links != null && links.artists.isNotEmpty()) {
        val line = androidx.compose.ui.text.buildAnnotatedString {
            val names = if (links.artists.size > 1) links.artists.joinToString(", ") { it.title } else cleanArtist
            var cursor = 0
            for (item in links.artists) {
                val start = names.indexOf(item.title, cursor, ignoreCase = true)
                if (start < 0) continue
                append(names.substring(cursor, start))
                pushLink(androidx.compose.ui.text.LinkAnnotation.Clickable(item.id) { onOpen(item) })
                cursor = start + item.title.length
                append(names.substring(start, cursor))
                pop()
            }
            append(names.substring(cursor))
            if (cleanAlbum.isNotBlank()) {
                append(" · ")
                val albumLink = links.album
                if (albumLink != null) pushLink(androidx.compose.ui.text.LinkAnnotation.Clickable(albumLink.id) { onOpen(albumLink) })
                append(cleanAlbum)
                if (albumLink != null) pop()
            }
        }
        Text(line, modifier, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    when {
        cleanArtist.isBlank() && cleanAlbum.isBlank() -> Unit
        cleanAlbum.isBlank() -> Box(modifier) { BylineSegment(cleanArtist, links?.artist, style, onOpen) }
        cleanArtist.isBlank() -> Box(modifier) { BylineSegment(cleanAlbum, links?.album, style, onOpen) }
        else -> Layout(
            modifier = modifier,
            content = {
                BylineSegment(cleanArtist, links?.artist, style, onOpen)
                Text(" · ", style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                BylineSegment(cleanAlbum, links?.album, style, onOpen)
            },
        ) { measurables, constraints ->
            val maxW = constraints.maxWidth
            val sep = measurables[1].measure(Constraints(maxWidth = maxW))
            val avail = (maxW - sep.width).coerceAtLeast(0)
            val artIntr = measurables[0].maxIntrinsicWidth(Constraints.Infinity)
            val albIntr = measurables[2].maxIntrinsicWidth(Constraints.Infinity)
            val (artMax, albMax) = when {
                artIntr + albIntr <= avail -> artIntr to albIntr
                artIntr <= avail / 2 -> artIntr to (avail - artIntr)
                albIntr <= avail / 2 -> (avail - albIntr) to albIntr
                else -> (avail / 2) to (avail - avail / 2)
            }
            val artPlace = measurables[0].measure(Constraints(maxWidth = artMax.coerceAtLeast(0)))
            val albPlace = measurables[2].measure(Constraints(maxWidth = albMax.coerceAtLeast(0)))
            val h = maxOf(artPlace.height, sep.height, albPlace.height)
            val w = (artPlace.width + sep.width + albPlace.width).coerceAtMost(maxW)
            layout(w, h) {
                artPlace.placeRelative(0, (h - artPlace.height) / 2)
                sep.placeRelative(artPlace.width, (h - sep.height) / 2)
                albPlace.placeRelative(artPlace.width + sep.width, (h - albPlace.height) / 2)
            }
        }
    }
}

/** Shared menu entries for a playlist or album card/row on Desktop. */
fun collectionMenuItems(item: CatalogItem, actions: Actions): List<MenuEntry> =
    buildCollectionMenuEntries(
        item = item,
        offlineOnly = actions.offlineOnly,
        shareLabel = "Copy link",
        onPlay = { actions.playItem(item) },
        onShuffle = { actions.shuffleItem(item) },
        onPlayNext = { actions.playItemNext(item) },
        onAddToQueue = { actions.addItemToQueue(item) },
        onStartRadio = { actions.startItemRadio(item) },
        onSaveOffline = { actions.saveItemOffline(item) },
        onShare = { actions.shareItem(item) },
    )

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CollectionMenu(
    item: CatalogItem,
    actions: Actions,
    content: @Composable () -> Unit,
) {
    val entries = collectionMenuItems(item, actions)
    if (entries.isEmpty()) {
        content()
        return
    }
    var open by remember { mutableStateOf(false) }
    var offset by remember { mutableStateOf(DpOffset.Zero) }
    Box(
        Modifier.pointerInput(item.kind, item.id, actions.offlineOnly) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                        val pos = event.changes.first().position
                        event.changes.forEach { it.consume() }
                        offset = DpOffset(pos.x.toDp(), pos.y.toDp())
                        open = true
                    }
                }
            }
        },
    ) {
        content()
        if (open) {
            Box(Modifier.offset(x = offset.x, y = offset.y).size(0.dp)) {
                TrackDropdownMenu(
                    entries = entries,
                    expanded = open,
                    onDismiss = { open = false },
                )
            }
        }
    }
}

/** A catalog card for shelves: square for songs/albums/playlists, round for artists. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CatalogCard(item: CatalogItem, actions: Actions, width: Dp = 156.dp, onTrackPlay: (() -> Unit)? = null) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val track = item.track()
    val isArtist = item.kind == CatalogKind.ARTIST
    val collectionEntries = if (track == null && isCollectionMenuEligible(item)) collectionMenuItems(item, actions) else emptyList()
    val body: @Composable () -> Unit = {
        Column(
            Modifier
                .width(width)
                .clip(MaterialTheme.shapes.medium)
                .background(if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)
                .hoverable(hover)
                .clickable { if (track != null) (onTrackPlay ?: { actions.play(track) }).invoke() else actions.open(item) }
                .padding(8.dp),
            horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Box {
                if (item.id == cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID && item.artwork.isNullOrBlank()) {
                    LikedSongsArtwork(Modifier.size(width - 16.dp), MaterialTheme.shapes.medium)
                } else {
                    Artwork(
                        item.artwork,
                        width - 16.dp,
                        if (isArtist) CircleShape else MaterialTheme.shapes.medium,
                    )
                }
                if (hovered && !isArtist) {
                    Box(
                        Modifier.matchParentSize()
                            .clip(if (isArtist) CircleShape else MaterialTheme.shapes.medium)
                            .background(Color.Black.copy(alpha = 0.35f)),
                    )
                    FilledIconButton(
                        onClick = { if (track != null) (onTrackPlay ?: { actions.play(track) }).invoke() else actions.playItem(item) },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(40.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(22.dp))
                    }
                }
                if (track != null || collectionEntries.isNotEmpty()) {
                    var overflowOpen by remember { mutableStateOf(false) }
                    Box(Modifier.align(Alignment.TopEnd).padding(2.dp)) {
                        if (hovered) {
                            IconButton(
                                onClick = { overflowOpen = true },
                                modifier = Modifier.size(30.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                            ) {
                                Icon(Icons.Outlined.MoreVert, "More actions", Modifier.size(18.dp), tint = Color.White)
                            }
                        }
                        TrackDropdownMenu(
                            entries = if (track != null) trackMenuItems(track, actions, includePlay = false) else collectionEntries,
                            expanded = overflowOpen,
                            onDismiss = { overflowOpen = false },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                item.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
            )
            if (item.subtitle.isNotBlank()) {
                Text(
                    item.displaySubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
    when {
        track != null -> TrackMenu(track, actions, content = body)
        collectionEntries.isNotEmpty() -> CollectionMenu(item, actions, content = body)
        else -> body()
    }
}

/**
 * Shared header for desktop horizontal shelves: bold title on the left, optional "See all" pill
 * and `<` / `>` carousel paging buttons on the right (matching YouTube Music desktop ergonomics).
 */
@Composable
fun DesktopShelfHeader(
    title: String,
    listState: LazyListState,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val canBack = listState.canScrollBackward
    val canFwd = listState.canScrollForward
    val showArrows = canBack || canFwd

    fun pageBy(direction: Float) {
        val viewportPx = listState.layoutInfo.viewportSize.width.takeIf { it > 0 } ?: 720
        scope.launch {
            listState.animateScrollBy(
                value = viewportPx * 0.82f * direction,
                animationSpec = cord.kasane.ui.theme.KasaneMotion.spatialDefault(),
            )
        }
    }

    Row(
        modifier.fillMaxWidth().padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            OutlinedButton(
                onClick = onAction,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                border = BorderStroke(1.dp, colors.outlineVariant),
                modifier = Modifier.height(32.dp),
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
            }
        }
        if (showArrows) {
            CarouselStepButton(
                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "Previous items",
                enabled = canBack,
                onClick = { pageBy(-1f) },
            )
            CarouselStepButton(
                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Next items",
                enabled = canFwd,
                onClick = { pageBy(+1f) },
            )
        }
    }
}

@Composable
private fun CarouselStepButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(
                when {
                    !enabled -> Color.Transparent
                    hovered -> colors.surfaceContainerHigh
                    else -> colors.surfaceContainerLow
                }
            )
            .border(
                1.dp,
                if (enabled) colors.outlineVariant else colors.outlineVariant.copy(alpha = 0.38f),
                CircleShape,
            )
            .hoverable(hover)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = if (enabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.35f),
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Touchpad horizontal scroll (`scrollDelta.x`) + `Shift + mouse wheel` (`scrollDelta.y`) for carousels,
 * while letting plain vertical mouse wheel scroll the Home page naturally.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun Modifier.horizontalCarouselScroll(listState: LazyListState): Modifier {
    val scope = rememberCoroutineScope()
    return this.onPointerEvent(PointerEventType.Scroll) { event ->
        val change = event.changes.firstOrNull() ?: return@onPointerEvent
        val horizDelta = when {
            change.scrollDelta.x != 0f -> change.scrollDelta.x
            event.keyboardModifiers.isShiftPressed && change.scrollDelta.y != 0f -> change.scrollDelta.y
            else -> 0f
        }
        if (horizDelta == 0f) return@onPointerEvent
        val canMove = if (horizDelta > 0f) listState.canScrollForward else listState.canScrollBackward
        if (!canMove) return@onPointerEvent
        scope.launch { listState.scroll { scrollBy(horizDelta * 168f) } }
        change.consume()
    }
}

/** [playTracks] makes song cards queue the whole collection in shelf order instead of one track. */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ShelfRow(shelf: CatalogShelf, actions: Actions, onMore: ((String) -> Unit)? = null, playTracks: List<Track>? = null, onShowAll: (() -> Unit)? = null) {
    val listState = rememberLazyListState()
    val more = shelf.moreBrowseId
    val actionLabel = when {
        more != null && onMore != null -> "See all"
        onShowAll != null -> "Show all"
        else -> null
    }
    val actionClick: (() -> Unit)? = when {
        more != null && onMore != null -> ({ onMore(more) })
        onShowAll != null -> onShowAll
        else -> null
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        DesktopShelfHeader(
            title = shelf.title,
            listState = listState,
            actionLabel = actionLabel,
            onAction = actionClick,
        )
        Spacer(Modifier.height(10.dp))
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.horizontalCarouselScroll(listState),
        ) {
            itemsIndexed(shelf.items, key = { _, it -> it.kind.name + it.id }) { index, item ->
                CatalogCard(item, actions, onTrackPlay = playTracks?.let { list -> { actions.playList(list, index) } })
            }
        }
    }
}

@Composable
private fun QuickPickCoverTile(
    item: CatalogItem,
    playing: Boolean,
    actions: Actions,
    onPlayTrack: (() -> Unit)?,
) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val colors = MaterialTheme.colorScheme
    val track = item.track()
    val tileSize = 168.dp
    val shape = MaterialTheme.shapes.medium

    val tileBody: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .size(tileSize)
                .clip(shape)
                .then(
                    if (playing) Modifier.border(2.dp, colors.primary, shape)
                    else Modifier.border(1.dp, colors.outlineVariant.copy(alpha = 0.45f), shape)
                )
                .hoverable(hover)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable { if (onPlayTrack != null) onPlayTrack() else actions.open(item) },
        ) {
            Artwork(item.artwork, tileSize, shape)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.48f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = if (hovered) 0.86f else 0.76f),
                        )
                    ),
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = if (hovered) 48.dp else 10.dp, bottom = 9.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (track == null) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                if (item.subtitle.isNotBlank()) {
                    Text(
                        item.displaySubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.74f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (hovered) {
                FilledIconButton(
                    onClick = { if (onPlayTrack != null) onPlayTrack() else actions.playItem(item) },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(36.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(20.dp))
                }
            }
            val collectionEntries = if (track == null && isCollectionMenuEligible(item)) collectionMenuItems(item, actions) else emptyList()
            if (track != null || collectionEntries.isNotEmpty()) {
                var overflowOpen by remember { mutableStateOf(false) }
                Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                    if (hovered) {
                        IconButton(
                            onClick = { overflowOpen = true },
                            modifier = Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.48f)),
                        ) {
                            Icon(Icons.Outlined.MoreVert, "More actions", Modifier.size(16.dp), tint = Color.White)
                        }
                    }
                    TrackDropdownMenu(
                        entries = if (track != null) trackMenuItems(track, actions, includePlay = false) else collectionEntries,
                        expanded = overflowOpen,
                        onDismiss = { overflowOpen = false },
                    )
                }
            }
        }
    }
    when {
        track != null -> TrackMenu(track, actions, content = tileBody)
        isCollectionMenuEligible(item) -> CollectionMenu(item, actions, content = tileBody)
        else -> tileBody()
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp))

@Composable
fun Message(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(24.dp))

/**
 * The service's cover grid on Home ("Speed dial"): two rows of square artwork tiles with carousel paging. Every item keeps its
 * own kind; a song tile starts that song's radio, a collection tile opens the collection. Content and order are the service's.
 */
@Composable
fun QuickPicksGridSection(
    title: String,
    items: List<CatalogItem>,
    actions: Actions,
    currentId: String?,
    more: String? = null,
    onMore: ((String) -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val rowsPerColumn = if (items.size >= 6) 2 else 1
    val columns = remember(items, rowsPerColumn) { items.chunked(rowsPerColumn) }

    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        if (title.isNotBlank()) {
            DesktopShelfHeader(
                title = title,
                listState = listState,
                actionLabel = if (more != null && onMore != null) "See all" else null,
                onAction = if (more != null && onMore != null) ({ onMore(more) }) else null,
            )
            Spacer(Modifier.height(10.dp))
        }
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.horizontalCarouselScroll(listState),
        ) {
            itemsIndexed(columns, key = { colIdx, col -> "qpcol:$colIdx:${col.first().id}" }) { _, col ->
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    col.forEach { item ->
                        QuickPickCoverTile(
                            item = item,
                            playing = item.track()?.id == currentId && currentId != null,
                            actions = actions,
                            onPlayTrack = item.track()?.let { track -> { actions.play(track) } },
                        )
                    }
                }
            }
        }
    }
}
