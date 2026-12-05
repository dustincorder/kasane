package cord.kasane.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.desktop.DesktopApp
import cord.kasane.desktop.library.groupHistoryByDay
import cord.kasane.music.auth.AccountState
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogPage
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.Track
import cord.kasane.music.profile.SessionMood
import cord.kasane.music.provider.AccountCollection
import cord.kasane.music.provider.CatalogJsonParser
import cord.kasane.music.provider.PlaylistDestination
import cord.kasane.ui.components.KasaneChoiceChip
import cord.kasane.ui.components.KasaneEmptyState
import cord.kasane.ui.components.LikedSongsArtwork
import cord.kasane.ui.components.SessionMoodChip
import cord.kasane.ui.components.displaySubtitle
import cord.kasane.ui.components.MenuEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    /** [offline] marks failures caused by missing connectivity — callers can swap to a local view. */
    data class Failed(val message: String, val offline: Boolean = false) : Load<Nothing>
}

/** True when the failure means "no usable network" (or Offline Only refused the request). */
private fun Throwable.isOfflineFailure(): Boolean {
    var e: Throwable? = this
    while (e != null) {
        if (e is cord.kasane.music.provider.CatalogFailure)
            return e.reason == cord.kasane.music.provider.CatalogFailureReason.NETWORK
        if (e is java.io.IOException) return true
        e = e.cause
    }
    return false
}

/** Runs [block] when [key] or the retry counter changes; failures become a message with Retry. */
@Composable
fun <T> rememberLoad(vararg key: Any?, block: suspend () -> T): Pair<Load<T>, () -> Unit> {
    var attempt by remember { mutableIntStateOf(0) }
    val state by produceState<Load<T>>(Load.Loading, *key, attempt) {
        value = Load.Loading
        value = try { Load.Ready(block()) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            System.err.println("Catalog request failed: ${e::class.simpleName}")
            if (e.isOfflineFailure()) Load.Failed("Couldn't load music. Check your connection and try again.", offline = true)
            else Load.Failed("Couldn't load music. Check your connection and try again.")
        }
    }
    return state to { attempt++ }
}

@Composable
fun <T> LoadContent(load: Load<T>, retry: () -> Unit, content: @Composable (T) -> Unit) = when (load) {
    Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    is Load.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        KasaneEmptyState(
            icon = Icons.Outlined.CloudOff,
            title = if (load.offline) "Connection unavailable" else "Couldn't load music",
            subtitle = load.message,
            actionLabel = "Retry",
            onAction = retry,
        )
    }
    is Load.Ready -> content(load.value)
}

@Composable
fun HomeScreen(
    app: DesktopApp,
    actions: Actions,
    onMore: (String) -> Unit,
    onShowAllSaved: (() -> Unit)? = null,
    onOpenSearch: (() -> Unit)? = null,
    sessionMood: SessionMood? = null,
    onOpenMood: (() -> Unit)? = null,
    onResetMood: (() -> Unit)? = null,
) {
    val history by app.library.history.collectAsState()
    val currentId = app.player.state.collectAsState().value.current?.id
    val accountState by app.account.state.collectAsState()
    val signedIn = accountState is AccountState.SignedIn
    val prefs by app.settings.prefs.collectAsState()
    val offlineRecords by app.offline.records.collectAsState()
    var chip by remember { mutableStateOf<String?>(null) }
    // Saved tracks repoint to locally stored artwork so covers load without a connection.
    val savedTracks = remember(offlineRecords) {
        offlineRecords.filter { it.pinned && it.state == "saved" }.mapNotNull { it.track }
            .map { t -> app.offline.savedArtwork(t.id)?.let { art -> t.copy(thumbnailUri = art) } ?: t }
    }
    val (load, retry) = rememberLoad(chip, signedIn, prefs.offlineOnly) {
        // Offline Only never touches the network (Android parity) — the offline home takes over below.
        if (prefs.offlineOnly) throw cord.kasane.desktop.offline.OfflineModeException()
        chip?.let { app.catalog.homeFiltered(app.account.session(), it) } ?: app.catalog.home(app.account.session())
    }
    val l = load
    if (l is Load.Failed && l.offline) {
        OfflineHome(
            app, actions, currentId, savedTracks, onMore,
            offlineOnly = prefs.offlineOnly, retry = retry, onShowAllSaved = onShowAllSaved,
            sessionMood = sessionMood, onOpenMood = onOpenMood, onResetMood = onResetMood,
        )
        return
    }
    LoadContent(l, retry) { page ->
        var extraShelves by remember(page) { mutableStateOf<List<CatalogShelf>>(emptyList()) }
        var nextContinuation by remember(page) { mutableStateOf(page.continuation) }
        var loadingMore by remember(page) { mutableStateOf(false) }
        val seenTokens = remember(page) { mutableSetOf<String>() }
        var pagesFetched by remember(page) { mutableIntStateOf(0) }
        val listState = rememberLazyListState()

        suspend fun loadNextBatch() {
            val token = nextContinuation ?: return
            if (loadingMore || pagesFetched >= 10 || !seenTokens.add(token)) return
            loadingMore = true
            try {
                val morePage = app.catalog.homeContinuation(app.account.session(), token)
                if (morePage.shelves.isNotEmpty()) {
                    extraShelves = extraShelves + morePage.shelves
                }
                pagesFetched++
                nextContinuation = morePage.continuation?.takeIf { it !in seenTokens && morePage.shelves.isNotEmpty() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                nextContinuation = null
            } finally {
                loadingMore = false
            }
        }

        // YouTube Music's initial FEmusic_home response only carries ~3 shelves + a continuation token.
        // Prefetch the second batch immediately so Home feels rich on arrival, then continue on scroll.
        LaunchedEffect(page) {
            if (page.shelves.size <= 5 && page.continuation != null) {
                loadNextBatch()
            }
        }

        val nearBottom by remember {
            derivedStateOf {
                val info = listState.layoutInfo
                val total = info.totalItemsCount
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                total > 0 && lastVisible >= total - 3
            }
        }
        LaunchedEffect(nearBottom, nextContinuation, extraShelves.size) {
            if (nearBottom && nextContinuation != null && !loadingMore) {
                loadNextBatch()
            }
        }

        val allRemoteShelves = remember(page.shelves, extraShelves) { page.shelves + extraShelves }
        val sections = remember(allRemoteShelves, history, chip, savedTracks) {
            HomeComposer.build(allRemoteShelves, app.library.topPlayed(), app.library.recentTracks(24),
                saved = savedTracks, local = chip == null)
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 28.dp)) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Home", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    if (sessionMood != null && onOpenMood != null) {
                        SessionMoodChip(
                            session = sessionMood,
                            onClick = onOpenMood,
                            onResetToAuto = onResetMood,
                        )
                    }
                    IconButton(onClick = retry) {
                        Icon(Icons.Outlined.Refresh, "Refresh recommendations", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (page.chips.isNotEmpty()) item {
                val chipRowState = rememberLazyListState()
                LazyRow(
                    state = chipRowState,
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalCarouselScroll(chipRowState),
                ) {
                    items(page.chips) { c ->
                        KasaneChoiceChip(
                            label = c.title,
                            selected = chip == c.params,
                            onClick = { chip = if (chip == c.params) null else c.params },
                        )
                    }
                }
            }
            sections.forEach { section ->
                item(key = section.key) { HomeSectionBlock(section, actions, currentId, onMore, onShowAllSaved) }
            }
            if (loadingMore) {
                item(key = "home-loading-more") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
            }
            if (allRemoteShelves.isEmpty() && sections.isEmpty()) {
                item {
                    KasaneEmptyState(
                        icon = Icons.Outlined.LibraryMusic,
                        title = "Start listening",
                        subtitle = "Search for songs, albums, or artists — your picks, radios, and recommendations build up as you listen.",
                        actionLabel = if (onOpenSearch != null) "Search music" else null,
                        onAction = onOpenSearch,
                    )
                }
            }
        }
    }
}

/** One Home block, shared by the online feed and the offline view. */
@Composable
private fun HomeSectionBlock(section: DesktopHomeSection, actions: Actions, currentId: String?, onMore: (String) -> Unit, onShowAllSaved: (() -> Unit)? = null) {
    when (section) {
        is DesktopHomeSection.QuickPicks -> QuickPicksGridSection(section.title, section.items, actions, currentId, section.more, onMore)
        is DesktopHomeSection.Cards -> ShelfRow(CatalogShelf(section.title, section.items, section.more), actions, onMore)
        is DesktopHomeSection.TrackRows -> TrackRowsSection(section.title, section.tracks, actions, currentId, section.more, onMore)
        is DesktopHomeSection.RecentTracks -> TrackShelf(section.title, section.tracks, actions)
        // Downloads is a playlist: any card queues the whole saved collection in shelf order;
        // the shelf is a capped preview — "Show all" opens the full Downloaded screen.
        is DesktopHomeSection.SavedOffline -> TrackShelf(section.title, section.tracks, actions, asPlaylist = true, onShowAll = onShowAllSaved)
        is DesktopHomeSection.RadioSeeds -> RadioSeedsRow(section, actions)
        is DesktopHomeSection.OfflineShelf -> TrackShelf(section.title, section.tracks, actions, asPlaylist = true)
    }
}

/** Cover-card shelf of plain tracks (recent plays, saved music). [asPlaylist] queues the whole
 *  list from the tapped position — Downloads semantics. */
@Composable
private fun TrackShelf(title: String, tracks: List<Track>, actions: Actions, asPlaylist: Boolean = false, onShowAll: (() -> Unit)? = null) {
    ShelfRow(CatalogShelf(title, tracks.map {
        CatalogItem(it.id, CatalogKind.SONG, it.title, it.artist, it.thumbnailUri, it.durationSeconds, it.album)
    }), actions, playTracks = tracks.takeIf { asPlaylist }, onShowAll = onShowAll)
}

/**
 * Home when there is no usable network — or when Offline Only refuses every request: the same
 * local sections Android's offline home shows, plus a way back. The connection is re-checked
 * quietly so the feed returns on its own; Offline Only waits for the setting instead.
 */
@Composable
private fun OfflineHome(
    app: DesktopApp,
    actions: Actions,
    currentId: String?,
    saved: List<Track>,
    onMore: (String) -> Unit,
    offlineOnly: Boolean,
    retry: () -> Unit,
    onShowAllSaved: (() -> Unit)? = null,
    sessionMood: SessionMood? = null,
    onOpenMood: (() -> Unit)? = null,
    onResetMood: (() -> Unit)? = null,
) {
    val history by app.library.history.collectAsState()
    val offlineRecords by app.offline.records.collectAsState()
    val likeStates by app.likes.states.collectAsState()
    if (!offlineOnly) LaunchedEffect(Unit) {
        while (true) { delay(15_000); retry() }
    }
    val sections = remember(history, saved, offlineRecords, likeStates) {
        // Signals merge in one place: plays/skips/recency from history, the day a track was
        // saved from its offline record, likes from the mirrored YouTube Music state.
        val addedAt = offlineRecords.filter { it.pinned && it.state == "saved" }.associate { it.videoId to it.updatedAt }
        val signals = app.library.signals().mapValues { (id, s) ->
            s.copy(addedAt = addedAt[id] ?: 0L,
                liked = likeStates[id] == cord.kasane.music.provider.CloudLikeState.LIKED)
        } + addedAt.filterKeys { it !in app.library.signals() }.mapValues { (id, at) ->
            cord.kasane.music.recommend.TrackSignal(id, addedAt = at,
                liked = likeStates[id] == cord.kasane.music.provider.CloudLikeState.LIKED)
        }
        HomeComposer.build(emptyList(), app.library.topPlayed(), app.library.recentTracks(24),
            saved = saved, offlineOnly = true, signals = signals, now = System.currentTimeMillis())
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 560.dp
        val short = maxHeight < 420.dp
        val hPad = if (compact) 12.dp else 24.dp

        Column(Modifier.fillMaxSize()) {
            // Static pinned top header so scrolling saved tracks never leaves a headless tile
            Row(
                Modifier.fillMaxWidth().padding(start = hPad, end = hPad - 4.dp, top = if (short) 6.dp else 12.dp, bottom = if (short) 4.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Home",
                    style = if (short) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (sessionMood != null && onOpenMood != null) {
                    SessionMoodChip(
                        session = sessionMood,
                        onClick = onOpenMood,
                        onResetToAuto = onResetMood,
                    )
                }
                IconButton(onClick = retry, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Refresh, "Check connection", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = hPad, vertical = 4.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = if (compact) 12.dp else 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.CloudOff, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (offlineOnly) "Offline Only is on — playing saved music."
                                else "You're offline — showing saved music.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (offlineOnly) {
                                TextButton(
                                    onClick = { app.settings.update { it.copy(offlineOnly = false) } },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                ) { Text("Turn off", maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                }
                if (saved.isNotEmpty()) {
                    item(key = "offline-playlist-header") {
                        val coverSize = when {
                            short -> 52.dp
                            compact -> 76.dp
                            else -> 112.dp
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = hPad, vertical = if (short) 8.dp else 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Artwork(saved.firstNotNullOfOrNull { it.thumbnailUri?.takeIf(String::isNotBlank) }, coverSize, MaterialTheme.shapes.medium)
                            Spacer(Modifier.width(if (compact) 12.dp else 18.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Saved for offline",
                                    style = if (short || compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val totalSeconds = saved.sumOf { it.durationSeconds }.toLong()
                                val hours = totalSeconds / 3600
                                val minutes = (totalSeconds % 3600) / 60
                                val durationLabel = if (hours > 0) "$hours hr $minutes min" else "$minutes min"
                                Text(
                                    "${saved.size} tracks • $durationLabel",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                                if (!short) {
                                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { actions.playList(saved) },
                                            shape = MaterialTheme.shapes.small,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                            modifier = Modifier.height(36.dp),
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Play", maxLines = 1, softWrap = false)
                                        }
                                        FilledTonalIconButton(
                                            onClick = { actions.playList(saved, shuffle = true) },
                                            shape = MaterialTheme.shapes.small,
                                            modifier = Modifier.size(36.dp),
                                        ) { Icon(Icons.Filled.Shuffle, "Shuffle", Modifier.size(18.dp)) }
                                    }
                                }
                            }
                            if (short) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = { actions.playList(saved) },
                                        shape = MaterialTheme.shapes.small,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                        modifier = Modifier.height(34.dp),
                                    ) {
                                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Play", maxLines = 1, softWrap = false)
                                    }
                                    FilledTonalIconButton(
                                        onClick = { actions.playList(saved, shuffle = true) },
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier.size(34.dp),
                                    ) { Icon(Icons.Filled.Shuffle, "Shuffle", Modifier.size(16.dp)) }
                                }
                            }
                        }
                    }
                    itemsIndexed(saved, key = { _, t -> "offline-row:" + t.id }) { index, track ->
                        Box(Modifier.padding(horizontal = if (compact) 4.dp else 12.dp)) {
                            TrackRow(track, actions, index = index, current = currentId == track.id, onPlay = { actions.playList(saved, index) })
                        }
                    }
                }
                sections.filter { it.key != "saved" }.forEach { section ->
                    item(key = section.key) { HomeSectionBlock(section, actions, currentId, onMore, onShowAllSaved) }
                }
                if (sections.isEmpty()) {
                    item {
                        KasaneEmptyState(
                            icon = Icons.Outlined.CloudOff,
                            title = "Nothing saved on this computer yet",
                            subtitle = if (offlineOnly) "Turn off Offline Only to browse YouTube Music and save songs for later."
                            else "When you're back online, save songs from any track's menu — they'll play here without a connection.",
                            actionLabel = if (offlineOnly) "Turn off Offline Only" else "Try again",
                            onAction = if (offlineOnly) ({ app.settings.update { it.copy(offlineOnly = false) } }) else retry,
                            compact = short || compact,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Dense song shelf matching YouTube Music desktop ("Song mixes" / "Similar to…"):
 * 4 tracks per vertical column inside a horizontally paged `LazyRow` (3 columns = 12 tracks
 * visible on wide desktops, 2 columns on medium windows) with `<` / `>` header buttons.
 */
@Composable
private fun TrackRowsSection(
    title: String,
    tracks: List<Track>,
    actions: Actions,
    currentId: String?,
    more: String?,
    onMore: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val columns = remember(tracks) { tracks.chunked(4) }

    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        DesktopShelfHeader(
            title = title,
            listState = listState,
            actionLabel = if (more != null) "See all" else null,
            onAction = if (more != null) ({ onMore(more) }) else null,
        )
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val visibleCols = when {
                maxWidth >= 1080.dp && columns.size >= 3 -> 3
                maxWidth >= 680.dp && columns.size >= 2 -> 2
                else -> 1
            }
            val gap = 16.dp
            val horizontalPad = 48.dp
            val colWidth = ((maxWidth - horizontalPad - gap * (visibleCols - 1)) / visibleCols).coerceIn(260.dp, 460.dp)

            LazyRow(
                state = listState,
                contentPadding = PaddingValues(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
                modifier = Modifier.horizontalCarouselScroll(listState),
            ) {
                itemsIndexed(columns, key = { colIdx, col -> "trcol:$colIdx:${col.first().id}" }) { colIdx, col ->
                    Column(Modifier.width(colWidth)) {
                        col.forEachIndexed { rowIdx, t ->
                            val globalIdx = colIdx * 4 + rowIdx
                            TrackRow(
                                track = t,
                                actions = actions,
                                current = currentId == t.id,
                                onPlay = { actions.playList(tracks, globalIdx) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Radio seeds from listening habits; each card starts a fresh YouTube Music radio like on Android. */
@Composable
private fun RadioSeedsRow(section: DesktopHomeSection.RadioSeeds, actions: Actions) {
    val listState = rememberLazyListState()
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        DesktopShelfHeader(title = section.title, listState = listState)
        Spacer(Modifier.height(10.dp))
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.horizontalCarouselScroll(listState),
        ) {
            items(section.seeds, key = { "seed:" + it.id }) { seed ->
                val hover = remember { MutableInteractionSource() }
                val hovered by hover.collectIsHoveredAsState()
                Column(
                    Modifier
                        .width(156.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)
                        .hoverable(hover)
                        .clickable { actions.startRadio(seed) }
                        .padding(8.dp),
                ) {
                    Box {
                        Artwork(seed.thumbnailUri, 140.dp, MaterialTheme.shapes.medium)
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = CircleShape,
                            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).size(30.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Radio, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("${seed.artist} radio", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("From ${seed.title}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val SEARCH_STARTER_QUERIES = listOf(
    "Indie rock",
    "Lo-fi beats",
    "Electronic",
    "J-Pop",
    "Jazz",
    "Classical",
    "Hip-hop",
    "Soundtracks",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    app: DesktopApp,
    actions: Actions,
    focus: FocusRequester,
    query: String = "",
    onQueryChange: ((String) -> Unit)? = null,
    onTyping: (Boolean) -> Unit,
    onOpenSaved: (() -> Unit)? = null,
) {
    var localText by remember { mutableStateOf(query) }
    val text = if (onQueryChange != null) query else localText
    val setText: (String) -> Unit = { next ->
        if (onQueryChange != null) onQueryChange(next) else localText = next
    }
    var submitted by remember { mutableStateOf(text.trim()) }
    var kind by remember { mutableStateOf(CatalogKind.SONG) }
    val current by app.player.state.collectAsState()
    val prefs by app.settings.prefs.collectAsState()
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    DisposableEffect(Unit) { onDispose { onTyping(false) } }
    LaunchedEffect(text) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            submitted = ""
            return@LaunchedEffect
        }
        delay(320)
        submitted = trimmed
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            TextField(
                value = text,
                onValueChange = setText,
                placeholder = {
                    Text(if (prefs.offlineOnly) "Search saved music" else "Search songs, albums, artists, playlists")
                },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = {
                    if (text.isNotEmpty()) {
                        IconButton(onClick = { setText(""); submitted = "" }) {
                            Icon(Icons.Filled.Close, "Clear search", Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitted = text.trim() }),
                modifier = Modifier
                    .widthIn(max = 540.dp)
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .onFocusChanged { onTyping(it.isFocused) },
            )

            if (!prefs.offlineOnly) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CatalogKind.entries.forEach { k ->
                        KasaneChoiceChip(
                            label = k.label,
                            selected = kind == k,
                            onClick = { kind = k },
                        )
                    }
                }
            }
        }

        if (submitted.isBlank()) {
            if (prefs.offlineOnly) {
                EmptyStateBlock(
                    icon = Icons.Outlined.DownloadDone,
                    title = "Search saved music",
                    subtitle = "Offline Only searches through songs saved on this computer.",
                    actionLabel = "Turn off Offline Only",
                    onAction = { app.settings.update { it.copy(offlineOnly = false) } },
                    secondaryActionLabel = if (onOpenSaved != null) "Open saved music" else null,
                    onSecondaryAction = onOpenSaved,
                )
            } else {
                val recentTracks = remember(current.current?.id) { app.library.recentTracks(8) }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                ) {
                    item(key = "starter-chips") {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 8.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
                        ) {
                            Column(
                                Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(40.dp)
                                            .clip(MaterialTheme.shapes.small)
                                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Search,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Column {
                                        Text(
                                            "Explore YouTube Music",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            "Type an artist, song, or album above — or jump into a mood below.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    SEARCH_STARTER_QUERIES.forEach { preset ->
                                        KasaneChoiceChip(
                                            label = preset,
                                            selected = false,
                                            onClick = { setText(preset); submitted = preset },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (recentTracks.isNotEmpty()) {
                        item(key = "recent-header") {
                            Text(
                                "Recently played",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 6.dp),
                            )
                        }
                        itemsIndexed(recentTracks, key = { i, t -> "sr:$i:${t.id}" }) { i, track ->
                            Box(Modifier.padding(horizontal = 12.dp)) {
                                TrackRow(
                                    track,
                                    actions,
                                    current = current.current?.id == track.id,
                                    onPlay = { actions.playList(recentTracks, i) },
                                )
                            }
                        }
                    }
                }
            }
            return@Column
        }

        if (prefs.offlineOnly) {
            val saved = remember(submitted) { app.offline.searchSaved(submitted) }
            if (saved.isEmpty()) {
                EmptyStateBlock(
                    icon = Icons.Outlined.Search,
                    title = "No saved song matches \"$submitted\"",
                    subtitle = "Turn off Offline Only to search the full YouTube Music catalog.",
                    actionLabel = "Clear search",
                    onAction = { setText(""); submitted = "" },
                    secondaryActionLabel = "Turn off Offline Only",
                    onSecondaryAction = { app.settings.update { it.copy(offlineOnly = false) } },
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    itemsIndexed(saved, key = { i, t -> "s:$i:${t.id}" }) { i, track ->
                        TrackRow(track, actions, current = current.current?.id == track.id, onPlay = { actions.playList(saved, i) })
                    }
                }
            }
            return@Column
        }

        var extraItems by remember(submitted, kind) { mutableStateOf<List<CatalogItem>>(emptyList()) }
        var continuation by remember(submitted, kind) { mutableStateOf<String?>(null) }
        var loadingMore by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val (load, retry) = rememberLoad(submitted, kind) { app.catalog.search(submitted, kind, null) }
        LoadContent(load, retry) { page ->
            LaunchedEffect(page.continuation) { continuation = page.continuation }
            val items = (page.shelves.flatMap { it.items } + extraItems).distinctBy { it.kind.name + it.id }
            if (items.isEmpty()) {
                EmptyStateBlock(
                    icon = Icons.Outlined.Search,
                    title = "No results for \"$submitted\"",
                    subtitle = "Check the spelling or switch the category filter above.",
                    actionLabel = "Clear search",
                    onAction = { setText(""); submitted = "" },
                    secondaryActionLabel = if (kind != CatalogKind.SONG) "Search in Songs" else null,
                    onSecondaryAction = if (kind != CatalogKind.SONG) ({ kind = CatalogKind.SONG }) else null,
                )
            } else if (kind in setOf(CatalogKind.ALBUM, CatalogKind.ARTIST, CatalogKind.PLAYLIST) && items.all { it.track() == null }) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 160.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(items, key = { it.kind.name + it.id }) { item ->
                        CatalogCard(item, actions, width = 160.dp)
                    }
                    if (continuation != null) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "more") {
                            LoadMoreButton(loadingMore) {
                                val cont = continuation ?: return@LoadMoreButton
                                loadingMore = true
                                scope.launch {
                                    try {
                                        val next = app.catalog.search(submitted, kind, cont)
                                        extraItems = extraItems + next.shelves.flatMap { it.items }
                                        continuation = next.continuation?.takeUnless { it == cont }
                                    } catch (e: CancellationException) { throw e
                                    } catch (_: Exception) { app.player.notify("Could not load more results.") }
                                    finally { loadingMore = false }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    items(items, key = { it.kind.name + it.id }) { item ->
                        val track = item.track()
                        if (track != null) TrackRow(track, actions, current = current.current?.id == track.id)
                        else CatalogListRow(item, actions)
                    }
                    if (continuation != null) item(key = "more") {
                        LoadMoreButton(loadingMore) {
                            val cont = continuation ?: return@LoadMoreButton
                            loadingMore = true
                            scope.launch {
                                try {
                                    val next = app.catalog.search(submitted, kind, cont)
                                    extraItems = extraItems + next.shelves.flatMap { it.items }
                                    continuation = next.continuation?.takeUnless { it == cont }
                                } catch (e: CancellationException) { throw e
                                } catch (_: Exception) { app.player.notify("Could not load more results.") }
                                finally { loadingMore = false }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadMoreButton(loading: Boolean, onClick: () -> Unit) {
    Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        OutlinedButton(onClick = onClick, enabled = !loading, shape = MaterialTheme.shapes.small) {
            Text(if (loading) "Loading…" else "Load more")
        }
    }
}

@Composable
private fun EmptyStateBlock(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    KasaneEmptyState(
        icon = icon,
        title = title,
        subtitle = subtitle,
        actionLabel = actionLabel,
        onAction = onAction,
        secondaryActionLabel = secondaryActionLabel,
        onSecondaryAction = onSecondaryAction,
    )
}

@Composable
fun CatalogListRow(item: CatalogItem, actions: Actions) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val entries = if (cord.kasane.ui.components.isCollectionMenuEligible(item)) collectionMenuItems(item, actions) else emptyList()
    var menuOpen by remember { mutableStateOf(false) }
    val rowBody: @Composable () -> Unit = {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .background(if (hovered) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                .hoverable(hover)
                .clickable { actions.open(item) }
                .padding(start = 12.dp, end = if (entries.isNotEmpty()) 6.dp else 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.id == cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID && item.artwork.isNullOrBlank()) {
                LikedSongsArtwork(Modifier.size(52.dp), MaterialTheme.shapes.small)
            } else {
                Artwork(item.artwork, 52.dp, if (item.kind == CatalogKind.ARTIST) CircleShape else MaterialTheme.shapes.small)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    item.displaySubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (entries.isNotEmpty()) {
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.MoreVert, "More options for ${item.title}", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TrackDropdownMenu(entries = entries, expanded = menuOpen, onDismiss = { menuOpen = false })
                }
            } else {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (entries.isNotEmpty()) CollectionMenu(item, actions, content = rowBody) else rowBody()
}

@Composable
fun LibraryScreen(
    app: DesktopApp,
    actions: Actions,
    tab: Int,
    onOpenSearch: (() -> Unit)? = null,
    onOpenHome: (() -> Unit)? = null,
    onTab: (Int) -> Unit,
) {
    val usage by app.offline.usage.collectAsState()
    val current by app.player.state.collectAsState()
    val accountState by app.account.state.collectAsState()
    val signedIn = accountState is AccountState.SignedIn
    val selected = if (!signedIn && tab > 1) 0 else tab

    // Liked songs is a pinned system playlist inside Playlists — not a standalone tab.
    val localCount by app.localLibrary.tracks.collectAsState()
    val tabs = buildList {
        add("History")
        add(if (usage.savedCount > 0) "Saved · ${usage.savedCount}" else "Saved")
        if (signedIn) {
            add("Playlists")
            add("Albums")
            add("Artists")
        }
        add(if (localCount.isNotEmpty()) "Local · ${localCount.size}" else "Local")
    }

    Column(Modifier.fillMaxSize()) {
        SectionTitle("Library")
        Box(Modifier.fillMaxWidth()) {
            HorizontalDivider(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            ScrollableTabRow(
                selectedTabIndex = selected.coerceIn(0, tabs.lastIndex),
                edgePadding = 24.dp,
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.primary,
                divider = {},
            ) {
                tabs.forEachIndexed { index, label ->
                    Tab(
                        selected = selected == index,
                        onClick = { onTab(index) },
                        selectedContentColor = MaterialTheme.colorScheme.primary,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        text = { Text(label, maxLines = 1, softWrap = false) },
                    )
                }
            }
        }
        val localTab = if (signedIn) 5 else 2
        when {
            selected == localTab -> LocalFilesTab(app, actions, current.current?.id)
            signedIn && selected >= 2 -> AccountCollectionList(app, actions, AccountCollections[selected - 2], signedIn, current.current?.id, onOpenSearch)
            selected == 0 -> HistoryTab(app, actions, signedIn, current.current?.id, onOpenSearch, onOpenHome)
            else -> DownloadsScreen(app, actions, onOpenSearch = onOpenSearch)
        }
    }
}

/**
 * Imported local music: import buttons (AWT pickers — the platform file dialogs Compose
 * Desktop does not ship), the honest import summary, then the tracks themselves in the
 * usual rows. Playback/analysis/Smart-Mix candidacy wire themselves through the model.
 */
@Composable
private fun LocalFilesTab(app: DesktopApp, actions: Actions, currentId: String?) {
    val tracks by app.localLibrary.tracks.collectAsState()
    var summary by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun report(kind: String, r: cord.kasane.desktop.locallibrary.DesktopLocalLibrary.ImportResult) {
        summary = buildString {
            append("$kind: imported ${r.imported}")
            if (r.skippedUnsupported > 0) append(" · ${r.skippedUnsupported} unsupported")
            if (r.skippedUndecodable > 0) append(" · ${r.skippedUndecodable} unreadable")
        }
    }
    fun pick(mode: String) {
        if (busy) return
        busy = true
        // The AWT dialogs are modal and own their event pump — they must not touch the
        // compose thread; the result lands back here when the user closes the dialog.
        Thread {
            val picked: List<java.io.File> = runCatching {
                when (mode) {
                    "folder" -> {
                        val chooser = javax.swing.JFileChooser().apply {
                            fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
                            dialogTitle = "Import a music folder"
                        }
                        if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION)
                            listOf(chooser.selectedFile) else emptyList()
                    }
                    else -> {
                        val dialog = java.awt.FileDialog(null as? java.awt.Frame,
                            if (mode == "zip") "Import a zip archive" else "Import audio files",
                            java.awt.FileDialog.LOAD)
                        dialog.isMultipleMode = mode == "files"
                        if (mode == "zip") dialog.setFilenameFilter { _, name -> name.lowercase().endsWith(".zip") }
                        dialog.isVisible = true
                        dialog.files?.toList().orEmpty()
                    }
                }
            }.getOrDefault(emptyList())
            if (picked.isNotEmpty()) {
                kotlinx.coroutines.runBlocking {
                    when (mode) {
                        "files" -> report("Files", app.localLibrary.importFiles(picked))
                        "folder" -> report("Folder", app.localLibrary.importFolder(picked.first()))
                        "zip" -> report("Archive", app.localLibrary.importZip(picked.first()))
                    }
                }
            }
            busy = false
        }.start()
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { pick("files") }, enabled = !busy, shape = MaterialTheme.shapes.small) { Text("Files") }
            FilledTonalButton(onClick = { pick("folder") }, enabled = !busy, shape = MaterialTheme.shapes.small) { Text("Folder") }
            FilledTonalButton(onClick = { pick("zip") }, enabled = !busy, shape = MaterialTheme.shapes.small) { Text("Zip archive") }
        }
        summary?.let {
            Text(it, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp))
        }
        when {
            tracks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No local music yet — import files, a folder or a zip archive.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                items(tracks.size, key = { tracks[it].id }) { i ->
                    val t = tracks[i]
                    TrackRow(t, actions, current = currentId == t.id, onPlay = { actions.play(t) })
                }
            }
        }
    }
}

/** The account's own "Liked songs" playlist, pinned first inside Playlists like on Android. */
internal val YtmLikedSongs = CatalogItem(cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID, CatalogKind.PLAYLIST, "Liked songs", "YouTube Music")
/**
 * Listening history: the client's own log is primary and never overwritten — the signed-in
 * YouTube Music feed only supplements it, deduplicated per (track, day) by the shared
 * `mergeHistory` (see its KDoc for the alignment contract). Guests and offline sessions get
 * exactly the local grouping.
 */
@Composable
private fun HistoryTab(
    app: DesktopApp,
    actions: Actions,
    signedIn: Boolean,
    currentId: String?,
    onOpenSearch: (() -> Unit)? = null,
    onOpenHome: (() -> Unit)? = null,
) {
    val local by app.library.history.collectAsState()
    val (load, retry) = rememberLoad(signedIn) {
        if (!signedIn) null else CatalogJsonParser.page(
            app.catalog.request("browse", buildJsonObject { put("browseId", "FEmusic_history") }, app.account.session()),
        )
    }
    val remote = (load as? Load.Ready)?.value
    val merged = remember(local, remote) {
        cord.kasane.music.library.mergeHistory(local, remote?.shelves.orEmpty(),
            { it.playedAt }, { it.track.id }, { it.track.id })
    }
    when {
        merged.isNotEmpty() -> LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            merged.forEach { section ->
                item(key = "day|${section.label}") {
                    Text(
                        section.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
                items(section.entries.size, key = { idx ->
                    val e = section.entries[idx]
                    e.local?.let { "l|${it.kind}|${it.track.id}|$idx" } ?: "r|${e.remote!!.kind}|${e.remote!!.id}|$idx"
                }) { idx ->
                    val entry = section.entries[idx]
                    entry.local?.let { localEntry ->
                        if (localEntry.kind == "mix") MixEntryRow(localEntry.track.thumbnailUri, "Radio · ${localEntry.track.title}", localEntry.track.artist) { actions.startRadio(localEntry.track) }
                        else TrackRow(localEntry.track, actions, current = currentId == localEntry.track.id, onPlay = { actions.play(localEntry.track) })
                    }
                    entry.remote?.let { item ->
                        val track = item.track()
                        when {
                            track != null -> TrackRow(track, actions, current = currentId == track.id, onPlay = { actions.play(track) })
                            cord.kasane.ui.components.isCollectionMenuEligible(item) -> CatalogListRow(item, actions)
                            else -> MixEntryRow(item.artwork, item.title, item.displaySubtitle) { actions.open(item) }
                        }
                    }
                }
            }
        }
        local.isEmpty() -> if (load is Load.Failed) {
            EmptyStateBlock(
                icon = Icons.Outlined.CloudOff,
                title = "Couldn't load history",
                subtitle = load.message,
                actionLabel = "Retry",
                onAction = retry,
            )
        } else {
            EmptyStateBlock(
                icon = Icons.Outlined.History,
                title = "Nothing played yet",
                subtitle = if (signedIn) "Songs, albums, and radio mixes you play appear here grouped by day."
                else "Play something from Home or Search — or sign in to sync your YouTube Music history.",
                actionLabel = if (onOpenSearch != null) "Search music" else null,
                onAction = onOpenSearch,
                secondaryActionLabel = if (!signedIn) "Sign in" else if (onOpenHome != null) "Explore Home" else null,
                onSecondaryAction = if (!signedIn) ({ app.account.signIn(); Unit }) else onOpenHome,
            )
        }
    }
}

/** A non-song history entry (mix, radio seed, playlist): artwork, title and a chevron that relaunches it. */
@Composable
private fun MixEntryRow(artwork: String?, title: String, subtitle: String, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(if (hovered) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .hoverable(hover)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(artwork, 44.dp, MaterialTheme.shapes.small)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val AccountCollections = listOf(AccountCollection.PLAYLISTS, AccountCollection.ALBUMS, AccountCollection.ARTISTS)

/** One YouTube Music account collection rendered as an adaptive artwork grid. */
@Composable
private fun AccountCollectionList(
    app: DesktopApp,
    actions: Actions,
    collection: AccountCollection,
    signedIn: Boolean,
    currentId: String?,
    onOpenSearch: (() -> Unit)? = null,
) {
    val (load, retry) = rememberLoad(collection, signedIn) { app.catalog.collection(collection, null) }
    LoadContent(load, retry) { page ->
        val server = page.shelves.flatMap { it.items }
        val items = if (collection == AccountCollection.PLAYLISTS && server.none { it.kind == CatalogKind.PLAYLIST && it.id == YtmLikedSongs.id })
            listOf(YtmLikedSongs) + server else server
        val tracks = items.mapNotNull { it.track() }
        if (items.isEmpty()) {
            EmptyStateBlock(
                icon = Icons.Outlined.LibraryMusic,
                title = "No saved items in this collection",
                subtitle = "Items you save on YouTube Music appear here.",
                actionLabel = if (onOpenSearch != null) "Search music" else null,
                onAction = onOpenSearch,
            )
        } else if (tracks.size == items.size) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                itemsIndexed(tracks, key = { i, it -> "$i:${it.id}" }) { i, track ->
                    TrackRow(track, actions, index = i, current = currentId == track.id, onPlay = { actions.playList(tracks, i) })
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 160.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items, key = { it.kind.name + it.id }) { item ->
                    CatalogCard(item, actions, width = 160.dp)
                }
            }
        }
    }
}

/** Album, playlist, artist or "more" page, rendered from the shared catalog model. */
@Composable
fun BrowseScreen(app: DesktopApp, item: CatalogItem, actions: Actions, onMore: (String) -> Unit, onOpenSearch: (() -> Unit)? = null) {
    val current by app.player.state.collectAsState()
    val (load, retry) = rememberLoad(item.id) {
        val page = if (item.kind == CatalogKind.PLAYLIST) app.catalog.playlist(item.id, null) else app.catalog.browse(item.id, null)
        // Rows of the system liked-songs playlist are ratings by definition — seed them so
        // hearts render without a per-track lookup.
        if (item.id == YtmLikedSongs.id) app.likes.seedLiked(page.shelves.flatMap { it.items }.mapNotNull { it.track()?.id })
        page
    }
    LoadContent(load, retry) { page -> BrowseContent(app, item, page, actions, current.current?.id, onMore, onOpenSearch) }
}

/**
 * Detail page with responsive 2-pane layout at ≥1020dp content width (≥1100dp window) per SCREEN_SPEC.md §6,
 * plus continuation paging, find-in-page, sorting, and overflow bulk actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrowseContent(
    app: DesktopApp,
    item: CatalogItem,
    firstPage: CatalogPage,
    actions: Actions,
    currentId: String?,
    onMore: (String) -> Unit,
    onOpenSearch: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val artist = item.kind == CatalogKind.ARTIST
    val playlist = item.kind == CatalogKind.PLAYLIST
    var extraPages by remember { mutableStateOf<List<CatalogPage>>(emptyList()) }
    var continuation by remember { mutableStateOf(firstPage.continuation) }
    var loadingMore by remember { mutableStateOf(false) }
    var bulkStatus by remember { mutableStateOf<String?>(null) }
    var findQuery by remember { mutableStateOf("") }
    var findOpen by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf("default") }
    var sortMenu by remember { mutableStateOf(false) }
    var overflowMenu by remember { mutableStateOf(false) }
    var bulkPlaylist by remember { mutableStateOf<List<PlaylistDestination>?>(null) }

    val albumCover = if (item.kind == CatalogKind.ALBUM) firstPage.artwork ?: item.artwork else null
    // The system liked-songs playlist ships no cover — the heart tile stands in wherever a header would show one.
    val likedPlaceholder = item.id == cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID &&
        (firstPage.artwork ?: item.artwork).isNullOrBlank()
    fun collectTracks(pages: List<CatalogPage>): List<Track> = pages
        .flatMap { p -> p.shelves.flatMap { it.items } }
        .mapNotNull { it.track() }
        .distinctBy { it.id }
        .map { t -> if (t.thumbnailUri.isNullOrBlank() && !albumCover.isNullOrBlank()) t.copy(thumbnailUri = albumCover) else t }
    val tracks = remember(firstPage, extraPages, albumCover) { collectTracks(listOf(firstPage) + extraPages) }
    val carousels = firstPage.shelves.filter { s -> s.items.any { it.track() == null } }

    fun loadMore() {
        val cont = continuation ?: return
        if (loadingMore) return
        loadingMore = true
        scope.launch {
            try {
                val next = app.catalog.playlist(item.id, cont)
                if (item.id == YtmLikedSongs.id) app.likes.seedLiked(next.shelves.flatMap { it.items }.mapNotNull { it.track()?.id })
                extraPages = extraPages + next
                continuation = next.continuation?.takeUnless { it == cont }
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { app.player.notify("Could not load more tracks. Check your connection.") }
            finally { loadingMore = false }
        }
    }

    val filterNeedsAll = findQuery.isNotBlank() || (playlist && sortMode != "default")
    LaunchedEffect(filterNeedsAll, continuation) {
        if (filterNeedsAll && continuation != null && !loadingMore) loadMore()
    }
    val displayedTracks = remember(tracks, findQuery, sortMode) {
        var list = tracks
        if (findQuery.isNotBlank()) list = list.filter {
            it.title.contains(findQuery, true) || it.artist.contains(findQuery, true) || it.album.orEmpty().contains(findQuery, true)
        }
        if (playlist) list = when (sortMode) {
            "title" -> list.sortedBy { it.title.lowercase() }
            "artist" -> list.sortedBy { it.artist.lowercase() }
            "album" -> list.sortedBy { it.album.orEmpty().lowercase() }
            else -> list
        }
        list
    }
    fun bulk(verb: String, act: suspend (List<Track>) -> String) {
        scope.launch {
            bulkStatus = "Loading tracks…"
            while (continuation != null) {
                val cont = continuation ?: break
                try {
                    val next = app.catalog.playlist(item.id, cont)
                    extraPages = extraPages + next
                    continuation = next.continuation?.takeUnless { it == cont }
                } catch (e: CancellationException) { throw e
                } catch (_: Exception) { bulkStatus = "Could not load all tracks."; return@launch }
            }
            val all = collectTracks(listOf(firstPage) + extraPages)
            bulkStatus = try { act(all) } catch (e: Exception) { e.message ?: "Could not $verb." }
            bulkStatus?.let { app.player.notify(it) }
            bulkStatus = null
        }
    }

    val radioSeed = firstPage.radioVideoId?.let { id -> Track(id, firstPage.title, firstPage.title) } ?: tracks.firstOrNull()
    val bulkEntries = buildList {
        add(MenuEntry("Add all to queue", icon = Icons.AutoMirrored.Filled.QueueMusic, group = 0) {
            bulk("queue") { all -> all.forEach { actions.addToQueue(it) }; "Added ${all.size} tracks to the queue." }
        })
        add(MenuEntry("Save all offline", icon = Icons.Outlined.Download, group = 1) {
            bulk("save") { all -> val s = app.offline.save(all); "Queued ${s.queued} tracks for offline." }
        })
        if (actions.likesEnabled) {
            add(MenuEntry("Add all to playlist…", icon = Icons.AutoMirrored.Outlined.PlaylistAdd, group = 1) {
                scope.launch {
                    val session = app.account.session() ?: return@launch
                    bulkPlaylist = runCatching {
                        app.catalog.playlistDestinations(session, tracks.firstOrNull()?.id ?: return@launch)
                    }.getOrNull()
                }
            })
        }
    }

    @Composable
    fun HeaderActions(stacked: Boolean) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (stacked) {
                // Full-width Row 1: [Play (weight 1f)] [Shuffle] [Radio/Mix] — zero dead gap on the right.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (tracks.isNotEmpty()) {
                        Button(
                            onClick = { actions.playList(displayedTracks) },
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(40.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Play", maxLines = 1, softWrap = false)
                        }
                        FilledTonalIconButton(
                            onClick = { actions.playList(displayedTracks, shuffle = true) },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.size(40.dp),
                        ) { Icon(Icons.Filled.Shuffle, "Shuffle", Modifier.size(18.dp)) }
                    }
                    if (radioSeed != null) {
                        FilledTonalButton(
                            onClick = { actions.startRadio(radioSeed) },
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = if (tracks.isEmpty()) Modifier.fillMaxWidth().height(40.dp) else Modifier.height(40.dp),
                        ) {
                            Icon(Icons.Outlined.Radio, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (artist) "Mix" else "Radio", maxLines = 1, softWrap = false)
                        }
                    }
                }
                // Full-width Row 2: [Save offline (weight 1f)] [Find] [Sort] [More]
                if (tracks.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { bulk("save") { all -> val s = app.offline.save(all); "Queued ${s.queued} tracks for offline." } },
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(36.dp),
                        ) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save offline", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { findOpen = !findOpen; if (!findOpen) findQuery = "" }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Outlined.Search, "Find in collection", Modifier.size(19.dp), tint = if (findOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (playlist) {
                            Box {
                                IconButton(onClick = { sortMenu = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.Sort, "Sort playlist", Modifier.size(19.dp), tint = if (sortMode != "default") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                DropdownMenu(
                                    expanded = sortMenu,
                                    onDismissRequest = { sortMenu = false },
                                    shape = MaterialTheme.shapes.medium,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    listOf("default" to "Playlist order", "title" to "Title", "artist" to "Artist", "album" to "Album").forEach { (mode, label) ->
                                        DropdownMenuItem(
                                            text = { Text(label) },
                                            onClick = { sortMode = mode; sortMenu = false },
                                        )
                                    }
                                }
                            }
                        }
                        Box {
                            IconButton(onClick = { overflowMenu = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Outlined.MoreVert, "Collection options", Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TrackDropdownMenu(bulkEntries, overflowMenu, { overflowMenu = false })
                        }
                    }
                }
            } else {
                // Single-row compact action bar for narrow pinned top header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (tracks.isNotEmpty()) {
                        Button(
                            onClick = { actions.playList(displayedTracks) },
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Play", maxLines = 1, softWrap = false)
                        }
                        FilledTonalIconButton(
                            onClick = { actions.playList(displayedTracks, shuffle = true) },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.size(38.dp),
                        ) { Icon(Icons.Filled.Shuffle, "Shuffle", Modifier.size(18.dp)) }
                    }
                    if (radioSeed != null) {
                        FilledTonalButton(
                            onClick = { actions.startRadio(radioSeed) },
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Icon(Icons.Outlined.Radio, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (artist) "Mix" else "Radio", maxLines = 1, softWrap = false)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (tracks.isNotEmpty()) {
                        IconButton(onClick = { findOpen = !findOpen; if (!findOpen) findQuery = "" }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Outlined.Search, "Find in collection", Modifier.size(19.dp), tint = if (findOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (playlist) {
                            Box {
                                IconButton(onClick = { sortMenu = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.Sort, "Sort playlist", Modifier.size(19.dp), tint = if (sortMode != "default") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                DropdownMenu(
                                    expanded = sortMenu,
                                    onDismissRequest = { sortMenu = false },
                                    shape = MaterialTheme.shapes.medium,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    listOf("default" to "Playlist order", "title" to "Title", "artist" to "Artist", "album" to "Album").forEach { (mode, label) ->
                                        DropdownMenuItem(
                                            text = { Text(label) },
                                            onClick = { sortMode = mode; sortMenu = false },
                                        )
                                    }
                                }
                            }
                        }
                        Box {
                            IconButton(onClick = { overflowMenu = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Outlined.MoreVert, "Collection options", Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TrackDropdownMenu(bulkEntries, overflowMenu, { overflowMenu = false })
                        }
                    }
                }
            }
            if (findOpen) {
                OutlinedTextField(
                    value = findQuery,
                    onValueChange = { findQuery = it },
                    placeholder = { Text("Find in ${item.kind.label.removeSuffix("s").lowercase()}") },
                    trailingIcon = {
                        IconButton(onClick = { findOpen = false; findQuery = "" }) {
                            Icon(Icons.Filled.Close, "Close find", Modifier.size(18.dp))
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                )
            }
            bulkStatus?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    val metadataBlock: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                firstPage.title.ifBlank { item.title },
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (firstPage.creators.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    firstPage.creators.forEachIndexed { idx, creator ->
                        if (idx > 0) Text("·", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val link = creator.browseId?.let { CatalogItem(it, CatalogKind.ARTIST, creator.name, artwork = creator.avatar) }
                        Text(
                            creator.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (link != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (link != null) Modifier.clip(MaterialTheme.shapes.extraSmall).clickable { actions.open(link) } else Modifier,
                        )
                    }
                }
            } else if (firstPage.subtitle.isNotBlank()) {
                Text(firstPage.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val facts = listOf(firstPage.stats, firstPage.listeners).filter(String::isNotBlank).joinToString(" · ")
            if (facts.isNotBlank()) {
                Text(facts, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (firstPage.description.isNotBlank()) {
                var expanded by remember { mutableStateOf(false) }
                var expandable by remember { mutableStateOf(false) }
                Text(
                    firstPage.description,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    onTextLayout = { if (!expanded) expandable = it.hasVisualOverflow },
                    modifier = Modifier.padding(top = 4.dp).widthIn(max = 560.dp),
                )
                if (expandable || expanded) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) { Text(if (expanded) "Show less" else "Show more") }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoPane = maxWidth >= 760.dp && tracks.isNotEmpty()
        if (twoPane) {
            val paneWidth = (maxWidth * 0.30f).coerceIn(288.dp, 332.dp)
            val artSize = (paneWidth - 68.dp).coerceIn(176.dp, 220.dp)
            Row(Modifier.fillMaxSize()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .width(paneWidth)
                        .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 20.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (likedPlaceholder) LikedSongsArtwork(Modifier.size(artSize), MaterialTheme.shapes.large)
                        else Artwork(firstPage.artwork ?: item.artwork, artSize, if (artist) CircleShape else MaterialTheme.shapes.large)
                        metadataBlock()
                        HeaderActions(stacked = true)
                    }
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp, start = 8.dp, end = 16.dp),
                ) {
                    if (displayedTracks.isEmpty() && findQuery.isNotBlank()) {
                        item(key = "empty-filter") {
                            KasaneEmptyState(
                                icon = Icons.Outlined.Search,
                                title = "No matching tracks",
                                subtitle = "Nothing in this collection matches \"$findQuery\".",
                                actionLabel = "Clear filter",
                                onAction = { findQuery = "" },
                                compact = true,
                            )
                        }
                    }
                    itemsIndexed(displayedTracks, key = { i, t -> "$i:${t.id}" }) { i, t ->
                        TrackRow(t, actions, index = i, current = currentId == t.id, onPlay = { actions.playList(displayedTracks, i) })
                    }
                    if (continuation != null && findQuery.isBlank() && sortMode == "default") item {
                        LoadMoreButton(loadingMore) { loadMore() }
                    }
                    items(carousels, key = { "c:" + it.title }) { ShelfRow(it, actions, onMore) }
                }
            }
        } else {
            val shortTile = maxHeight < 420.dp
            val compactTile = maxWidth < 520.dp
            Column(Modifier.fillMaxSize()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (compactTile) 10.dp else 20.dp, vertical = if (shortTile) 4.dp else 8.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
                ) {
                    if (shortTile) {
                        // Ultra-compact single-row pinned bar on short tiles (<420dp) so track list stays scrollable
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (likedPlaceholder) LikedSongsArtwork(Modifier.size(44.dp), MaterialTheme.shapes.small)
                            else Artwork(firstPage.artwork ?: item.artwork, 44.dp, if (artist) CircleShape else MaterialTheme.shapes.small)
                            Column(Modifier.weight(1f)) {
                                Text(firstPage.title.ifBlank { item.title }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (firstPage.subtitle.isNotBlank()) {
                                    Text(firstPage.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (tracks.isNotEmpty()) {
                                Button(
                                    onClick = { actions.playList(displayedTracks) },
                                    shape = MaterialTheme.shapes.small,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play", maxLines = 1, softWrap = false)
                                }
                                FilledTonalIconButton(
                                    onClick = { actions.playList(displayedTracks, shuffle = true) },
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.size(32.dp),
                                ) { Icon(Icons.Filled.Shuffle, "Shuffle", Modifier.size(16.dp)) }
                            }
                        }
                    } else {
                        val coverSz = if (compactTile) 76.dp else 104.dp
                        Column(Modifier.padding(if (compactTile) 12.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (likedPlaceholder) LikedSongsArtwork(Modifier.size(coverSz), MaterialTheme.shapes.medium)
                                else Artwork(firstPage.artwork ?: item.artwork, coverSz, if (artist) CircleShape else MaterialTheme.shapes.medium)
                                Box(Modifier.weight(1f)) { metadataBlock() }
                            }
                            HeaderActions(stacked = compactTile)
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    if (displayedTracks.isEmpty() && carousels.isEmpty()) {
                        item(key = "empty-collection") {
                            when {
                                findQuery.isNotBlank() -> KasaneEmptyState(
                                    icon = Icons.Outlined.Search,
                                    title = "No matching tracks",
                                    subtitle = "Nothing in this collection matches \"$findQuery\".",
                                    actionLabel = "Clear filter",
                                    onAction = { findQuery = "" },
                                    compact = true,
                                )
                                item.id == cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID -> KasaneEmptyState(
                                    icon = Icons.Filled.Favorite,
                                    title = "No liked songs yet",
                                    subtitle = "Tap the heart on any song to collect your favorites here.",
                                    actionLabel = if (onOpenSearch != null) "Search music" else null,
                                    onAction = onOpenSearch,
                                    compact = true,
                                )
                                else -> KasaneEmptyState(
                                    icon = Icons.Outlined.LibraryMusic,
                                    title = "Nothing in this collection yet",
                                    subtitle = "Add songs from any track's menu to start building your playlist.",
                                    actionLabel = if (onOpenSearch != null) "Search music" else null,
                                    onAction = onOpenSearch,
                                    compact = true,
                                )
                            }
                        }
                    }
                    itemsIndexed(displayedTracks, key = { i, t -> "$i:${t.id}" }) { i, t ->
                        Box(Modifier.padding(horizontal = 12.dp)) {
                            TrackRow(t, actions, index = i, current = currentId == t.id, onPlay = { actions.playList(displayedTracks, i) })
                        }
                    }
                    if (continuation != null && findQuery.isBlank() && sortMode == "default") item {
                        LoadMoreButton(loadingMore) { loadMore() }
                    }
                    items(carousels, key = { "c:" + it.title }) { ShelfRow(it, actions, onMore) }
                }
            }
        }
    }

    bulkPlaylist?.let { options ->
        AlertDialog(
            onDismissRequest = { bulkPlaylist = null },
            title = { Text("Add all tracks to playlist") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (options.isEmpty()) item {
                        Text(
                            "No editable playlists were returned.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(options, key = { it.id }) { destination ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable(enabled = !destination.alreadyAdded) {
                                    bulkPlaylist = null
                                    bulk("add") { all ->
                                        val session = app.account.session() ?: throw IllegalStateException("Sign in again to edit playlists.")
                                        all.forEach { app.catalog.addVideoToPlaylist(session, destination.id, it.id) }
                                        "Added ${all.size} tracks to ${destination.title.take(60)}."
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Artwork(destination.artwork, 40.dp, MaterialTheme.shapes.extraSmall)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(destination.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (destination.alreadyAdded) {
                                    Text("Some tracks already added", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { bulkPlaylist = null }) { Text("Close") } },
        )
    }
}
