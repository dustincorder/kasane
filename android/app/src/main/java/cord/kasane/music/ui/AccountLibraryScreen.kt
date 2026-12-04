package cord.kasane.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MoreVert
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
@OptIn(ExperimentalMaterial3Api::class)
fun AccountLibraryScreen(state: AccountState, provider: AccountLibraryProvider, onSignIn: () -> Unit,
    onOpen: (CatalogItem) -> Unit, onQueue: (Track) -> Unit, onExpired: () -> Unit,
    modifier: Modifier = Modifier, cachedCatalog: CachedCatalogRepository? = null,
    session: AccountSession? = null, onRefreshState: ((Boolean) -> Unit)? = null,
    selected: AccountCollection = AccountCollection.PLAYLISTS, onRefresh: (() -> Unit)? = null) {
    var page by remember { mutableStateOf<CatalogPage?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }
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
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing = loading && page != null, onRefresh = { revision++ }, modifier = modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        if (state !is AccountState.SignedIn) {
            Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                KasaneEmptyState(
                    icon = Icons.Default.LibraryMusic,
                    title = "Sign in to see your library",
                    subtitle = "Sync your YouTube Music playlists, albums, and followed artists. Saved music and local history stay available anytime.",
                    actionLabel = "Sign in",
                    onAction = onSignIn,
                )
            }
        } else {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp), color = MaterialTheme.colorScheme.primary)
            error?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp)); TextButton(onClick = { revision++ }) { Text("Retry") } }
            val serverEntries = page?.shelves?.flatMap { it.items }.orEmpty()
            // The system liked-songs playlist is pinned first, per SCREEN_SPEC §6 — same as desktop.
            val entries = buildList {
                if (page != null && selected == AccountCollection.PLAYLISTS &&
                    serverEntries.none { it.kind == CatalogKind.PLAYLIST && it.id == YtmLikedSongs.id }) add(YtmLikedSongs)
                addAll(serverEntries)
            }.distinctBy { it.kind to it.id }
            if (!loading && error == null && entries.isEmpty()) {
                KasaneEmptyState(
                    icon = Icons.Default.LibraryMusic,
                    title = "No saved items yet",
                    subtitle = "Collections you save on YouTube Music appear here.",
                )
            }
            LazyColumn(state = androidx.compose.foundation.lazy.rememberLazyListState(), modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(entries, key = { "${it.kind}:${it.id}" }) { item ->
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
                                } else Box(Modifier.size(52.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp)), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                    if (!item.artwork.isNullOrBlank()) TrackArtwork(item.artwork, Modifier.fillMaxSize())
                                    else Icon(Icons.Default.LibraryMusic, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                    Text(item.displaySubtitle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmallMuted, maxLines = 1)
                                }
                                if (menuEntries.isNotEmpty()) {
                                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "More options for ${item.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                } else {
                                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            CollectionContextMenu(item, menuOpen, { menuOpen = false })
                        }
                    }
                }
                if (page?.continuation != null && entries.size < 2000) item {
                    TextButton(enabled = !loading, onClick = {
                        val current = page ?: return@TextButton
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
                    }) { Text("Load more") }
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
        Surface(color = MaterialTheme.colorScheme.background) {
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
