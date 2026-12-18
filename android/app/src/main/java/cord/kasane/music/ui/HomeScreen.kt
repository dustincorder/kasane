package cord.kasane.music.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogChip
import cord.kasane.music.model.Track
import cord.kasane.music.profile.SessionMood
import cord.kasane.music.ui.components.*
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.components.SessionMoodChip
import cord.kasane.ui.components.displaySubtitle
import cord.kasane.ui.theme.*

class HomeActions(
    val playTrack: (Track) -> Unit,
    val playList: (List<Track>, Int) -> Unit,
    val startRadio: (Track) -> Unit,
    val open: (CatalogItem) -> Unit,
    val openSearch: () -> Unit,
    val openProfile: () -> Unit,
    val openSaved: () -> Unit,
    val refresh: () -> Unit,
    val openShelf: (title: String, browseId: String) -> Unit = { _, _ -> },
    val goOnline: (() -> Unit)? = null,
)

/**
 * Home is a dashboard of real data: shortcuts from this device's listening history, the YouTube Music feed
 * (Quick picks, mixes, albums, artists, videos) and saved music. Shapes follow the content: song shelves are
 * compact paged rows, collections square covers, artists circles, videos 16:9.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    sections: List<HomeSection>,
    loading: Boolean,
    refreshing: Boolean,
    error: String?,
    offlineOnly: Boolean,
    currentTrackId: String?,
    actions: HomeActions,
    chips: List<CatalogChip> = emptyList(),
    selectedChip: String? = null,
    onChip: (CatalogChip?) -> Unit = {},
    accountAvatar: String? = null,
    sessionMood: SessionMood? = null,
    onOpenMood: (() -> Unit)? = null,
    onResetMood: (() -> Unit)? = null,
    hasMore: Boolean = false,
    loadingMore: Boolean = false,
    onLoadMore: (() -> Unit)? = null,
) {
    val ptrState = rememberPullToRefreshState()
    val listState = rememberLazyListState()
    var offlineFilter by rememberSaveable { mutableStateOf("") }
    val nearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 3
        }
    }
    LaunchedEffect(nearBottom, hasMore, loadingMore, sections.size) {
        if (nearBottom && hasMore && !loadingMore && onLoadMore != null) {
            onLoadMore()
        }
    }
    PullToRefreshBox(isRefreshing = refreshing, state = ptrState, onRefresh = actions.refresh, modifier = Modifier.fillMaxSize(),
        // The app bar and mood chips sit at the top of the list, so the spinner starts below them.
        indicator = {
            androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
                isRefreshing = refreshing, state = ptrState,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 112.dp))
        }) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "header") {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Kasane", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    if (sessionMood != null && onOpenMood != null) {
                        SessionMoodChip(
                            session = sessionMood,
                            onClick = onOpenMood,
                            onResetToAuto = onResetMood,
                        )
                    }
                    Box(Modifier.size(48.dp).clickable(onClickLabel = "Open profile", onClick = actions.openProfile),
                        contentAlignment = Alignment.Center) { AccountAvatar(accountAvatar, 32.dp) }
                }
            }
            if (chips.isNotEmpty()) item(key = "chips") {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(chips, key = { it.params }) { chip ->
                        KasaneChoiceChip(chip.title, selectedChip == chip.params, { onChip(if (selectedChip == chip.params) null else chip) })
                    }
                }
            }
            when {
                sections.isEmpty() && loading -> item(key = "skeleton") { HomeSkeleton() }
                sections.isEmpty() && error != null -> item(key = "error") {
                    HomeMessage("Home couldn't load", error, "Try again", actions.refresh)
                }
                sections.isEmpty() && offlineOnly -> item(key = "offline-empty") {
                    HomeMessage("Nothing saved yet", "Save music while online, then listen here without a connection.", if (actions.goOnline != null) "Browse music" else null, actions.goOnline)
                }
                sections.isEmpty() -> item(key = "empty") {
                    HomeMessage("Start listening", "Search for something you like. Home fills with your shortcuts, radios and recommendations as you listen.", "Search", actions.openSearch, Icons.Default.Search)
                }
            }
            if (sections.isNotEmpty() && error != null) item(key = "stale") {
                Text("Showing saved recommendations. $error", style = MaterialTheme.typography.bodySmallMuted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            }
            sections.forEach { section ->
                if (section is HomeSection.OfflinePlaylist) {
                    val q = offlineFilter.trim()
                    val filtered = if (q.isEmpty()) section.tracks else section.tracks.filter {
                        it.title.contains(q, ignoreCase = true) ||
                            it.artist.contains(q, ignoreCase = true) ||
                            it.album.orEmpty().contains(q, ignoreCase = true)
                    }
                    item(key = "offline-playlist-header") {
                        val coverUri = section.tracks.firstNotNullOfOrNull { it.thumbnailUri?.takeIf(String::isNotBlank) }
                        val totalSec = section.tracks.sumOf { it.durationSeconds }.toLong()
                        val hrs = totalSec / 3600
                        val mins = (totalSec % 3600) / 60
                        val durText = if (totalSec > 0) (if (hrs > 0) " · $hrs hr $mins min" else " · $mins min") else ""
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                if (coverUri != null) {
                                    TrackArtwork(coverUri, Modifier.size(112.dp), shape = MaterialTheme.shapes.large, minPixels = 360)
                                } else {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        shape = MaterialTheme.shapes.large,
                                        modifier = Modifier.size(112.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Outlined.CloudOff, null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Offline music", style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${section.tracks.size} ${if (section.tracks.size == 1) "song" else "songs"}$durText",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    val playTarget = if (filtered.isNotEmpty()) filtered else section.tracks
                                    cord.kasane.ui.components.KasaneConnectedCollectionActions(
                                        onPlay = { actions.playList(playTarget, 0) },
                                        onShuffle = { actions.playList(playTarget.shuffled(), 0) },
                                        radioLabel = null,
                                        radioIcon = null,
                                        onRadio = null,
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = offlineFilter,
                                onValueChange = { offlineFilter = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("Filter offline music") },
                                leadingIcon = { Icon(Icons.Default.Search, null) },
                                trailingIcon = if (offlineFilter.isNotEmpty()) {
                                    { IconButton(onClick = { offlineFilter = "" }) { Icon(Icons.Default.Close, "Clear filter") } }
                                } else null,
                            )
                        }
                    }
                    if (filtered.isEmpty()) {
                        item(key = "offline-filter-empty") {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("No matching songs", style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = { offlineFilter = "" }) { Text("Clear filter") }
                            }
                        }
                    } else {
                        itemsIndexed(filtered, key = { _, t -> "offline:${t.id}" }) { index, track ->
                            TrackRow(track, isPlaying = track.id == currentTrackId, onClick = { actions.playList(filtered, index) })
                        }
                    }
                } else item(key = section.key, contentType = section::class.simpleName) {
                    when (section) {
                        is HomeSection.Grid -> CoverGrid(section, currentTrackId, actions)
                        is HomeSection.SongRows -> SongRows(section, currentTrackId, actions)
                        is HomeSection.RecentTracks -> Shelf(section.title) {
                            items(section.tracks, key = { it.id }) { ArtworkTile(it, 132.dp, currentTrackId == it.id) { actions.playTrack(it) } }
                        }
                        is HomeSection.SavedOffline -> Shelf(section.title, "See all", actions.openSaved) {
                            items(section.tracks, key = { it.id }) { track ->
                                ArtworkTile(track, 132.dp, currentTrackId == track.id) { actions.playList(section.tracks, section.tracks.indexOf(track)) }
                            }
                        }
                        is HomeSection.Mixed -> Shelf(section.title, more = section.more, onMore = { actions.openShelf(section.title, it) }) {
                            items(section.items, key = { "${it.kind}:${it.id}" }) { item ->
                                val track = item.track()
                                if (track != null) ArtworkTile(track, 132.dp, currentTrackId == track.id) { actions.playTrack(track) }
                                else CollectionCard(item, 132.dp) { actions.open(item) }
                            }
                        }
                        is HomeSection.Collections -> Shelf(section.title, more = section.more, onMore = { actions.openShelf(section.title, it) }) {
                            items(section.items, key = { "${it.kind}:${it.id}" }) { CollectionCard(it, 148.dp) { actions.open(it) } }
                        }
                        is HomeSection.Artists -> Shelf(section.title, more = section.more, onMore = { actions.openShelf(section.title, it) }) {
                            items(section.items, key = { it.id }) { ArtistCircle(it) { actions.open(it) } }
                        }
                        is HomeSection.Videos -> Shelf(section.title, more = section.more, onMore = { actions.openShelf(section.title, it) }) {
                            items(section.items, key = { it.id }) { WideCard(it.artwork, it.title, it.subtitle) { actions.open(it) } }
                        }
                        is HomeSection.OfflinePlaylist -> Unit
                    }
                }
            }
            if (loadingMore) {
                item(key = "home-loading-more") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null && onAction != null) OutlinedButton(onClick = onAction, shape = CircleShape, contentPadding = PaddingValues(horizontal = 14.dp),
            modifier = Modifier.height(32.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Text(action, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun Shelf(title: String, action: String? = null, onAction: (() -> Unit)? = null, more: String? = null,
    onMore: ((String) -> Unit)? = null, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Column {
        if (more != null && onMore != null) SectionHeader(title, "See all") { onMore(more) } else SectionHeader(title, action, onAction)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** A cover with its title on a scrim: artwork-led, no buttons on the image. Long-press opens the track menu. */
@Composable
private fun ArtworkTile(track: Track, size: Dp, playing: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val entries = rememberTrackMenuEntries(track, onClick)
    val source = remember { MutableInteractionSource() }
    Box(modifier.size(size)) {
        Box(Modifier.fillMaxSize().pressScale(source).clip(MaterialTheme.shapes.small)
            .trackGestures(entries, "Play ${track.title}", onClick, { menu = true }, source)) {
            TrackArtwork(track.thumbnailUri, Modifier.fillMaxSize().then(if (playing) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small) else Modifier),
                shape = MaterialTheme.shapes.small, minPixels = 360)
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                .padding(start = 8.dp, end = 8.dp, top = 22.dp, bottom = 7.dp)) {
                Text(track.title, style = MaterialTheme.typography.labelLarge, color = Color.White,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        TrackContextMenu(track, menu, { menu = false }, onClick)
    }
}

/** A square cover that opens a collection detail — the grid sibling of [ArtworkTile] for albums and playlists. */
@Composable
private fun CoverTile(item: CatalogItem, size: Dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val entries = rememberCollectionMenuEntries(item)
    val source = remember { MutableInteractionSource() }
    val gestureMod = if (entries.isNotEmpty()) {
        Modifier.trackGestures(entries, "Open ${item.title}", onClick, { menu = true }, source)
    } else {
        Modifier.androidxClickable(source, "Open ${item.title}", onClick)
    }
    Box(modifier.size(size)) {
        Box(Modifier.fillMaxSize().pressScale(source).clip(MaterialTheme.shapes.small).then(gestureMod)) {
            TrackArtwork(item.artwork, Modifier.fillMaxSize(), shape = MaterialTheme.shapes.small, minPixels = 360)
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                .padding(start = 8.dp, end = 8.dp, top = 22.dp, bottom = 7.dp)) {
                Text(item.title, style = MaterialTheme.typography.labelLarge, color = Color.White,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        CollectionContextMenu(item, menu, { menu = false })
    }
}

/** The service's cover grid (two rows per page, paged horizontally); every item keeps its own kind and tap behaviour. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverGrid(section: HomeSection.Grid, currentTrackId: String?, actions: HomeActions) {
    val width = LocalConfiguration.current.screenWidthDp.dp
    val cols = ((width - 32.dp) / 176.dp).toInt().coerceAtLeast(3)
    val tile = (width - 32.dp - 8.dp * (cols - 1)) / cols
    val pages = section.items.chunked(cols * 2)
    val state = rememberLazyListState()
    Column {
        if (section.title.isNotBlank()) SectionHeader(section.title)
        LazyRow(state = state, flingBehavior = rememberSnapFlingBehavior(state), contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages, key = { "${it.first().kind}:${it.first().id}" }) { page ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(width - 32.dp)) {
                    page.chunked(cols).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { item ->
                                val track = item.track()
                                if (track != null) ArtworkTile(track, tile, track.id == currentTrackId) { actions.playTrack(track) }
                                else CoverTile(item, tile) { actions.open(item) }
                            }
                        }
                    }
                }
            }
        }
        if (pages.size > 1) {
            val current by remember { derivedStateOf { state.firstVisibleItemIndex } }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center) {
                pages.indices.forEach { i ->
                    Box(Modifier.padding(horizontal = 3.dp).size(6.dp).background(
                        if (i == current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, CircleShape))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRows(section: HomeSection.SongRows, currentTrackId: String?, actions: HomeActions) {
    val width = LocalConfiguration.current.screenWidthDp.dp
    val state = rememberLazyListState()
    Column {
        if (section.more != null) SectionHeader(section.title, "See all") { actions.openShelf(section.title, section.more) } else SectionHeader(section.title)
        LazyRow(state = state, flingBehavior = rememberSnapFlingBehavior(state), contentPadding = PaddingValues(end = 16.dp)) {
            items(section.tracks.chunked(4), key = { column -> column.first().id }) { column ->
                Column(Modifier.width((width - 40.dp).coerceAtMost(460.dp))) {
                    column.forEach { track ->
                        TrackRow(track, isPlaying = track.id == currentTrackId, onClick = { actions.playTrack(track) }, showLike = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionCard(item: CatalogItem, width: Dp, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val entries = rememberCollectionMenuEntries(item)
    val source = remember { MutableInteractionSource() }
    val gestureMod = if (entries.isNotEmpty()) {
        Modifier.trackGestures(entries, "Open ${item.title}", onClick, { menu = true }, source)
    } else {
        Modifier.androidxClickable(source, "Open ${item.title}", onClick)
    }
    Box {
        Column(Modifier.width(width).pressScale(source).clip(MaterialTheme.shapes.medium).then(gestureMod)) {
            TrackArtwork(item.artwork, Modifier.size(width), shape = MaterialTheme.shapes.medium)
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp))
            Text(item.displaySubtitle, style = MaterialTheme.typography.bodySmallMuted, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp))
        }
        CollectionContextMenu(item, menu, { menu = false })
    }
}

@Composable
private fun ArtistCircle(item: CatalogItem, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Column(Modifier.width(112.dp).pressScale(source).clip(MaterialTheme.shapes.medium).androidxClickable(source, "Open ${item.title}", onClick),
        horizontalAlignment = Alignment.CenterHorizontally) {
        TrackArtwork(item.artwork, Modifier.size(104.dp), shape = CircleShape)
        Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
    }
}

/** Large 16:9 card for videos and live stations; sized so the next card peeks in. */
@Composable
private fun WideCard(artwork: String?, title: String, subtitle: String, onClick: () -> Unit) {
    // Phone: nearly full-bleed with the next card peeking in; tablets cap instead of inflating the artwork.
    val width = (LocalConfiguration.current.screenWidthDp.dp - 56.dp).coerceAtMost(480.dp)
    val source = remember { MutableInteractionSource() }
    Column(Modifier.width(width).pressScale(source).clip(MaterialTheme.shapes.medium).androidxClickable(source, "Play $title", onClick)) {
        TrackArtwork(artwork, Modifier.fillMaxWidth().aspectRatio(16f / 9f), shape = MaterialTheme.shapes.medium, minPixels = 800)
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 2.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmallMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp))
    }
}

@Composable
private fun Modifier.androidxClickable(source: MutableInteractionSource, label: String, onClick: () -> Unit): Modifier =
    this.clickable(interactionSource = source, indication = ripple(), onClickLabel = label, onClick = onClick)

@Composable
private fun HomeMessage(
    title: String, body: String, action: String?, onAction: (() -> Unit)?,
    icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Outlined.CloudOff,
) {
    cord.kasane.ui.components.KasaneEmptyState(
        icon = icon, title = title, subtitle = body, actionLabel = action, onAction = onAction,
    )
}

/** Placeholder blocks with the real section geometry, so content does not jump when it arrives. */
@Composable
private fun HomeSkeleton() {
    val block = MaterialTheme.colorScheme.surfaceContainerHigh
    val tile = (LocalConfiguration.current.screenWidthDp.dp - 48.dp) / 3
    Column(Modifier.padding(horizontal = 16.dp).semanticsLoading()) {
        Box(Modifier.padding(top = 22.dp, bottom = 10.dp).size(140.dp, 22.dp).background(block, MaterialTheme.shapes.extraSmall))
        repeat(3) { Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { repeat(3) { Box(Modifier.size(tile).background(block, MaterialTheme.shapes.small)) } } }
        Box(Modifier.padding(top = 18.dp, bottom = 10.dp).size(120.dp, 22.dp).background(block, MaterialTheme.shapes.extraSmall))
        repeat(2) {
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(block, MaterialTheme.shapes.small))
                Column(Modifier.padding(start = 12.dp)) {
                    Box(Modifier.size(180.dp, 14.dp).background(block, MaterialTheme.shapes.extraSmall)); Spacer(Modifier.height(6.dp))
                    Box(Modifier.size(110.dp, 12.dp).background(block, MaterialTheme.shapes.extraSmall))
                }
            }
        }
    }
}

private fun Modifier.semanticsLoading() = this.semantics { contentDescription = "Loading Home" }

private val previewActions = HomeActions({}, { _, _ -> }, {}, {}, {}, {}, {}, {})

private fun pt(i: Int, title: String, artist: String) = Track("t$i", title, artist, durationSeconds = 180.0 + i)

/** Full Home at Pixel 6 Pro size with the real navigation chrome, for visual review. */
@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
fun HomeScreenPreview() {
    KasaneTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Box(Modifier.weight(1f)) {
                    HomeScreen(listOf(
                        HomeSection.SongRows("mix", "Song mixes", (10..17).map { pt(it, "Mix track $it", "Artist $it") }, more = "FEmusic_mixed"),
                        HomeSection.Collections("alb", "Albums for you", (1..4).map { CatalogItem("m$it", CatalogKind.ALBUM, "Album $it", "Artist $it") }, more = "x"),
                        HomeSection.Videos("live", "Listen together", (1..3).map { CatalogItem("v$it", CatalogKind.VIDEO, "STUDY WITH MIKU STATION", "Hatsune Miku") }),
                    ), loading = false, refreshing = false, error = null, offlineOnly = false, currentTrackId = "t2", actions = previewActions,
                        chips = listOf("Energize", "Focus", "Happy", "Relax", "Romance").map { CatalogChip(it, it) }, selectedChip = null)
                }
                NavigationBar { listOf("Home", "Search", "Library").forEachIndexed { i, l -> NavigationBarItem(i == 0, {}, { Icon(Icons.Default.Search, null) }, label = { Text(l) }) } }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 700)
@Composable
fun HomeLoadingPreview() {
    KasaneTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            HomeScreen(emptyList(), loading = true, refreshing = false, error = null, offlineOnly = false, currentTrackId = null, actions = previewActions)
        }
    }
}
