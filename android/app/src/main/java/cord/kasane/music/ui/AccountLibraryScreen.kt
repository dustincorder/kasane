package cord.kasane.music.ui

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioProgressBar
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind
import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio

import cord.kasane.ui.library.arranged
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.runtime.saveable.rememberSaveable
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.*
import cord.kasane.studio.compat.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cord.kasane.music.auth.AccountState
import cord.kasane.music.auth.AccountSession
import cord.kasane.music.data.CachedCatalogRepository
import cord.kasane.music.data.CatalogCache
import cord.kasane.music.model.*
import cord.kasane.music.provider.*
import cord.kasane.music.ui.components.TrackArtwork
import cord.kasane.music.ui.components.*
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.components.KasaneEmptyState
import cord.kasane.ui.components.displaySubtitle
import cord.kasane.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val YtmLikedSongs = CatalogItem(cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID, CatalogKind.PLAYLIST, "Liked songs", "YouTube Music")

@Composable
fun AccountLibraryScreen(state: AccountState, provider: AccountLibraryProvider, onSignIn: () -> Unit,
    onOpen: (CatalogItem) -> Unit, onQueue: (Track) -> Unit, onExpired: () -> Unit,
    modifier: Modifier = Modifier, cachedCatalog: CachedCatalogRepository? = null,
    session: AccountSession? = null, onRefreshState: ((Boolean) -> Unit)? = null,
    selected: AccountCollection = AccountCollection.PLAYLISTS, onRefresh: (() -> Unit)? = null,
    layout: cord.kasane.ui.library.LibraryLayout = cord.kasane.ui.library.LibraryLayout.List,
    onLayout: (cord.kasane.ui.library.LibraryLayout) -> Unit = {}) {
    var page by remember { mutableStateOf<CatalogPage?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortName by rememberSaveable { mutableStateOf(cord.kasane.ui.library.LibrarySort.Added.name) }
    val sort = cord.kasane.ui.library.LibrarySort.valueOf(sortName)
    var handledRevision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val scopeKey = remember(session, state) {
        CatalogCache.accountScope(session, (state as? AccountState.SignedIn)?.identity)
    }
    // Opening a playlist navigates to the shared detail page; this screen only ever lists collections.
    LaunchedEffect(state, selected, revision, scopeKey) {
        generation++
        error = null
        if (state !is AccountState.SignedIn) { page = null; loading = false; return@LaunchedEffect }
        val key = "library:${selected.name}"
        val forceRefresh = revision != handledRevision
        val saved = cachedCatalog?.cached(scopeKey, key)
        page = saved?.page
        val stale = saved == null || System.currentTimeMillis() - saved.updatedAt >= CachedCatalogRepository.LIBRARY_TTL_MS || forceRefresh
        if (!stale) { loading = false; onRefreshState?.invoke(false); return@LaunchedEffect }
        loading = true
        onRefreshState?.invoke(true)
        try {
            page = if (cachedCatalog != null && session != null)
                cachedCatalog.library(scopeKey, session, selected, null, force = forceRefresh)
            else provider.collection(selected)
        }
        catch (e: CancellationException) { throw e }
        catch (e: cord.kasane.music.auth.SessionExpiredException) { onExpired() }
        catch (e: Exception) { error = e.message ?: "Could not load your account library." }
        finally { loading = false; handledRevision = revision; onRefreshState?.invoke(false) }
    }
    cord.kasane.studio.compat.PullToRefreshBox(isRefreshing = loading && page != null, onRefresh = { revision++ }, modifier = modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        if (state !is AccountState.SignedIn) {
            Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                KasaneEmptyState(
                    icon = KasaneIcons.Library,
                    title = "Sign in to see your library",
                    subtitle = "Sync your YouTube Music playlists, albums, and followed artists. Saved music and local history stay available anytime.",
                    actionLabel = "Sign in",
                    onAction = onSignIn,
                )
            }
        } else {
            if (loading) StudioProgressBar(null, Modifier.fillMaxWidth().padding(16.dp), color = Studio.colors.sung)
            error?.let { StudioText(it, color = Studio.colors.inkSecondary, modifier = Modifier.padding(20.dp)); StudioButton("Retry", { revision++ }, kind = StudioButtonKind.Quiet) }
            val serverEntries = page?.shelves?.flatMap { it.items }.orEmpty()
            // The system liked-songs playlist is pinned first, per SCREEN_SPEC §6 — same as desktop.
            val entries = buildList {
                if (page != null && selected == AccountCollection.PLAYLISTS &&
                    serverEntries.none { it.kind == CatalogKind.PLAYLIST && it.id == YtmLikedSongs.id }) add(YtmLikedSongs)
                addAll(serverEntries)
            }.distinctBy { it.kind to it.id }
            if (!loading && error == null && entries.isEmpty()) {
                KasaneEmptyState(
                    icon = KasaneIcons.Library,
                    title = "No saved items yet",
                    subtitle = "Collections you save on YouTube Music appear here.",
                )
            }
            val pinned = if (entries.firstOrNull()?.id == YtmLikedSongs.id) 1 else 0
            val shown = remember(entries, query, sort) { entries.arranged(query, sort, { it.title }, { it.displaySubtitle }, pinned) }
            if (entries.isNotEmpty()) cord.kasane.ui.library.LibraryToolbar(query, { query = it }, sort, { sortName = it.name }, layout, onLayout, "Search this list")
            if (entries.isNotEmpty() && shown.isEmpty()) StudioText("Nothing matches \"${query.trim()}\"", Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = Studio.type.body.copy(color = Studio.colors.inkSecondary))
            if (layout == cord.kasane.ui.library.LibraryLayout.Grid) androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                androidx.compose.foundation.lazy.grid.GridCells.Adaptive(148.dp), Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                gridItems(shown, key = { "${it.kind}:${it.id}" }) { item ->
                    var menuOpen by remember { mutableStateOf(false) }
                    val track = item.track()
                    cord.kasane.studio.brand.StudioShelfItem(
                        item.title, item.displaySubtitle, 148.dp, { onOpen(item) }, onLongPress = { menuOpen = true },
                        coverImage = {
                            if (item.id == YtmLikedSongs.id && item.artwork.isNullOrBlank()) cord.kasane.ui.components.LikedSongsArtwork(Modifier.fillMaxSize(), androidx.compose.ui.graphics.RectangleShape)
                            else TrackArtwork(item.artwork, Modifier.fillMaxSize(), shape = androidx.compose.ui.graphics.RectangleShape, minPixels = 360)
                        },
                    )
                    if (track == null) CollectionContextMenu(item, menuOpen, { menuOpen = false })
                }
            } else LazyColumn(state = androidx.compose.foundation.lazy.rememberLazyListState(), modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(shown, key = { "${it.kind}:${it.id}" }) { item ->
                    val track = item.track()
                    if (track != null) TrackRow(track, onClick = { onOpen(item) },
                        onAddToQueue = { onQueue(track) }, isFavorite = false, onToggleFavorite = null)
                    else {
                        var menuOpen by remember { mutableStateOf(false) }
                        val menuEntries = rememberCollectionMenuEntries(item)
                        val gestureMod = if (menuEntries.isNotEmpty()) {
                            Modifier.trackGestures(menuEntries, "Open ${item.title}", { onOpen(item) }, { menuOpen = true })
                        } else {
                            Modifier.clickable { onOpen(item) }
                        }
                        Box {
                            Row(
                                Modifier.fillMaxWidth().then(gestureMod).padding(start = 16.dp, end = if (menuEntries.isNotEmpty()) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                            ) {
                                if (item.artwork.isNullOrBlank() && item.id == YtmLikedSongs.id) {
                                    cord.kasane.ui.components.LikedSongsArtwork(Modifier.size(52.dp), RoundedCornerShape(8.dp))
                                } else Box(Modifier.size(52.dp).background(Studio.colors.control, RoundedCornerShape(8.dp)), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                    if (!item.artwork.isNullOrBlank()) TrackArtwork(item.artwork, Modifier.fillMaxSize())
                                    else StudioIcon(KasaneIcons.Library, Studio.colors.inkSecondary)
                                }
                                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                    StudioText(item.title, style = Studio.type.title, maxLines = 1)
                                    StudioText(item.displaySubtitle,
                                        color = Studio.colors.inkSecondary, style = Studio.type.small.copy(color = Studio.colors.inkSecondary), maxLines = 1)
                                }
                                if (menuEntries.isNotEmpty()) {
                                    StudioIconButton(KasaneIcons.MoreVert, "More options for ${item.title}", { menuOpen = true }, modifier = Modifier.size(48.dp), tint = Studio.colors.inkSecondary)
                                } else {
                                    StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary)
                                }
                            }
                            CollectionContextMenu(item, menuOpen, { menuOpen = false })
                        }
                    }
                }
                if (page?.continuation != null && entries.size < 2000) item {
                    StudioButton("Load more", {
                        val current = page ?: return@StudioButton
                        val ticket = generation
                        val collection = selected
                        loading = true
                        scope.launch {
                            try {
                                val next = if (cachedCatalog != null && session != null)
                                    cachedCatalog.library(scopeKey, session, collection, null, current.continuation)
                                else provider.collection(collection, current.continuation)
                                if (ticket != generation) return@launch
                                page = if (cachedCatalog != null) next else current.copy(
                                    shelves = (current.shelves + next.shelves).groupBy { it.title }.map { (title, shelves) ->
                                        CatalogShelf(title, shelves.flatMap { it.items }.distinctBy { it.kind to it.id })
                                    }, continuation = next.continuation?.takeUnless { it == current.continuation })
                            } catch (e: CancellationException) { throw e }
                            catch (e: cord.kasane.music.auth.SessionExpiredException) { onExpired() }
                            catch (e: Exception) { if (ticket == generation) error = e.message ?: "Could not load more items." }
                            finally { if (ticket == generation) loading = false }
                        }
                    }, kind = StudioButtonKind.Quiet, enabled = !loading)
                }
            }
        }
    }
    }
}

@androidx.compose.ui.tooling.preview.Preview(showBackground = true, widthDp = 390, heightDp = 500)
@Composable
fun AccountLibraryGuestPreview() {
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            val previewProvider = remember { object : AccountLibraryProvider {
                override suspend fun collection(collection: AccountCollection, continuation: String?) =
                    CatalogPage("", "", null, emptyList())
                override suspend fun playlist(playlistId: String, continuation: String?) = CatalogPage("", "", null, emptyList())
                override suspend fun setLiked(videoId: String, liked: Boolean) = Unit
            } }
            AccountLibraryScreen(AccountState.Guest, previewProvider, {}, {}, {}, {}, Modifier.fillMaxSize())
        }
    }
}
