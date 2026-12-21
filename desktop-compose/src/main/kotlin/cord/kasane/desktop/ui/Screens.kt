package cord.kasane.desktop.ui

import cord.kasane.ui.library.arranged
import cord.kasane.music.presentation.LibraryTab

import cord.kasane.music.home.HomeComposer
import cord.kasane.music.home.HomeSection
import cord.kasane.music.home.cardItems
import cord.kasane.ui.components.kasaneSecondaryButtonColors
import cord.kasane.ui.components.kasaneSecondaryBorder
import cord.kasane.ui.components.kasaneSecondaryIconColors
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.ui.components.KasaneBanner
import cord.kasane.ui.components.KasaneTabs
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.pointerHoverIcon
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
import cord.kasane.studio.compat.AlertDialog
import cord.kasane.ui.components.KasaneButton as Button
import cord.kasane.studio.compat.CircularProgressIndicator
import cord.kasane.studio.compat.DropdownMenu
import cord.kasane.studio.compat.DropdownMenuItem
import cord.kasane.studio.compat.FilledTonalButton
import cord.kasane.studio.compat.OutlinedIconButton
import cord.kasane.studio.compat.HorizontalDivider
import cord.kasane.studio.compat.Icon
import cord.kasane.studio.compat.IconButton
import cord.kasane.studio.compat.LegacyTheme
import cord.kasane.studio.compat.OutlinedButton
import cord.kasane.studio.compat.OutlinedTextField
import cord.kasane.studio.compat.Surface
import cord.kasane.studio.compat.Tab
import cord.kasane.studio.compat.Text
import cord.kasane.studio.compat.TextButton
import cord.kasane.studio.compat.TextField
import cord.kasane.studio.compat.TextFieldDefaults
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
    Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { cord.kasane.ui.components.KasaneLoadingIndicator() }
    is Load.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        KasaneEmptyState(
            icon = KasaneIcons.CloudOff,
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
        val pager = remember(page) {
            cord.kasane.music.presentation.ShelfPager({ token -> app.catalog.homeContinuation(app.account.session(), token) }).also { it.reset(page) }
        }
        val paging by pager.state.collectAsState()
        // YouTube Music's initial FEmusic_home response only carries ~3 shelves + a continuation token.
        // Prefetch the second batch immediately so Home feels rich on arrival, then continue on scroll.
        LaunchedEffect(pager) { pager.prefetchIfShort() }
        val scope = rememberCoroutineScope()
        val sections = remember(paging.shelves) { HomeComposer.build(paging.shelves) }
        DesktopStudioHome(
            app, actions, sections, currentId, page.chips, chip, { chip = it?.params }, retry, onMore, onShowAllSaved, onOpenSearch,
            sessionMood, onOpenMood, onResetMood, hasMore = paging.next != null, loadingMore = paging.loadingMore,
            onLoadMore = { scope.launch { pager.loadMore() } },
        )
    }
}

/** The Studio 2.0 Home with the desktop's menus, actions and player state plugged in. */
@Composable
private fun DesktopStudioHome(
    app: DesktopApp,
    actions: Actions,
    sections: List<HomeSection>,
    currentId: String?,
    chips: List<cord.kasane.music.model.CatalogChip>,
    selectedChip: String?,
    onChip: (cord.kasane.music.model.CatalogChip?) -> Unit,
    refresh: () -> Unit,
    onMore: (String) -> Unit,
    onShowAllSaved: (() -> Unit)?,
    onOpenSearch: (() -> Unit)?,
    sessionMood: SessionMood?,
    onOpenMood: (() -> Unit)?,
    onResetMood: (() -> Unit)?,
    hasMore: Boolean = false,
    loadingMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    offlineOnly: Boolean = false,
    loading: Boolean = false,
    error: String? = null,
    notice: cord.kasane.ui.studio.StudioHomeNotice? = null,
) {
    val player by app.player.state.collectAsState()
    val studioActions = remember(actions, onMore, refresh, onOpenSearch, onShowAllSaved) {
        cord.kasane.ui.studio.StudioHomeActions(
            playTrack = { actions.play(it) },
            playList = { tracks, index, shuffle -> actions.playList(tracks, index, shuffle) },
            open = { actions.open(it) },
            openSearch = { onOpenSearch?.invoke() },
            openSaved = { onShowAllSaved?.invoke() },
            refresh = refresh,
            openShelf = { _, id -> onMore(id) },
            trackMenu = { track, content -> TrackMenu(track, actions) { content {} } },
            collectionMenu = { item, content -> CollectionMenu(item, actions) { content {} } },
            goOnline = { app.settings.update { it.copy(offlineOnly = false) } },
        )
    }
    cord.kasane.ui.studio.StudioHomeScreen(
        sections = sections, loading = loading, refreshing = false, error = error, offlineOnly = offlineOnly,
        currentTrackId = currentId,
        playingFraction = { if (player.durationSec > 0) (player.positionSec / player.durationSec).toFloat().coerceIn(0f, 1f) else 0f },
        actions = studioActions, chips = chips, selectedChip = selectedChip, onChip = onChip,
        stateOf = { t ->
            when (actions.offlineBadge(t)) {
                cord.kasane.desktop.offline.OfflineBadge.SAVED -> cord.kasane.studio.brand.StudioState.Saved
                cord.kasane.desktop.offline.OfflineBadge.DOWNLOADING, cord.kasane.desktop.offline.OfflineBadge.QUEUED -> cord.kasane.studio.brand.StudioState.Saving
                else -> cord.kasane.studio.brand.StudioState.None
            }
        },
        greeting = homeGreeting(), notice = notice,
        headerTrailing = { if (sessionMood != null && onOpenMood != null) SessionMoodChip(session = sessionMood, onClick = onOpenMood, onResetToAuto = onResetMood) },
        hasMore = hasMore, loadingMore = loadingMore, onLoadMore = onLoadMore,
    )
}

private fun homeGreeting(): String = when (java.time.LocalTime.now().hour) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    else -> "Good evening"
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
 * Home when there is no usable network — or when Offline Only refuses every request: the same local sections Android's offline
 * home shows, plus a way back. The connection is re-checked quietly so the feed returns on its own; Offline Only waits for the
 * setting instead.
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
    if (!offlineOnly) LaunchedEffect(Unit) {
        while (true) { delay(15_000); retry() }
    }
    val imported by app.localLibrary.tracks.collectAsState()
    val offlineTracks = remember(saved, imported) { (saved + imported).distinctBy { it.id } }
    val sections = remember(offlineTracks) { HomeComposer.build(emptyList(), offlineTracks, offlineOnly = true) }
    DesktopStudioHome(
        app, actions, sections, currentId, emptyList(), null, {}, retry, onMore, onShowAllSaved, null, sessionMood, onOpenMood, onResetMood,
        offlineOnly = offlineOnly,
        error = if (!offlineOnly && sections.isEmpty()) "No connection. When you're back online, saved songs play here without one." else null,
        notice = cord.kasane.ui.studio.StudioHomeNotice(
            if (offlineOnly) "Offline Only is on — playing saved music." else "You're offline — showing saved music.",
            if (offlineOnly) "Turn off" else null, if (offlineOnly) ({ app.settings.update { it.copy(offlineOnly = false) } }) else null,
        ),
    )
}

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
                leadingIcon = { Icon(KasaneIcons.Search, null) },
                trailingIcon = {
                    if (text.isNotEmpty()) {
                        IconButton(onClick = { setText(""); submitted = "" }) {
                            Icon(KasaneIcons.Close, "Clear search", Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = LegacyTheme.shapes.medium,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = LegacyTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = LegacyTheme.colorScheme.surfaceContainerHigh,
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
                    icon = KasaneIcons.DownloadDone,
                    title = "Search saved music",
                    subtitle = "Offline Only searches through songs saved on this computer.",
                    actionLabel = "Browse music",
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
                            color = LegacyTheme.colorScheme.surfaceContainerLow,
                            shape = LegacyTheme.shapes.large,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 8.dp)
                                .border(1.dp, LegacyTheme.colorScheme.outlineVariant, LegacyTheme.shapes.large),
                        ) {
                            Column(
                                Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        KasaneIcons.Search,
                                        contentDescription = null,
                                        tint = LegacyTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column {
                                        Text(
                                            "Explore YouTube Music",
                                            style = LegacyTheme.typography.titleMedium,
                                        )
                                        Text(
                                            "Type an artist, song, or album above — or jump into a mood below.",
                                            style = LegacyTheme.typography.bodySmall,
                                            color = LegacyTheme.colorScheme.onSurfaceVariant,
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
                                style = LegacyTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 6.dp),
                            )
                        }
                        itemsIndexed(recentTracks, key = { i, t -> "sr:$i:${t.id}" }) { i, track ->
                            Box(Modifier.padding(horizontal = 12.dp)) {
                                TrackRow(
                                    track,
                                    actions,
                                    current = current.current?.id == track.id,
                                    onPlay = { actions.play(track) },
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
                    icon = KasaneIcons.Search,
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
                    icon = KasaneIcons.Search,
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
        OutlinedButton(onClick = onClick, enabled = !loading, shape = LegacyTheme.shapes.small) {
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
                .clip(LegacyTheme.shapes.small)
                .background(if (hovered) LegacyTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                .hoverable(hover)
                .clickable { actions.open(item) }
                .padding(start = 12.dp, end = if (entries.isNotEmpty()) 6.dp else 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.id == cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID && item.artwork.isNullOrBlank()) {
                LikedSongsArtwork(Modifier.size(52.dp), LegacyTheme.shapes.small)
            } else {
                Artwork(item.artwork, 52.dp, if (item.kind == CatalogKind.ARTIST) CircleShape else LegacyTheme.shapes.small)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, style = LegacyTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    item.displaySubtitle,
                    style = LegacyTheme.typography.bodySmall,
                    color = LegacyTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (entries.isNotEmpty()) {
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                        Icon(KasaneIcons.MoreVert, "More options for ${item.title}", Modifier.size(18.dp), tint = LegacyTheme.colorScheme.onSurfaceVariant)
                    }
                    TrackDropdownMenu(entries = entries, expanded = menuOpen, onDismiss = { menuOpen = false })
                }
            } else {
                Icon(KasaneIcons.ChevronRight, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (entries.isNotEmpty()) CollectionMenu(item, actions, content = rowBody) else rowBody()
}

@Composable
fun LibraryScreen(
    app: DesktopApp,
    actions: Actions,
    tab: LibraryTab,
    onOpenSearch: (() -> Unit)? = null,
    onOpenHome: (() -> Unit)? = null,
    onTab: (LibraryTab) -> Unit,
) {
    val usage by app.offline.usage.collectAsState()
    val current by app.player.state.collectAsState()
    val accountState by app.account.state.collectAsState()
    val prefs by app.settings.prefs.collectAsState()
    val signedIn = accountState is AccountState.SignedIn
    val localCount by app.localLibrary.tracks.collectAsState()
    // Tabs are addressed by name; a tab that needs an account falls back to the overview when signed out.
    val labels = buildMap<LibraryTab, String> {
        put(LibraryTab.All, "Overview")
        put(LibraryTab.History, "History")
        put(LibraryTab.Saved, if (usage.savedCount > 0) "Saved · ${usage.savedCount}" else "Saved")
        if (signedIn) { put(LibraryTab.Playlists, "Playlists"); put(LibraryTab.Albums, "Albums"); put(LibraryTab.Artists, "Artists") }
        put(LibraryTab.LocalFiles, if (localCount.isNotEmpty()) "Local · ${localCount.size}" else "Local")
    }
    val tabs = labels.keys.toList()
    val selected = if (tab in labels) tab else LibraryTab.All
    val setLayout = { l: cord.kasane.ui.library.LibraryLayout -> app.settings.update { it.copy(libraryLayout = l) } }

    Column(Modifier.fillMaxSize()) {
        SectionTitle("Library")
        KasaneTabs(labels.values.toList(), tabs.indexOf(selected), { onTab(tabs[it]) }, edgePadding = 24.dp)
        when (selected) {
            LibraryTab.All -> LibraryOverview(usage.savedCount, localCount.size, signedIn, onTab)
            LibraryTab.LocalFiles -> LocalFilesTab(app, actions, current.current?.id)
            LibraryTab.Playlists -> AccountCollectionList(app, actions, AccountCollection.PLAYLISTS, signedIn, current.current?.id, onOpenSearch, prefs.libraryLayout, setLayout)
            LibraryTab.Albums -> AccountCollectionList(app, actions, AccountCollection.ALBUMS, signedIn, current.current?.id, onOpenSearch, prefs.libraryLayout, setLayout)
            LibraryTab.Artists -> AccountCollectionList(app, actions, AccountCollection.ARTISTS, signedIn, current.current?.id, onOpenSearch, prefs.libraryLayout, setLayout)
            LibraryTab.History -> HistoryTab(app, actions, signedIn, current.current?.id, onOpenSearch, onOpenHome)
            LibraryTab.Saved -> DownloadsScreen(app, actions, onOpenSearch = onOpenSearch)
        }
    }
}

/** What the Library holds, one row per place; each opens its tab. */
@Composable
private fun LibraryOverview(saved: Int, local: Int, signedIn: Boolean, onTab: (LibraryTab) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 12.dp)) {
        cord.kasane.studio.components.StudioGroup(pad = 20.dp) {
            @Composable fun row(title: String, summary: String, icon: androidx.compose.ui.graphics.vector.ImageVector, to: LibraryTab, last: Boolean = false) =
                cord.kasane.studio.components.StudioRow(title, summary = summary, leading = icon, onClick = { onTab(to) }, divider = !last) { Icon(KasaneIcons.ChevronRight, null, tint = LegacyTheme.colorScheme.onSurfaceVariant) }
            row("Saved music", if (saved == 0) "Nothing saved yet" else "$saved ${if (saved == 1) "song" else "songs"} · available offline", KasaneIcons.DownloadDone, LibraryTab.Saved)
            row("History", "Songs you played recently", KasaneIcons.History, LibraryTab.History)
            if (signedIn) {
                row("Playlists", "From YouTube Music", KasaneIcons.QueueMusic, LibraryTab.Playlists)
                row("Albums", "From YouTube Music", KasaneIcons.Album, LibraryTab.Albums)
                row("Artists", "From YouTube Music", KasaneIcons.Person, LibraryTab.Artists)
            }
            row("Local files", if (local == 0) "Import a folder, ZIP or audio files" else "$local ${if (local == 1) "track" else "tracks"} on this computer", KasaneIcons.Folder, LibraryTab.LocalFiles, last = true)
        }
        if (!signedIn) Text("Sign in to see your YouTube Music playlists, albums and artists here.", Modifier.padding(top = 16.dp, start = 28.dp), style = LegacyTheme.typography.bodyMediumMuted)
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
    var filterQuery by remember { mutableStateOf("") }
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
            FilledTonalButton(onClick = { pick("files") }, enabled = !busy, shape = LegacyTheme.shapes.small) { Text("Files") }
            FilledTonalButton(onClick = { pick("folder") }, enabled = !busy, shape = LegacyTheme.shapes.small) { Text("Folder") }
            FilledTonalButton(onClick = { pick("zip") }, enabled = !busy, shape = LegacyTheme.shapes.small) { Text("Zip archive") }
        }
        summary?.let {
            Text(it, style = LegacyTheme.typography.bodySmall,
                color = LegacyTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp))
        }
        when {
            tracks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No local music yet — import files, a folder or a zip archive.",
                    style = LegacyTheme.typography.bodyMedium, color = LegacyTheme.colorScheme.onSurfaceVariant)
            }
            else -> {
                val q = filterQuery.trim()
                val shown = remember(tracks, q) {
                    if (q.isEmpty()) tracks else tracks.filter {
                        it.title.contains(q, true) || it.artist.contains(q, true) || it.album?.contains(q, true) == true
                    }
                }
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    singleLine = true,
                    placeholder = { Text("Search local files") },
                    leadingIcon = { Icon(KasaneIcons.Search, null) },
                    trailingIcon = if (filterQuery.isNotEmpty()) {
                        { IconButton(onClick = { filterQuery = "" }) { Icon(KasaneIcons.Close, "Clear search") } }
                    } else null,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                    items(shown.size, key = { shown[it].id }) { i ->
                        val t = shown[i]
                        TrackRow(t, actions, current = currentId == t.id, onPlay = { actions.playList(shown, i) })
                    }
                }
            }
        }
    }
}

/** The account's own "Liked songs" playlist, pinned first inside Playlists like on Android. */
internal val YtmLikedSongs = CatalogItem(cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID, CatalogKind.PLAYLIST, "Liked songs", "YouTube Music")
/**
 * Listening history: for a signed-in account the YouTube Music history feed is the source of truth and is
 * shown as the service reports it; the client's own log only fills in for guests, offline sessions and a
 * failed fetch. Nothing local is merged into the account's history.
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
    val revision by app.historyRevision.collectAsState()
    val (load, retry) = rememberLoad(signedIn, revision) {
        if (!signedIn) null else CatalogJsonParser.page(
            app.catalog.request("browse", buildJsonObject { put("browseId", "FEmusic_history") }, app.account.session()),
        )
    }
    val remote = (load as? Load.Ready)?.value
    val merged = remember(local, remote) {
        cord.kasane.music.library.mergeHistory(if (remote != null) emptyList() else local, remote?.shelves.orEmpty(),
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
                        style = LegacyTheme.typography.labelLarge,
                        color = LegacyTheme.colorScheme.onSurfaceVariant,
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
                icon = KasaneIcons.CloudOff,
                title = "Couldn't load history",
                subtitle = load.message,
                actionLabel = "Retry",
                onAction = retry,
            )
        } else {
            EmptyStateBlock(
                icon = KasaneIcons.History,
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
            .clip(LegacyTheme.shapes.small)
            .background(if (hovered) LegacyTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .hoverable(hover)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(artwork, 44.dp, LegacyTheme.shapes.small)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = LegacyTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = LegacyTheme.typography.bodySmall,
                color = LegacyTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(KasaneIcons.ChevronRight, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
    }
}


/** One YouTube Music account collection rendered as an adaptive artwork grid. */
@Composable
private fun AccountCollectionList(
    app: DesktopApp,
    actions: Actions,
    collection: AccountCollection,
    signedIn: Boolean,
    currentId: String?,
    onOpenSearch: (() -> Unit)? = null,
    layout: cord.kasane.ui.library.LibraryLayout = cord.kasane.ui.library.LibraryLayout.List,
    onLayout: (cord.kasane.ui.library.LibraryLayout) -> Unit = {},
) {
    var query by remember(collection) { mutableStateOf("") }
    var sort by remember(collection) { mutableStateOf(cord.kasane.ui.library.LibrarySort.Added) }
    val (load, retry) = rememberLoad(collection, signedIn) { app.catalog.collection(collection, null) }
    LoadContent(load, retry) { page ->
        val server = page.shelves.flatMap { it.items }
        val items = if (collection == AccountCollection.PLAYLISTS && server.none { it.kind == CatalogKind.PLAYLIST && it.id == YtmLikedSongs.id })
            listOf(YtmLikedSongs) + server else server
        val pinned = if (items.firstOrNull()?.id == YtmLikedSongs.id) 1 else 0
        val shown = remember(items, query, sort) { items.arranged(query, sort, { it.title }, { it.subtitle }, pinned) }
        val tracks = shown.mapNotNull { it.track() }
        if (items.isEmpty()) {
            EmptyStateBlock(
                icon = KasaneIcons.Library,
                title = "No saved items in this collection",
                subtitle = "Items you save on YouTube Music appear here.",
                actionLabel = if (onOpenSearch != null) "Search music" else null,
                onAction = onOpenSearch,
            )
        } else Column(Modifier.fillMaxSize()) {
            cord.kasane.ui.library.LibraryToolbar(query, { query = it }, sort, { sort = it }, layout, onLayout, "Search this list", pad = 24.dp)
            if (shown.isEmpty()) Text("Nothing matches \"${query.trim()}\"", Modifier.padding(horizontal = 28.dp, vertical = 12.dp), style = LegacyTheme.typography.bodyMediumMuted)
            else if (layout == cord.kasane.ui.library.LibraryLayout.List && tracks.size == shown.size) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                    itemsIndexed(tracks, key = { i, it -> "$i:${it.id}" }) { i, track ->
                        TrackRow(track, actions, index = i, current = currentId == track.id, onPlay = { actions.playList(tracks, i) })
                    }
                }
            } else if (layout == cord.kasane.ui.library.LibraryLayout.List) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                    items(shown, key = { it.kind.name + it.id }) { item -> CollectionListRow(item, actions) }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 160.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(shown, key = { it.kind.name + it.id }) { item ->
                        CatalogCard(item, actions, width = 160.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionListRow(item: CatalogItem, actions: Actions) {
    val track = item.track()
    CollectionMenu(item, actions) {
        Row(
            Modifier.fillMaxWidth().clip(LegacyTheme.shapes.medium).clickable { if (track != null) actions.play(track) else actions.open(item) }.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (item.id == cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID && item.artwork.isNullOrBlank()) LikedSongsArtwork(Modifier.size(48.dp), LegacyTheme.shapes.small)
            else Artwork(item.artwork, 48.dp, if (item.kind == CatalogKind.ARTIST) CircleShape else LegacyTheme.shapes.small)
            Column(Modifier.weight(1f)) {
                Text(item.title, style = LegacyTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(item.displaySubtitle, style = LegacyTheme.typography.bodySmallMuted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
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
        add(MenuEntry("Add all to queue", icon = KasaneIcons.QueueMusic, group = 0) {
            bulk("queue") { all -> all.forEach { actions.addToQueue(it) }; "Added ${all.size} tracks to the queue." }
        })
        add(MenuEntry("Save all offline", icon = KasaneIcons.Download, group = 1) {
            bulk("save") { all -> val s = app.offline.save(all); "Queued ${s.queued} tracks for offline." }
        })
        if (actions.likesEnabled) {
            add(MenuEntry("Add all to playlist…", icon = KasaneIcons.PlaylistAdd, group = 1) {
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
                cord.kasane.ui.components.KasaneConnectedCollectionActions(
                    onPlay = if (tracks.isNotEmpty()) ({ actions.playList(displayedTracks) }) else null,
                    onShuffle = if (tracks.isNotEmpty()) ({ actions.playList(displayedTracks, shuffle = true) }) else null,
                    radioLabel = if (artist) "Mix" else "Radio",
                    radioIcon = KasaneIcons.Radio,
                    onRadio = radioSeed?.let { seed -> { actions.startRadio(seed) } },
                    modifier = Modifier.fillMaxWidth(), height = 40.dp,
                )
                // Full-width Row 2: [Save offline (weight 1f)] [Find] [Sort] [More]
                if (tracks.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { bulk("save") { all -> val s = app.offline.save(all); "Queued ${s.queued} tracks for offline." } },
                            shape = LegacyTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(36.dp),
                        ) {
                            Icon(KasaneIcons.Download, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save offline", style = LegacyTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { findOpen = !findOpen; if (!findOpen) findQuery = "" }, modifier = Modifier.size(36.dp)) {
                            Icon(KasaneIcons.Search, "Find in collection", Modifier.size(19.dp), tint = if (findOpen) LegacyTheme.colorScheme.onSurface else LegacyTheme.colorScheme.onSurfaceVariant)
                        }
                        if (playlist) {
                            Box {
                                IconButton(onClick = { sortMenu = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(KasaneIcons.Sort, "Sort playlist", Modifier.size(19.dp), tint = if (sortMode != "default") LegacyTheme.colorScheme.onSurface else LegacyTheme.colorScheme.onSurfaceVariant)
                                }
                                DropdownMenu(
                                    expanded = sortMenu,
                                    onDismissRequest = { sortMenu = false },
                                    shape = LegacyTheme.shapes.medium,
                                    containerColor = LegacyTheme.colorScheme.surfaceContainerHigh,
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
                                Icon(KasaneIcons.MoreVert, "Collection options", Modifier.size(19.dp), tint = LegacyTheme.colorScheme.onSurfaceVariant)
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
                            shape = LegacyTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Icon(KasaneIcons.Play, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Play", maxLines = 1, softWrap = false)
                        }
                        OutlinedIconButton(
                            colors = kasaneSecondaryIconColors(), border = kasaneSecondaryBorder(),
                            onClick = { actions.playList(displayedTracks, shuffle = true) },
                            shape = LegacyTheme.shapes.small,
                            modifier = Modifier.size(38.dp),
                        ) { Icon(KasaneIcons.Shuffle, "Shuffle", Modifier.size(18.dp)) }
                    }
                    if (radioSeed != null) {
                        FilledTonalButton(
                            colors = kasaneSecondaryButtonColors(), border = kasaneSecondaryBorder(),
                            onClick = { actions.startRadio(radioSeed) },
                            shape = LegacyTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Icon(KasaneIcons.Radio, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (artist) "Mix" else "Radio", maxLines = 1, softWrap = false)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (tracks.isNotEmpty()) {
                        IconButton(onClick = { findOpen = !findOpen; if (!findOpen) findQuery = "" }, modifier = Modifier.size(36.dp)) {
                            Icon(KasaneIcons.Search, "Find in collection", Modifier.size(19.dp), tint = if (findOpen) LegacyTheme.colorScheme.onSurface else LegacyTheme.colorScheme.onSurfaceVariant)
                        }
                        if (playlist) {
                            Box {
                                IconButton(onClick = { sortMenu = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(KasaneIcons.Sort, "Sort playlist", Modifier.size(19.dp), tint = if (sortMode != "default") LegacyTheme.colorScheme.onSurface else LegacyTheme.colorScheme.onSurfaceVariant)
                                }
                                DropdownMenu(
                                    expanded = sortMenu,
                                    onDismissRequest = { sortMenu = false },
                                    shape = LegacyTheme.shapes.medium,
                                    containerColor = LegacyTheme.colorScheme.surfaceContainerHigh,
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
                                Icon(KasaneIcons.MoreVert, "Collection options", Modifier.size(19.dp), tint = LegacyTheme.colorScheme.onSurfaceVariant)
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
                            Icon(KasaneIcons.Close, "Close find", Modifier.size(18.dp))
                        }
                    },
                    singleLine = true,
                    shape = LegacyTheme.shapes.small,
                    modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                )
            }
            bulkStatus?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(it, style = LegacyTheme.typography.bodySmall, color = LegacyTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    val metadataBlock: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                firstPage.title.ifBlank { item.title },
                style = LegacyTheme.typography.headlineMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (firstPage.creators.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    firstPage.creators.forEachIndexed { idx, creator ->
                        if (idx > 0) Text("·", style = LegacyTheme.typography.bodyMedium, color = LegacyTheme.colorScheme.onSurfaceVariant)
                        val link = creator.browseId?.let { CatalogItem(it, CatalogKind.ARTIST, creator.name, artwork = creator.avatar) }
                        val creatorHover = remember { MutableInteractionSource() }
                        val creatorHovered by creatorHover.collectIsHoveredAsState()
                        Text(
                            creator.name,
                            style = LegacyTheme.typography.titleSmall.copy(
                                textDecoration = if (link != null && creatorHovered) androidx.compose.ui.text.style.TextDecoration.Underline else null,
                            ),
                            color = LegacyTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (link != null) {
                                Modifier.clip(LegacyTheme.shapes.extraSmall).hoverable(creatorHover)
                                    .pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand)
                                    .clickable { actions.open(link) }
                            } else Modifier,
                        )
                    }
                }
            } else if (firstPage.subtitle.isNotBlank()) {
                Text(firstPage.subtitle, style = LegacyTheme.typography.bodyMedium, color = LegacyTheme.colorScheme.onSurfaceVariant)
            }
            val facts = listOf(firstPage.stats, firstPage.listeners).filter(String::isNotBlank).joinToString(" · ")
            if (facts.isNotBlank()) {
                Text(facts, style = LegacyTheme.typography.bodySmall, color = LegacyTheme.colorScheme.onSurfaceVariant)
            }
            if (firstPage.description.isNotBlank()) {
                var expanded by remember { mutableStateOf(false) }
                var expandable by remember { mutableStateOf(false) }
                Text(
                    firstPage.description,
                    style = LegacyTheme.typography.bodySmall,
                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    color = LegacyTheme.colorScheme.onSurfaceVariant,
                    onTextLayout = { if (!expanded) expandable = it.hasVisualOverflow },
                    modifier = Modifier.padding(top = 4.dp).widthIn(max = 560.dp),
                )
                if (expandable || expanded) {
                    TextButton(shape = KasaneButtonShape, 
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
                    color = LegacyTheme.colorScheme.surfaceContainerLow,
                    shape = LegacyTheme.shapes.large,
                    modifier = Modifier
                        .width(paneWidth)
                        .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 20.dp)
                        .border(1.dp, LegacyTheme.colorScheme.outlineVariant, LegacyTheme.shapes.large),
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (likedPlaceholder) LikedSongsArtwork(Modifier.size(artSize), LegacyTheme.shapes.large)
                        else Artwork(firstPage.artwork ?: item.artwork, artSize, if (artist) CircleShape else LegacyTheme.shapes.large)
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
                                icon = KasaneIcons.Search,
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
                    color = LegacyTheme.colorScheme.surfaceContainerLow,
                    shape = LegacyTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (compactTile) 10.dp else 20.dp, vertical = if (shortTile) 4.dp else 8.dp)
                        .border(1.dp, LegacyTheme.colorScheme.outlineVariant, LegacyTheme.shapes.large),
                ) {
                    if (shortTile) {
                        // Ultra-compact single-row pinned bar on short tiles (<420dp) so track list stays scrollable
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (likedPlaceholder) LikedSongsArtwork(Modifier.size(44.dp), LegacyTheme.shapes.small)
                            else Artwork(firstPage.artwork ?: item.artwork, 44.dp, if (artist) CircleShape else LegacyTheme.shapes.small)
                            Column(Modifier.weight(1f)) {
                                Text(firstPage.title.ifBlank { item.title }, style = LegacyTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (firstPage.subtitle.isNotBlank()) {
                                    Text(firstPage.subtitle, style = LegacyTheme.typography.labelSmall, color = LegacyTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (tracks.isNotEmpty()) {
                                Button(
                                    onClick = { actions.playList(displayedTracks) },
                                    shape = LegacyTheme.shapes.small,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Icon(KasaneIcons.Play, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play", maxLines = 1, softWrap = false)
                                }
                                OutlinedIconButton(
                                    colors = kasaneSecondaryIconColors(), border = kasaneSecondaryBorder(),
                                    onClick = { actions.playList(displayedTracks, shuffle = true) },
                                    shape = LegacyTheme.shapes.small,
                                    modifier = Modifier.size(32.dp),
                                ) { Icon(KasaneIcons.Shuffle, "Shuffle", Modifier.size(16.dp)) }
                            }
                        }
                    } else {
                        val coverSz = if (compactTile) 76.dp else 104.dp
                        Column(Modifier.padding(if (compactTile) 12.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (likedPlaceholder) LikedSongsArtwork(Modifier.size(coverSz), LegacyTheme.shapes.medium)
                                else Artwork(firstPage.artwork ?: item.artwork, coverSz, if (artist) CircleShape else LegacyTheme.shapes.medium)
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
                                    icon = KasaneIcons.Search,
                                    title = "No matching tracks",
                                    subtitle = "Nothing in this collection matches \"$findQuery\".",
                                    actionLabel = "Clear filter",
                                    onAction = { findQuery = "" },
                                    compact = true,
                                )
                                item.id == cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID -> KasaneEmptyState(
                                    icon = KasaneIcons.FavoriteFilled,
                                    title = "No liked songs yet",
                                    subtitle = "Tap the heart on any song to collect your favorites here.",
                                    actionLabel = if (onOpenSearch != null) "Search music" else null,
                                    onAction = onOpenSearch,
                                    compact = true,
                                )
                                else -> KasaneEmptyState(
                                    icon = KasaneIcons.Library,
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
                            style = LegacyTheme.typography.bodyMedium,
                            color = LegacyTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(options, key = { it.id }) { destination ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(LegacyTheme.shapes.small)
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
                            Artwork(destination.artwork, 40.dp, LegacyTheme.shapes.extraSmall)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(destination.title, style = LegacyTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (destination.alreadyAdded) {
                                    Text("Some tracks already added", style = LegacyTheme.typography.bodySmall, color = LegacyTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(shape = KasaneButtonShape, onClick = { bulkPlaylist = null }) { Text("Close") } },
        )
    }
}
