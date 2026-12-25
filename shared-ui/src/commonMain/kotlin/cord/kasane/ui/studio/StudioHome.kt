package cord.kasane.ui.studio

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.music.home.HomeSection
import cord.kasane.music.model.CatalogChip
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.Track
import cord.kasane.studio.brand.StudioArt
import cord.kasane.studio.brand.StudioShelfItem
import cord.kasane.studio.brand.StudioState
import cord.kasane.studio.brand.StudioTrackRow
import cord.kasane.studio.components.StudioBanner
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind
import cord.kasane.studio.components.StudioChip
import cord.kasane.studio.components.StudioEmptyState
import cord.kasane.studio.components.StudioIconButton
import cord.kasane.studio.components.StudioPullToRefresh
import cord.kasane.studio.components.StudioSearchField
import cord.kasane.studio.components.StudioSectionHeader
import cord.kasane.studio.components.StudioSkeletonBlock
import cord.kasane.studio.components.carouselScroll
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio
import cord.kasane.ui.components.TrackArtwork
import cord.kasane.ui.components.displaySubtitle
import cord.kasane.ui.components.formatDuration

/** A banner under the header: Offline Only, or a lost connection. */
class StudioHomeNotice(val text: String, val actionLabel: String? = null, val onAction: (() -> Unit)? = null)

/** What Home can ask the host to do. Menus are the host's: it knows its platform surface (sheet or popup). */
class StudioHomeActions(
    val playTrack: (Track) -> Unit,
    val playList: (tracks: List<Track>, index: Int, shuffle: Boolean) -> Unit,
    val open: (CatalogItem) -> Unit,
    val openSearch: () -> Unit,
    val openSaved: () -> Unit,
    val refresh: () -> Unit,
    val openShelf: (title: String, browseId: String) -> Unit,
    /** Wraps a track item with its platform menu. [openMenu] opens it on long press; right-click is the wrapper's own. */
    val trackMenu: @Composable (Track, @Composable (openMenu: () -> Unit) -> Unit) -> Unit,
    val collectionMenu: @Composable (CatalogItem, @Composable (openMenu: () -> Unit) -> Unit) -> Unit,
    val goOnline: (() -> Unit)? = null,
)

/**
 * Studio 2.0 Home (docs/SCREEN_SPEC.md "Home"). One composition for phone, tablet and desktop widths: compact windows get the
 * brand header and a pull-to-refresh; wide windows get the greeting and a refresh button. Section kinds come from the shared
 * [cord.kasane.music.home.HomeComposer]; items are never dropped or reordered here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StudioHomeScreen(
    sections: List<HomeSection>,
    loading: Boolean,
    refreshing: Boolean,
    error: String?,
    offlineOnly: Boolean,
    currentTrackId: String?,
    playingFraction: () -> Float,
    actions: StudioHomeActions,
    chips: List<CatalogChip>,
    selectedChip: String?,
    onChip: (CatalogChip?) -> Unit,
    stateOf: (Track) -> StudioState,
    greeting: String,
    notice: StudioHomeNotice?,
    headerTrailing: @Composable () -> Unit,
    hasMore: Boolean,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 24.dp,
) {
    val c = Studio.colors
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val showMark = !wide && maxWidth >= 360.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.1f
        val pad = if (wide) 24.dp else 20.dp
        val listState = rememberLazyListState()
        var offlineFilter by rememberSaveable { mutableStateOf("") }
        val nearBottom by remember { derivedStateOf { val i = listState.layoutInfo; val last = i.visibleItemsInfo.lastOrNull()?.index ?: 0; i.totalItemsCount > 0 && last >= i.totalItemsCount - 3 } }
        LaunchedEffect(nearBottom, hasMore, loadingMore, sections.size) { if (nearBottom && hasMore && !loadingMore) onLoadMore() }
        StudioPullToRefresh(refreshing, actions.refresh, enabled = !wide && !offlineOnly) {
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = bottomPadding)) {
                item(key = "header") {
                    Row(Modifier.fillMaxWidth().padding(start = pad, end = pad - 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (showMark) {
                            cord.kasane.ui.components.KasaneSpiralMark(Modifier.size(20.dp))
                        }
                        BasicText(if (wide) greeting else "Kasane", Modifier.weight(1f), style = (if (wide) Studio.type.hero else Studio.type.h1).copy(color = c.inkPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        headerTrailing()
                        if (wide && !offlineOnly) StudioIconButton(KasaneIcons.Refresh, "Refresh recommendations", actions.refresh, tint = c.inkSecondary)
                    }
                }
                if (chips.isNotEmpty()) item(key = "chips") {
                    val chipState = rememberLazyListState()
                    LazyRow(Modifier.carouselScroll(chipState), state = chipState, contentPadding = PaddingValues(horizontal = pad, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(chips, key = { it.params }) { chip -> StudioChip(chip.title, selectedChip == chip.params, { onChip(if (selectedChip == chip.params) null else chip) }) }
                    }
                }
                if (notice != null) item(key = "notice") {
                    StudioBanner(notice.text, Modifier.padding(horizontal = pad, vertical = 6.dp), KasaneIcons.CloudOff, notice.actionLabel, notice.onAction)
                }
                when {
                    sections.isEmpty() && loading -> item(key = "skeleton") { HomeSkeleton(pad, wide) }
                    sections.isEmpty() && error != null -> item(key = "error") {
                        Box(Modifier.padding(pad)) { StudioEmptyState(KasaneIcons.CloudOff, "Home couldn't load", error) { StudioButton("Try again", actions.refresh, kind = StudioButtonKind.Paper) } }
                    }
                    sections.isEmpty() && offlineOnly -> item(key = "offline-empty") {
                        Box(Modifier.padding(pad)) {
                            StudioEmptyState(KasaneIcons.CloudOff, "Nothing saved yet", "Save music while online, then listen here without a connection.") {
                                actions.goOnline?.let { StudioButton("Browse music", it, kind = StudioButtonKind.Paper) }
                            }
                        }
                    }
                    sections.isEmpty() -> item(key = "empty") {
                        Box(Modifier.padding(pad)) {
                            StudioEmptyState(KasaneIcons.Search, "Start listening", "Search for something you like. Home fills with your shortcuts, radios and recommendations as you listen.") {
                                StudioButton("Search", actions.openSearch, kind = StudioButtonKind.Paper, icon = KasaneIcons.Search)
                            }
                        }
                    }
                }
                if (sections.isNotEmpty() && error != null) item(key = "stale") {
                    BasicText("Showing saved recommendations. $error", Modifier.padding(horizontal = pad, vertical = 4.dp), style = Studio.type.body.copy(color = c.inkSecondary))
                }
                sections.forEach { section ->
                    if (section is HomeSection.OfflineMusic) offlineMusic(section, offlineFilter, { offlineFilter = it }, currentTrackId, playingFraction, actions, stateOf, pad)
                    else item(key = section.key, contentType = section::class.simpleName) {
                        Column {
                            when (section) {
                                is HomeSection.Grid -> GridSection(section, wide, pad, currentTrackId, playingFraction, actions, stateOf)
                                is HomeSection.SongRows -> SongRowsSection(section, wide, pad, currentTrackId, playingFraction, actions, stateOf)
                                is HomeSection.Mixed -> Shelf(section.title, section.more, pad, actions) {
                                    items(section.items, key = { "${it.kind}:${it.id}" }) { item ->
                                        val track = item.track()
                                        if (track != null) TrackTile(track, if (wide) 168.dp else 148.dp, currentTrackId, playingFraction, actions, stateOf)
                                        else CollectionTile(item, if (wide) 168.dp else 148.dp, actions)
                                    }
                                }
                                is HomeSection.Collections -> Shelf(section.title, section.more, pad, actions) {
                                    items(section.items, key = { "${it.kind}:${it.id}" }) { CollectionTile(it, if (wide) 168.dp else 148.dp, actions) }
                                }
                                is HomeSection.Artists -> Shelf(section.title, section.more, pad, actions) {
                                    items(section.items, key = { it.id }) { item ->
                                        StudioShelfItem(item.title, "", if (wide) 128.dp else 108.dp, { actions.open(item) }, round = true,
                                            onSecondaryClick = null, coverImage = { Cover(item.artwork, 360) })
                                    }
                                }
                                is HomeSection.Videos -> Shelf(section.title, section.more, pad, actions) {
                                    items(section.items, key = { it.id }) { item ->
                                        StudioShelfItem(item.title, item.displaySubtitle, if (wide) 320.dp else 260.dp, { actions.open(item) }, wide = true, explicit = item.isExplicit, coverImage = { Cover(item.artwork, 800) })
                                    }
                                }
                                is HomeSection.OfflineMusic -> Unit
                            }
                        }
                    }
                }
                if (loadingMore) item(key = "more") { Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) { cord.kasane.studio.brand.StudioSpinner(c.inkSecondary, Modifier.size(22.dp)) } }
            }
        }
    }
}

@Composable
private fun Cover(uri: String?, minPixels: Int) = TrackArtwork(uri, Modifier.fillMaxSize(), shape = RectangleShape, minPixels = minPixels)

@Composable
private fun Shelf(title: String, more: String?, pad: Dp, actions: StudioHomeActions, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    Column {
        StudioSectionHeader(title, action = if (more != null) "See all" else null, onAction = more?.let { { actions.openShelf(title, it) } }, pad = pad, carousel = state)
        LazyRow(Modifier.carouselScroll(state), state = state, contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
private fun TrackTile(track: Track, size: Dp, currentTrackId: String?, fraction: () -> Float, actions: StudioHomeActions, stateOf: (Track) -> StudioState) {
    val state = if (track.id == currentTrackId) StudioState.Playing else stateOf(track)
    actions.trackMenu(track) { open ->
        StudioShelfItem(track.title, track.artist, size, { actions.playTrack(track) }, state = state, stateLabel = stateLabel(state),
            explicit = track.isExplicit, onLongPress = open, coverImage = { Cover(track.thumbnailUri, 360) })
    }
}

@Composable
private fun CollectionTile(item: CatalogItem, size: Dp, actions: StudioHomeActions) {
    actions.collectionMenu(item) { open ->
        StudioShelfItem(item.title, item.displaySubtitle, size, { actions.open(item) }, explicit = item.isExplicit, onLongPress = open, coverImage = { Cover(item.artwork, 360) })
    }
}

private fun stateLabel(s: StudioState) = when (s) { StudioState.Playing -> "Playing"; StudioState.Saved -> "Saved on this device"; StudioState.Saving -> "Saving"; StudioState.None -> "" }

@Composable
private fun SongRowsSection(section: HomeSection.SongRows, wide: Boolean, pad: Dp, currentTrackId: String?, fraction: () -> Float, actions: StudioHomeActions, stateOf: (Track) -> StudioState) {
    val state = rememberLazyListState()
    Column {
        StudioSectionHeader(section.title, action = if (section.more != null) "See all" else null, onAction = section.more?.let { { actions.openShelf(section.title, it) } }, pad = pad, carousel = state)
        LazyRow(Modifier.carouselScroll(state), state = state, flingBehavior = rememberSnapFlingBehavior(state), contentPadding = PaddingValues(start = pad - 12.dp, end = pad)) {
            items(section.tracks.chunked(4), key = { column -> column.first().id }) { column ->
                Column(Modifier.width(if (wide) 400.dp else 340.dp)) {
                    column.forEach { track -> HomeTrackRow(track, currentTrackId, fraction, actions, stateOf, pad = 12.dp) }
                }
            }
        }
    }
}

@Composable
private fun HomeTrackRow(track: Track, currentTrackId: String?, fraction: () -> Float, actions: StudioHomeActions, stateOf: (Track) -> StudioState, pad: Dp, height: Dp = 64.dp) {
    val state = if (track.id == currentTrackId) StudioState.Playing else stateOf(track)
    actions.trackMenu(track) { open ->
        StudioTrackRow(
            track.title, track.artist, { actions.playTrack(track) }, state = state, stateLabel = stateLabel(state),
            fraction = if (state == StudioState.Playing) fraction() else 0f, time = if (track.durationSeconds > 0) formatDuration(track.durationSeconds) else "",
            height = height, cover = 48.dp, pad = pad, explicit = track.isExplicit, onLongPress = open, coverImage = { Cover(track.thumbnailUri, 360) },
        )
    }
}

@Composable
private fun GridSection(section: HomeSection.Grid, wide: Boolean, pad: Dp, currentTrackId: String?, fraction: () -> Float, actions: StudioHomeActions, stateOf: (Track) -> StudioState) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = ((maxWidth - pad * 2) / (if (wide) 156.dp else 112.dp)).toInt().coerceAtLeast(3)
        val tile = (maxWidth - pad * 2 - 12.dp * (cols - 1)) / cols
        val pageWidth = maxWidth - pad * 2
        val pages = section.items.chunked(cols * 2)
        val state = rememberLazyListState()
        Column {
            if (section.title.isNotBlank()) StudioSectionHeader(section.title, pad = pad, carousel = state)
            LazyRow(Modifier.carouselScroll(state), state = state, flingBehavior = rememberSnapFlingBehavior(state), contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(pages, key = { "${it.first().kind}:${it.first().id}" }) { page ->
                    Column(Modifier.width(pageWidth), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        page.chunked(cols).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { item ->
                                    val track = item.track()
                                    if (track != null) TrackTile(track, tile, currentTrackId, fraction, actions, stateOf) else CollectionTile(item, tile, actions)
                                }
                            }
                        }
                    }
                }
            }
            if (pages.size > 1) {
                val current by remember { derivedStateOf { state.firstVisibleItemIndex } }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center) {
                    pages.indices.forEach { i -> Box(Modifier.padding(horizontal = 3.dp).size(6.dp).background(if (i == current) Studio.colors.inkPrimary else Studio.colors.line, CircleShape)) }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.offlineMusic(
    section: HomeSection.OfflineMusic, filter: String, onFilter: (String) -> Unit, currentTrackId: String?, fraction: () -> Float,
    actions: StudioHomeActions, stateOf: (Track) -> StudioState, pad: Dp,
) {
    val q = filter.trim()
    val filtered = if (q.isEmpty()) section.tracks else section.tracks.filter {
        it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true) || it.album.orEmpty().contains(q, ignoreCase = true)
    }
    item(key = "offline-header") {
        val cover = section.tracks.firstNotNullOfOrNull { it.thumbnailUri?.takeIf(String::isNotBlank) }
        val totalSec = section.tracks.sumOf { it.durationSeconds }.toLong()
        val duration = if (totalSec <= 0) "" else if (totalSec >= 3600) " · ${totalSec / 3600} hr ${(totalSec % 3600) / 60} min" else " · ${totalSec / 60} min"
        Column(Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StudioArt(112.dp, placeholder = KasaneIcons.CloudOff, image = cover?.let { { Cover(it, 360) } })
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText("Offline music", style = Studio.type.h1.copy(color = Studio.colors.inkPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText("${section.tracks.size} ${if (section.tracks.size == 1) "song" else "songs"}$duration", style = Studio.type.body.copy(color = Studio.colors.inkSecondary), maxLines = 1)
                    Spacer(Modifier.height(4.dp))
                    val target = filtered.ifEmpty { section.tracks }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioButton("Play", { actions.playList(target, 0, false) }, kind = StudioButtonKind.Paper, icon = KasaneIcons.Play)
                        StudioButton("Shuffle", { actions.playList(target, 0, true) }, icon = KasaneIcons.Shuffle)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            StudioSearchField(filter, onFilter, "Filter offline music", clearLabel = "Clear filter")
        }
    }
    if (filtered.isEmpty()) item(key = "offline-filter-empty") {
        Column(Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText("No matching songs", style = Studio.type.titleW.copy(color = Studio.colors.inkPrimary))
            StudioButton("Clear filter", { onFilter("") })
        }
    } else itemsIndexed(filtered, key = { _, t -> "offline:${t.id}" }) { index, track ->
        val state = if (track.id == currentTrackId) StudioState.Playing else stateOf(track)
        actions.trackMenu(track) { open ->
            StudioTrackRow(track.title, track.artist, { actions.playList(filtered, index, false) }, state = state, stateLabel = stateLabel(state),
                fraction = if (state == StudioState.Playing) fraction() else 0f, time = if (track.durationSeconds > 0) formatDuration(track.durationSeconds) else "",
                pad = pad, explicit = track.isExplicit, onLongPress = open, coverImage = { Cover(track.thumbnailUri, 360) })
        }
    }
}

@Composable
private fun HomeSkeleton(pad: Dp, wide: Boolean) {
    Column(Modifier.padding(horizontal = pad).semantics { contentDescription = "Loading Home" }) {
        StudioSkeletonBlock(Modifier.padding(top = 18.dp, bottom = 10.dp).size(140.dp, 22.dp), 6.dp)
        repeat(3) { StudioSkeletonBlock(Modifier.padding(bottom = 8.dp).fillMaxWidth().height(if (wide) 64.dp else 56.dp), 12.dp) }
        StudioSkeletonBlock(Modifier.padding(top = 18.dp, bottom = 10.dp).size(120.dp, 22.dp), 6.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { repeat(2) { StudioSkeletonBlock(Modifier.size(if (wide) 168.dp else 148.dp), 10.dp) } }
    }
}
