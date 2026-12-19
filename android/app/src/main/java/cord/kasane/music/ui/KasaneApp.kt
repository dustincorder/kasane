package cord.kasane.music.ui
import cord.kasane.ui.icons.KasaneIcons

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import cord.kasane.music.KasaneApplication
import cord.kasane.music.auth.AccountSession
import cord.kasane.music.auth.AccountChannel
import cord.kasane.music.auth.AccountState
import cord.kasane.music.auth.CapturedWebSession
import cord.kasane.music.data.LocalDataExporter
import cord.kasane.music.model.HistoryEntity
import cord.kasane.music.model.Track
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.provider.accountHistory
import cord.kasane.music.provider.lyrics
import cord.kasane.music.ui.components.*
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.theme.*
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
/** The track-menu gate must match `remoteActive`: a target only routes remotely while a
 *  state frame for it is actually shown — a stale/adopted target alone must not eat taps. */
private fun remoteShows(remote: cord.kasane.music.connect.RemoteController): Boolean =
    remote.target.value?.let { remote.displayFrames.value[it] != null } == true

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun KasaneApp(app: KasaneApplication) {
    val account by app.accountRepository.state.collectAsState()
    val session = app.accountRepository.session().takeIf { account is AccountState.SignedIn }
    val cloud = remember(session) { session?.let { captured ->
        val scopeKey = cord.kasane.music.data.CatalogCache.accountScope(captured)
        suspend fun invalidateLikes() {
            try { app.cachedCatalog.playlistChanged(scopeKey, "LM") }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Remote success remains success if local metadata refresh fails. */ }
        }
        cord.kasane.music.provider.CloudLikes(
            read = { id -> app.ytProvider.catalog.likeState(captured, id) },
            write = { id, liked -> app.ytProvider.catalog.setLikedFor(captured, id, liked); invalidateLikes() },
            writeDislike = { id, disliked -> app.ytProvider.catalog.setDislikedFor(captured, id, disliked); invalidateLikes() })
    } }
    val playlists = remember(session) { session?.let { captured ->
        cord.kasane.music.provider.PlaylistPicker(captured, app.ytProvider.catalog,
            onAdded = { id -> app.cachedCatalog.playlistChanged(cord.kasane.music.data.CatalogCache.accountScope(captured), id) })
    } }
    DisposableEffect(playlists) { onDispose { playlists?.close() } }
    LaunchedEffect(cloud, session) {
        if (cloud != null && session != null) {
            val scopeKey = cord.kasane.music.data.CatalogCache.accountScope(session, (account as? AccountState.SignedIn)?.identity)
            try {
                app.cachedCatalog.cached(scopeKey, "playlist:VLLM")?.page?.tracks?.let { tracks -> cloud.seedLiked(tracks.map { it.id }) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (_: Exception) { /* Optional hints must not prevent fresh per-track status loading. */ }
        }
    }
    DisposableEffect(cloud) { onDispose { cloud?.close() } }
    val cloudVisible = cloud?.takeIf { !app.settings.offlineOnly.value }
    CompositionLocalProvider(cord.kasane.music.ui.components.LocalCloudLikes provides cloudVisible,
        cord.kasane.music.ui.components.LocalPlaylistPicker provides playlists,
        cord.kasane.music.ui.components.LocalTrackActions provides cord.kasane.music.ui.components.TrackActions(
            play = { t -> app.remote.value?.takeIf { remoteShows(it) && !t.isLocal }?.playTrack(t) ?: app.playbackManager.playTrack(t) },
            next = { t -> app.remote.value?.takeIf { remoteShows(it) && !t.isLocal }?.playNext(t) ?: app.playbackManager.playNextInQueue(t) },
            queue = { t -> app.remote.value?.takeIf { remoteShows(it) && !t.isLocal }?.addToQueue(t) ?: app.playbackManager.addToQueue(t) },
            radio = { t -> app.remote.value?.takeIf { remoteShows(it) && !t.isLocal }?.playTrack(t) ?: app.playbackManager.startRadio(t) })) { KasaneContent(app) }
}

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
private fun KasaneContent(app: KasaneApplication) {
    val themeMode by app.settings.themeMode.collectAsState()
    val accentSource by app.settings.accentSource.collectAsState()
    val accentArgb by app.settings.accentColor.collectAsState()
    val monetStyle by app.settings.monetStyle.collectAsState()
    val tintSurfaces by app.settings.tintSurfaces.collectAsState()
    val pureBlack by app.settings.pureBlack.collectAsState()
    KasaneTheme(
        mode = themeMode,
        accentSource = accentSource,
        accentColor = androidx.compose.ui.graphics.Color(accentArgb),
        monetStyle = monetStyle,
        tintSurfaces = tintSurfaces,
        pureBlack = pureBlack,
    ) {
        val playbackState by app.playbackManager.uiState.collectAsState()
        val remote by app.remote.collectAsState()
        val remoteTarget by remote?.target?.collectAsState() ?: remember { mutableStateOf(null as String?) }
        val remoteStates by remote?.displayFrames?.collectAsState()
            ?: remember { mutableStateOf(emptyMap<String, cord.kasane.music.connect.Frame.State>()) }
        val remoteDevices by remote?.manager?.devices?.collectAsState()
            ?: remember { mutableStateOf(emptyList<cord.kasane.music.connect.ConnectDeviceView>()) }
        val remotePrompts by remote?.manager?.prompts?.collectAsState()
            ?: remember { mutableStateOf(emptyList<cord.kasane.music.connect.ConnectPairingPrompt>()) }
        val remoteFrame = remoteTarget?.let(remoteStates::get)
        val remoteActive = remote != null && remoteFrame != null
        val remoteName = remoteTarget?.let { id -> remoteDevices.firstOrNull { it.id == id }?.name }
        val displayedState = if (remoteActive) remote!!.project(remoteFrame!!) else playbackState
        var showDevices by remember { mutableStateOf(false) }

        fun routePlayTrack(t: Track) {
            if (remoteActive && !t.isLocal) remote!!.playTrack(t) else app.playbackManager.playTrack(t)
        }
        fun routeAddToQueue(t: Track) {
            if (remoteActive && !t.isLocal) remote!!.addToQueue(t) else app.playbackManager.addToQueue(t)
        }
        fun routePlayList(tracks: List<Track>, shuffle: Boolean) {
            val target = remoteTarget
            if (remoteActive && target != null) remote!!.playTracksRemotely(target, tracks, shuffle)
            else app.playbackManager.playTracks(tracks, shuffle)
        }
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        // Transient app notices ride the themed snackbar slot — never a system Toast.
        var appNotice by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(appNotice) { if (appNotice != null) { kotlinx.coroutines.delay(4_000); appNotice = null } }
        // One-time notice when a previous run left a captured crash behind.
        LaunchedEffect(Unit) {
            if (app.diagnostics.uiState.value.pendingCrashes > 0) {
                appNotice = "Kasane closed unexpectedly — a crash report is saved in Settings"
            }
        }
        var importUiState by remember { mutableStateOf<cord.kasane.music.locallibrary.ImportUiState>(cord.kasane.music.locallibrary.ImportUiState.Idle) }
        val localTracks by app.localLibrary.tracks.collectAsState()
        // After any import: queue the new files for audio analysis — local files decode straight
        // from disk, the perfect candidates for the offline pipeline.
        fun submitLocalAnalysis() {
            // Reads the manager flow directly — the compose snapshot can lag a frame behind
            // the just-finished import and the analysis jobs would silently never fire.
            app.localLibrary.tracks.value.forEach { t ->
                t.streamUri?.let { path -> app.analysisController.analyzeLocalFile(t.id, java.io.File(path)) }
            }
        }
        val importFilesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (!uris.isNullOrEmpty()) scope.launch {
                importUiState = cord.kasane.music.locallibrary.ImportUiState.Running
                val result = app.localLibrary.importFiles(context.contentResolver, uris)
                importUiState = cord.kasane.music.locallibrary.ImportUiState.Done(result)
                submitLocalAnalysis()
            }
        }
        val importFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) scope.launch {
                importUiState = cord.kasane.music.locallibrary.ImportUiState.Running
                val result = app.localLibrary.importTree(context.contentResolver, uri)
                importUiState = cord.kasane.music.locallibrary.ImportUiState.Done(result)
                submitLocalAnalysis()
            }
        }
        val importZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                importUiState = cord.kasane.music.locallibrary.ImportUiState.Running
                val result = app.localLibrary.importZip(context.contentResolver, uri)
                importUiState = cord.kasane.music.locallibrary.ImportUiState.Done(result)
                submitLocalAnalysis()
            }
        }
        val exportLocalData = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val favoritesSnapshot = app.database.trackDao().getFavoritesForExport()
                        val historySnapshot = app.database.trackDao().getHistoryForExport()
                        val json = LocalDataExporter.encode(favoritesSnapshot, historySnapshot,
                            preferences = mapOf("autoplay" to app.settings.autoplayFlow.value.toString()))
                        context.contentResolver.openOutputStream(uri, "w")?.bufferedWriter()?.use { it.write(json) }
                            ?: error("Could not open the selected file.")
                    }
                }
                val message = if (result.isSuccess) "Kasane local data exported." else "Could not export local data."
                appNotice = message
            }
        }
        val focusManager = LocalFocusManager.current
        var showLoginDialog by remember { mutableStateOf(false) }
        var loginChannels by remember { mutableStateOf<List<AccountChannel>?>(null) }
        var capturedLogin by remember { mutableStateOf<CapturedWebSession?>(null) }
        var loginError by remember { mutableStateOf<String?>(null) }
        var checkingLoginChannels by remember { mutableStateOf(false) }
        val startWebSessionLogin: () -> Unit = {
            loginChannels = null
            capturedLogin = null
            loginError = null
            app.accountRepository.beginSignIn()
            showLoginDialog = true
        }

        var selectedTab by rememberSaveable { mutableStateOf(0) } // Home / Search / Library
        val playerSheet = rememberPlayerSheetState()
        val isNowPlayingOpen = playerSheet.isExpanded
        var previousExpansion by remember { mutableStateOf(isNowPlayingOpen) }
        LaunchedEffect(isNowPlayingOpen) {
            if (previousExpansion != isNowPlayingOpen) {
                previousExpansion = isNowPlayingOpen
                cord.kasane.music.diagnostics.NightlyTrace.transition(isNowPlayingOpen)
            }
        }
        LaunchedEffect(playbackState.isLoading, playbackState.currentTrack?.id) {
            if (playbackState.isLoading && cord.kasane.music.diagnostics.NightlyTrace.active()) {
                for (seconds in listOf(5, 15, 45)) {
                    kotlinx.coroutines.delay(when (seconds) { 5 -> 5000L; 15 -> 10000L; else -> 30000L })
                    cord.kasane.music.diagnostics.NightlyTrace.record(
                        "loading seconds=$seconds offlineOnly=${app.settings.offlineOnly.value} local=${playbackState.currentTrack?.isLocal}")
                }
            }
        }
        var showQueue by remember { mutableStateOf(false) }
        var navBarHeightPx by remember { mutableIntStateOf(0) }

        val screenState = rememberSaveableStateHolder()
        var libraryOnline by rememberSaveable { mutableStateOf(false) }
        var libraryFilter by rememberSaveable { mutableStateOf("All") }
        val libraryHistory = libraryFilter == "History"
        // Each section keeps its own detail stack so switching tabs never loses a place.
        var detailStacks by remember { mutableStateOf(List(3) { emptyList<CatalogItem>() }) }
        val detailStack = detailStacks[selectedTab]
        val setDetailStack: (List<CatalogItem>) -> Unit = { stack ->
            detailStacks = detailStacks.mapIndexed { i, s -> if (i == selectedTab) stack else s }
        }
        var homeShelves by remember { mutableStateOf<List<CatalogShelf>>(emptyList()) }
        var showSettings by remember { mutableStateOf(false) }
        var showProfile by remember { mutableStateOf(false) }
        var showDownloads by remember { mutableStateOf(false) }
        var showConnectSettings by remember { mutableStateOf(false) }
        var pendingSave by remember { mutableStateOf<List<Track>?>(null) }
        val offlineOnly by app.settings.offlineOnly.collectAsState()
        val recentSearches by app.searchHistory.recent.collectAsState()
        val offlineRecords by app.offline.all.collectAsState(initial = emptyList())
        val savedCount = remember(offlineRecords) { offlineRecords.count { it.pinned && it.audioState == cord.kasane.music.offline.AudioState.SAVED } }
        val offlineBadges = remember(offlineRecords) {
            offlineRecords.mapNotNull { record ->
                val badge = when (record.audioState) {
                    cord.kasane.music.offline.AudioState.SAVED -> cord.kasane.music.ui.components.OfflineBadge.SAVED
                    cord.kasane.music.offline.AudioState.QUEUED, cord.kasane.music.offline.AudioState.DOWNLOADING -> cord.kasane.music.ui.components.OfflineBadge.DOWNLOADING
                    cord.kasane.music.offline.AudioState.FAILED -> if (record.pinned) cord.kasane.music.ui.components.OfflineBadge.FAILED else null
                    cord.kasane.music.offline.AudioState.CACHED -> null
                }
                badge?.let { record.videoId to it }
            }.toMap()
        }
        val runSave: (List<Track>) -> Unit = { tracks ->
            scope.launch {
                val summary = app.offline.save(tracks)
                val message = when {
                    summary.queued > 0 -> "Saving ${summary.queued} song${if (summary.queued == 1) "" else "s"} offline" +
                        (summary.blockedBy?.let { " · $it" } ?: "")
                    summary.alreadySaved > 0 -> "Already saved offline."
                    else -> "These tracks cannot be saved offline."
                }
                appNotice = message
            }
        }
        val offlineActions = remember(app) { cord.kasane.music.ui.components.OfflineActions(
            save = { tracks -> if (app.settings.offlineNoticeAccepted.value) runSave(tracks) else pendingSave = tracks },
            remove = app.offline::remove, retry = app.offline::retry) }
        pendingSave?.let { tracks ->
            AlertDialog(
                onDismissRequest = { pendingSave = null },
                title = { Text("Save offline") },
                text = { Text("Saved audio stays inside Kasane. It is not exported or shared. Whether a track can be saved depends on YouTube: some tracks stream in formats that cannot be stored, and saved copies may stop working if YouTube or its terms change. Only save music you are allowed to keep offline; Kasane does not grant any download rights.") },
                confirmButton = { TextButton(onClick = { app.settings.acceptOfflineNotice(); pendingSave = null; runSave(tracks) }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { pendingSave = null }) { Text("Cancel") } })
        }
        // Likes are YTM-synced ratings only — there is no local favorites system.
        val cloud = cord.kasane.music.ui.components.LocalCloudLikes.current
        LaunchedEffect(cloud) { cloud?.errors?.collect { appNotice = it } }
        val likeStates by (cloud?.states ?: kotlinx.coroutines.flow.MutableStateFlow(emptyMap<String, cord.kasane.music.provider.CloudLikeState>())).collectAsState()
        val likedIds = remember(likeStates) { likeStates.filterValues { it == cord.kasane.music.provider.CloudLikeState.LIKED }.keys }
        val allHistory by app.database.trackDao().getRecentHistory(300).collectAsState(initial = emptyList())
        // Guest and account histories never mix: the visible list matches the current session state.
        val historyOwner = if (app.accountRepository.session() != null) "account" else "guest"
        val history = remember(allHistory, historyOwner) { allHistory.filter { it.owner == historyOwner } }
        val monthAgo = remember { System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000 }
        val topPlayed by remember { app.database.trackDao().topPlayed(monthAgo) }.collectAsState(initial = emptyList())
        val recentlySaved by remember(offlineOnly) {
            app.database.trackDao().recentlySaved(if (offlineOnly) Int.MAX_VALUE else 20)
        }.collectAsState(initial = emptyList())
        // Home feed recommendations from YouTube Music
        var homeRecommendations by remember { mutableStateOf<List<Track>>(emptyList()) }
        var isHomeLoading by remember { mutableStateOf(false) }
        var isHomeRefreshing by remember { mutableStateOf(false) }

        var homeError by remember { mutableStateOf<String?>(null) }
        var homeRevision by remember { mutableIntStateOf(0) }
        var handledHomeRevision by remember { mutableIntStateOf(0) }
        val accountState by app.accountRepository.state.collectAsState()
    val sessionMood by app.profileManager.sessionMood.collectAsState()
    var showMoodSheet by remember { mutableStateOf(false) }
        val catalogScope = remember(accountState, app.accountRepository.session()) {
            cord.kasane.music.data.CatalogCache.accountScope(
                app.accountRepository.session(), (accountState as? AccountState.SignedIn)?.identity)
        }
        val collectionActions = remember(app, accountState, catalogScope, offlineOnly, remoteActive, remoteTarget) {
            suspend fun loadCollection(item: CatalogItem, allPages: Boolean): Pair<cord.kasane.music.model.CatalogPage, List<Track>>? {
                val activeSession = app.accountRepository.session().takeIf { accountState is AccountState.SignedIn }
                val accountPlaylist = item.kind == cord.kasane.music.model.CatalogKind.PLAYLIST && activeSession != null
                val first = runCatching {
                    if (accountPlaylist) app.cachedCatalog.library(catalogScope, activeSession!!, cord.kasane.music.provider.AccountCollection.PLAYLISTS, item.id)
                    else app.cachedCatalog.browse(catalogScope, item.id)
                }.getOrNull() ?: return null
                var combined = first
                var guard = 0
                while (allPages && item.kind == cord.kasane.music.model.CatalogKind.PLAYLIST && combined.continuation != null && guard++ < 20) {
                    val token = combined.continuation ?: break
                    val next = runCatching {
                        if (accountPlaylist) app.cachedCatalog.library(catalogScope, activeSession!!, cord.kasane.music.provider.AccountCollection.PLAYLISTS, item.id, token)
                        else app.cachedCatalog.browse(catalogScope, item.id, token)
                    }.getOrNull() ?: break
                    if (next.tracks.size <= combined.tracks.size && next.continuation == token) break
                    combined = next
                }
                val cover = if (item.kind == cord.kasane.music.model.CatalogKind.ALBUM) combined.artwork ?: item.artwork else null
                val tracks = combined.tracks.map { t -> if (t.thumbnailUri.isNullOrBlank() && !cover.isNullOrBlank()) t.copy(thumbnailUri = cover) else t }
                return combined to tracks
            }
            fun runWithCollection(item: CatalogItem, allPages: Boolean, verb: String, act: (cord.kasane.music.model.CatalogPage, List<Track>) -> Unit) {
                if (offlineOnly) { appNotice = "Offline Only is on — cloud collections cannot load."; return }
                scope.launch {
                    val (page, tracks) = loadCollection(item, allPages) ?: run {
                        appNotice = "Could not load ${item.kind.label.removeSuffix("s").lowercase()}. Check your connection."
                        return@launch
                    }
                    if (tracks.isEmpty()) { appNotice = "Nothing to $verb here yet."; return@launch }
                    act(page, tracks)
                }
            }
            cord.kasane.music.ui.components.CollectionActions(
                offlineOnly = offlineOnly,
                play = { item -> runWithCollection(item, allPages = false, verb = "play") { _, tracks -> routePlayList(tracks, false) } },
                shuffle = { item -> runWithCollection(item, allPages = false, verb = "shuffle") { _, tracks -> routePlayList(tracks, true) } },
                playNext = if (remoteActive) null else ({ item ->
                    runWithCollection(item, allPages = true, verb = "queue") { _, tracks ->
                        app.playbackManager.playAllNext(tracks)
                        appNotice = "Playing ${tracks.size} tracks next"
                    }
                }),
                addToQueue = if (remoteActive) null else ({ item ->
                    runWithCollection(item, allPages = true, verb = "queue") { _, tracks ->
                        app.playbackManager.addAllToQueue(tracks)
                        appNotice = "Added ${tracks.size} tracks to the queue"
                    }
                }),
                startRadio = { item ->
                    runWithCollection(item, allPages = false, verb = "play") { page, tracks ->
                        val seed = page.radioVideoId?.let { id -> Track(id, page.title.ifBlank { item.title }, item.subtitle) } ?: tracks.first()
                        if (remoteActive && !seed.isLocal) remote!!.playTrack(seed) else app.playbackManager.startRadio(seed)
                    }
                },
                saveOffline = { item ->
                    runWithCollection(item, allPages = true, verb = "save") { _, tracks ->
                        offlineActions.save(tracks)
                    }
                },
            )
        }
        LaunchedEffect(accountState) {
            if (accountState is AccountState.SignedIn) libraryOnline = true
        }
        var remoteHistory by remember { mutableStateOf<cord.kasane.music.model.CatalogPage?>(null) }
        LaunchedEffect(libraryHistory, accountState, catalogScope) {
            val session = app.accountRepository.session()
            if (!libraryHistory || accountState !is AccountState.SignedIn || session == null) {
                remoteHistory = null; return@LaunchedEffect
            }
            remoteHistory = try {
                app.cachedCatalog.refresh(catalogScope, "browse:FEmusic_history") {
                    app.ytProvider.catalog.accountHistory(session)
                }
            } catch (_: Exception) {
                app.cachedCatalog.cached(catalogScope, "browse:FEmusic_history")?.page
            }
        }
        var activeHomeScope by remember { mutableStateOf<String?>(null) }
        var homeChips by remember { mutableStateOf<List<cord.kasane.music.model.CatalogChip>>(emptyList()) }
        var selectedChip by remember { mutableStateOf<String?>(null) }
        var chipShelves by remember { mutableStateOf<List<CatalogShelf>>(emptyList()) }
        var chipContinuation by remember { mutableStateOf<String?>(null) }
        var chipLoading by remember { mutableStateOf(false) }
        var chipLoadingMore by remember { mutableStateOf(false) }
        var chipError by remember { mutableStateOf<String?>(null) }
        var homeContinuation by remember { mutableStateOf<String?>(null) }
        var isHomeLoadingMore by remember { mutableStateOf(false) }
        val seenHomeTokens = remember { mutableSetOf<String>() }
        val seenChipTokens = remember { mutableSetOf<String>() }
        // Artist and album links for Now Playing: fetched once per song when playback did not already bring them.
        val currentTrackId = playbackState.currentTrack?.takeIf { !it.isLocal }?.id
        val knownLinks by app.ytProvider.catalog.trackLinks.collectAsState()
        LaunchedEffect(currentTrackId, offlineOnly) {
            val id = currentTrackId ?: return@LaunchedEffect
            if (offlineOnly || knownLinks.containsKey(id) || !id.matches(Regex("[A-Za-z0-9_-]{11}"))) return@LaunchedEffect
            try { app.ytProvider.catalog.loadTrackLinks(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        val offlinePack = if (offlineOnly) app.neural.state.collectAsState().value else null
        val offlineProfile = if (offlineOnly) app.profileManager.profile.collectAsState().value else null
        val homeSections = if (!offlineOnly) remember(homeShelves, chipShelves, selectedChip) {
            HomeComposer.build(if (selectedChip != null) chipShelves else homeShelves, emptyList(), emptyList(), false)
        } else androidx.compose.runtime.produceState<List<HomeSection>>(emptyList(), topPlayed, history, recentlySaved,
            offlinePack?.enabled, offlinePack?.count, offlineProfile, sessionMood, likedIds, localTracks) {
            value = withContext(Dispatchers.Default) {
                val collection = (recentlySaved + localTracks).distinctBy { it.id }
                val nowMs = System.currentTimeMillis()
                // Signals for the offline recommender: plays/recency from Room stats and history,
                // addedAt from the saved records' first appearance, likes from the cloud mirror.
                // Room has no skips column — the signal stays zero until the schema grows one.
                val lastPlayed = history.groupBy { it.trackId }.mapValues { e -> e.value.maxOf { it.playedAt } }
                val recSignals = topPlayed.associate { stat ->
                    stat.trackId to cord.kasane.music.recommend.TrackSignal(stat.trackId, plays = stat.plays,
                        lastPlayedAt = stat.lastPlayed, liked = stat.trackId in likedIds)
                }
                val signals = recSignals + collection.filter { it.id !in recSignals }.associate {
                    it.id to cord.kasane.music.recommend.TrackSignal(it.id, lastPlayedAt = lastPlayed[it.id] ?: 0L,
                        liked = it.id in likedIds)
                }
                HomeComposer.build(emptyList(), history, collection, true, signals = signals, now = nowMs,
                    taste = app.profileManager.taste())
            }
        }.value
        // A mood chip is a real YouTube Music request: the feed for that mood replaces Home until it is cleared.
        LaunchedEffect(selectedChip, accountState, offlineOnly) {
            val params = selectedChip
            chipShelves = emptyList(); chipContinuation = null; chipError = null; seenChipTokens.clear()
            if (params == null || offlineOnly) { chipLoading = false; return@LaunchedEffect }
            chipLoading = true
            try {
                val first = app.ytProvider.catalog.homeFiltered(app.accountRepository.session(), params)
                chipShelves = first.shelves
                chipContinuation = first.continuation
                // Eagerly fetch batch 2 when initial mood response has <= 5 shelves so Home feels full immediately.
                val firstToken = first.continuation
                if (first.shelves.size <= 5 && firstToken != null && seenChipTokens.add(firstToken)) {
                    runCatching { app.ytProvider.catalog.homeContinuation(app.accountRepository.session(), firstToken) }
                        .getOrNull()?.let { second ->
                            if (second.shelves.isNotEmpty()) chipShelves = chipShelves + second.shelves
                            chipContinuation = second.continuation?.takeIf { it !in seenChipTokens && second.shelves.isNotEmpty() }
                        }
                }
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { chipError = "Couldn't load this mood. Check your connection and try again." }
            finally { chipLoading = false }
        }
        LaunchedEffect(homeRevision, accountState, catalogScope, offlineOnly) {
            if (activeHomeScope != catalogScope) {
                activeHomeScope = catalogScope
                homeShelves = emptyList()
                homeRecommendations = emptyList()
                homeContinuation = null
                seenHomeTokens.clear()
            }
            val saved = app.catalogCache.read(catalogScope, cord.kasane.music.data.CachedCatalogRepository.HOME_KEY)
            if (saved != null) {
                homeShelves = saved.page.shelves
                homeRecommendations = saved.page.tracks
                homeContinuation = saved.page.continuation
                if (saved.page.chips.isNotEmpty()) homeChips = saved.page.chips
            }
            // Offline Only: the saved feed and local sections are all Home shows; never touch the network.
            if (offlineOnly) { isHomeLoading = false; isHomeRefreshing = false; homeError = null; handledHomeRevision = homeRevision; return@LaunchedEffect }
            val isStale = saved == null || System.currentTimeMillis() - saved.updatedAt >= cord.kasane.music.data.CachedCatalogRepository.HOME_TTL_MS
            val shouldRefresh = homeRevision != handledHomeRevision || isStale
            if (!shouldRefresh) {
                isHomeLoading = false; homeError = null
                val cachedToken = homeContinuation
                if (homeShelves.size <= 5 && cachedToken != null && seenHomeTokens.add(cachedToken)) {
                    runCatching { app.ytProvider.catalog.homeContinuation(app.accountRepository.session(), cachedToken) }
                        .getOrNull()?.let { second ->
                            if (second.shelves.isNotEmpty()) homeShelves = homeShelves + second.shelves
                            homeContinuation = second.continuation?.takeIf { it !in seenHomeTokens && second.shelves.isNotEmpty() }
                        }
                }
                return@LaunchedEffect
            }
            isHomeLoading = saved == null
            isHomeRefreshing = saved != null
            homeError = null
            seenHomeTokens.clear()
            try {
                val homePage = app.cachedCatalog.home(
                    catalogScope,
                    app.accountRepository.session(),
                    force = homeRevision != handledHomeRevision,
                ) ?: return@LaunchedEffect
                homeShelves = homePage.shelves
                homeRecommendations = homePage.tracks
                homeContinuation = homePage.continuation
                if (homePage.chips.isNotEmpty()) homeChips = homePage.chips
                val firstToken = homePage.continuation
                if (homePage.shelves.size <= 5 && firstToken != null && seenHomeTokens.add(firstToken)) {
                    runCatching { app.ytProvider.catalog.homeContinuation(app.accountRepository.session(), firstToken) }
                        .getOrNull()?.let { second ->
                            if (second.shelves.isNotEmpty()) homeShelves = homeShelves + second.shelves
                            homeContinuation = second.continuation?.takeIf { it !in seenHomeTokens && second.shelves.isNotEmpty() }
                        }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                homeError = "Recommendations unavailable. Check your connection and try again."
            } finally { isHomeLoading = false; isHomeRefreshing = false; handledHomeRevision = homeRevision }
        }
        val loadMoreHome: () -> Unit = {
            if (!offlineOnly) {
                if (selectedChip != null) {
                    val token = chipContinuation
                    if (token != null && !chipLoadingMore && seenChipTokens.size < 10 && seenChipTokens.add(token)) {
                        chipLoadingMore = true
                        scope.launch {
                            try {
                                val more = app.ytProvider.catalog.homeContinuation(app.accountRepository.session(), token)
                                if (more.shelves.isNotEmpty()) chipShelves = chipShelves + more.shelves
                                chipContinuation = more.continuation?.takeIf { it !in seenChipTokens && more.shelves.isNotEmpty() }
                            } catch (e: CancellationException) { throw e
                            } catch (_: Exception) { chipContinuation = null
                            } finally { chipLoadingMore = false }
                        }
                    }
                } else {
                    val token = homeContinuation
                    if (token != null && !isHomeLoadingMore && seenHomeTokens.size < 10 && seenHomeTokens.add(token)) {
                        isHomeLoadingMore = true
                        scope.launch {
                            try {
                                val more = app.ytProvider.catalog.homeContinuation(app.accountRepository.session(), token)
                                if (more.shelves.isNotEmpty()) homeShelves = homeShelves + more.shelves
                                homeContinuation = more.continuation?.takeIf { it !in seenHomeTokens && more.shelves.isNotEmpty() }
                            } catch (e: CancellationException) { throw e
                            } catch (_: Exception) { homeContinuation = null
                            } finally { isHomeLoadingMore = false }
                        }
                    }
                }
            }
        }
        if (showLoginDialog) {
            LaunchedEffect(Unit) { app.accountRepository.signInWindowOpen() }
            YtMusicLoginDialog(
                channels = loginChannels,
                isCheckingChannels = checkingLoginChannels,
                errorMessage = loginError,
                onCapture = { captured ->
                    capturedLogin = captured
                    loginChannels = null
                    loginError = null
                    checkingLoginChannels = true
                    scope.launch {
                        try {
                            val provisional = AccountSession(captured.cookie, captured.authUser,
                                captured.pageId, captured.dataSyncId?.substringBefore("||"),
                                captured.visitorData, captured.dataSyncId)
                            val channels = app.ytProvider.catalog.accountChannels(provisional)
                            if (channels.isEmpty()) loginError = "YouTube Music did not return a channel list. No account session was saved."
                            else loginChannels = channels
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { loginError = e.message ?: "Could not read YouTube channels. Check the connection and retry." }
                        finally { checkingLoginChannels = false }
                    }
                },
                onConfirmChannel = { channel ->
                    val captured = capturedLogin ?: return@YtMusicLoginDialog
                    val session = AccountSession(captured.cookie, captured.authUser,
                        channel.pageId ?: captured.pageId,
                        channel.dataSyncId?.substringBefore("||") ?: captured.dataSyncId?.substringBefore("||"),
                        captured.visitorData, channel.dataSyncId ?: captured.dataSyncId)
                    checkingLoginChannels = true
                    loginError = null
                    scope.launch {
                        app.accountRepository.accept(session)
                        val verified = app.accountRepository.state.value is AccountState.SignedIn
                        if (verified) {
                            app.settings.setSessionMode(cord.kasane.music.auth.SessionMode.ACCOUNT)
                            showLoginDialog = false
                            loginChannels = null
                            capturedLogin = null
                            clearYtMusicWebSession()
                        } else {
                            loginError = (app.accountRepository.state.value as? AccountState.Unavailable)?.message
                                ?: "The selected YouTube channel could not be verified. Try another channel."
                        }
                        checkingLoginChannels = false
                    }
                },
                onRetryChannels = {
                    val captured = capturedLogin
                    if (captured != null) {
                        checkingLoginChannels = true; loginError = null
                        scope.launch {
                            try {
                                val provisional = AccountSession(captured.cookie, captured.authUser, captured.pageId,
                                    captured.dataSyncId?.substringBefore("||"), captured.visitorData, captured.dataSyncId)
                                val channels = app.ytProvider.catalog.accountChannels(provisional)
                                if (channels.isEmpty()) loginError = "YouTube Music did not return a channel list."
                                else loginChannels = channels
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { loginError = e.message ?: "Could not read YouTube channels." }
                            finally { checkingLoginChannels = false }
                        }
                    }
                },
                onDismiss = {
                    showLoginDialog = false
                    loginChannels = null
                    capturedLogin = null
                    app.accountRepository.cancelSignIn()
                    clearYtMusicWebSession()
                },
            )
        }

        var predictiveBackProgress by remember { mutableFloatStateOf(0f) }
        // AndroidX supplies predictive progress and dispatches the same path for completed legacy Back.
        PredictiveBackHandler(enabled = isNowPlayingOpen || showSettings || showProfile || showDownloads || showConnectSettings ||
            detailStack.isNotEmpty() || (selectedTab == 2 && libraryFilter != "All") || selectedTab != 0) { progress ->
            try {
                progress.collect { event -> predictiveBackProgress = event.progress }
                predictiveBackProgress = 0f
            val navigation = navigationAfterBack(selectedTab, isNowPlayingOpen, detailStack.size)
            when {
                showDownloads && !isNowPlayingOpen -> showDownloads = false
                showSettings && !isNowPlayingOpen -> showSettings = false
                showConnectSettings && !isNowPlayingOpen -> showConnectSettings = false
                showProfile && !isNowPlayingOpen -> showProfile = false
                isNowPlayingOpen -> playerSheet.collapse()
                detailStack.isNotEmpty() -> setDetailStack(detailStack.take(navigation.detailDepth))
                selectedTab == 2 && libraryFilter != "All" -> { libraryFilter = "All"; libraryOnline = false }
                selectedTab != 0 -> {
                    focusManager.clearFocus()
                    selectedTab = navigation.selectedTab
                }
            }
            } catch (cancelled: CancellationException) {
                predictiveBackProgress = 0f
                throw cancelled
            }
        }

        val openCatalog: (CatalogItem) -> Unit = { entry ->
            entry.track()?.let { routePlayTrack(it) }
                ?: run { playerSheet.collapse(); setDetailStack(detailStack + entry) }
        }
        var showLyrics by remember { mutableStateOf(false) }
        var lyricsTrack by remember { mutableStateOf<Track?>(null) }
        var lyricsState by remember { mutableStateOf<cord.kasane.music.ui.components.LyricsState>(cord.kasane.music.ui.components.LyricsState.Loading) }
        // The sheet follows playback transitions only when it was opened for the track that
        // was playing at that moment — lyrics browsed from a context menu for another track
        // stay put (BR-2: a frozen sheet across transitions read as broken sync).
        var lyricsFollowPlayback by remember { mutableStateOf(false) }
        val openLyrics: (Track) -> Unit = { t ->
            lyricsFollowPlayback = playbackState.currentTrack?.id == t.id
            lyricsTrack = t
            lyricsState = cord.kasane.music.ui.components.LyricsState.Loading
            showLyrics = true
            scope.launch {
                lyricsState = try {
                    when (val r = app.lyrics.lyricsResolutionFor(t)) {
                        is cord.kasane.music.lyrics.LyricsResolution.Found -> cord.kasane.music.ui.components.LyricsState.Ready(r.document)
                        cord.kasane.music.lyrics.LyricsResolution.Absent -> cord.kasane.music.ui.components.LyricsState.Absent
                        is cord.kasane.music.lyrics.LyricsResolution.Unavailable -> cord.kasane.music.ui.components.LyricsState.Unavailable
                    }
                } catch (_: Exception) { cord.kasane.music.ui.components.LyricsState.Unavailable }
            }
        }
        CompositionLocalProvider(cord.kasane.music.ui.components.LocalTrackNavigation provides
            cord.kasane.music.ui.components.TrackNavigation(app.ytProvider.catalog.trackLinks, openCatalog),
            cord.kasane.music.ui.components.LocalOfflineBadges provides offlineBadges,
            cord.kasane.music.ui.components.LocalCurrentTrackId provides playbackState.currentTrack?.id,
            cord.kasane.music.ui.components.LocalTrackLyrics provides openLyrics,
            cord.kasane.music.ui.components.LocalAppNotice provides { message: String -> appNotice = message },
            cord.kasane.music.ui.components.LocalOfflineActions provides offlineActions,
            cord.kasane.music.ui.components.LocalCollectionActions provides collectionActions) {
        Box(Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.graphicsLayer {
                translationX = size.width * predictiveBackProgress * 0.08f
            },
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = {
                if (playbackState.errorMessage != null) {
                    Snackbar(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        action = {
                            Row {
                                TextButton(onClick = { app.playbackManager.retryPlayback() }) {
                                    Text("Retry", color = MaterialTheme.colorScheme.inversePrimary)
                                }
                                TextButton(onClick = { app.playbackManager.clearError() }) {
                                    Text("Dismiss", color = MaterialTheme.colorScheme.inversePrimary)
                                }
                            }
                        },
                        modifier = Modifier.padding(16.dp).padding(bottom = if (displayedState.currentTrack != null) 72.dp else 0.dp)
                    ) {
                        Text(playbackState.errorMessage!!)
                    }
                } else if (playbackState.noticeMessage != null) {
                    Snackbar(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        action = {
                            TextButton(onClick = { app.playbackManager.clearNotice() }) {
                                Text("Dismiss", color = MaterialTheme.colorScheme.inversePrimary)
                            }
                        },
                        modifier = Modifier.padding(16.dp).padding(bottom = if (displayedState.currentTrack != null) 72.dp else 0.dp)
                    ) {
                        Text(playbackState.noticeMessage!!)
                    }
                } else appNotice?.let { message ->
                    Snackbar(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        action = {
                            TextButton(onClick = { appNotice = null }) {
                                Text("Dismiss", color = MaterialTheme.colorScheme.inversePrimary)
                            }
                        },
                        modifier = Modifier.padding(16.dp).padding(bottom = if (displayedState.currentTrack != null) 72.dp else 0.dp)
                    ) {
                        Text(message)
                    }
                }
            },
            bottomBar = {
                Box(Modifier.onSizeChanged { navBarHeightPx = it.height }.graphicsLayer { translationY = playerSheet.progress.value * size.height }) {
                    val colors = MaterialTheme.colorScheme
                    Surface(
                        color = colors.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.navigationBarsPadding()) {
                            HorizontalDivider(color = colors.outlineVariant)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(60.dp)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val navItems = listOf(
                                    Triple(0, "Home", KasaneIcons.HomeFilled to KasaneIcons.Home),
                                    Triple(1, "Search", KasaneIcons.SearchFilled to KasaneIcons.Search),
                                    Triple(2, "Library", KasaneIcons.LibraryFilled to KasaneIcons.Library),
                                )
                                for ((tabIndex, label, icons) in navItems) {
                                    val isSelected = selectedTab == tabIndex && !showSettings && !showProfile && !showDownloads
                                    val itemShape = RoundedCornerShape(8.dp)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clip(itemShape)
                                            .background(if (isSelected) colors.surfaceContainerHigh else Color.Transparent)
                                            .then(
                                                if (isSelected) Modifier.border(1.dp, colors.outlineVariant, itemShape)
                                                else Modifier,
                                            )
                                            .clickable(
                                                role = androidx.compose.ui.semantics.Role.Tab,
                                                onClickLabel = label,
                                                onClick = {
                                                    if (tabIndex != 1) focusManager.clearFocus()
                                                    val navigation = navigationAfterTabSelection(tabIndex)
                                                    if (selectedTab == tabIndex) {
                                                        // Re-tap on the active section returns to its root; other sections keep their stacks.
                                                        setDetailStack(emptyList())
                                                        if (tabIndex == 2) { libraryOnline = false; libraryFilter = "All" }
                                                    } else {
                                                        selectedTab = navigation.selectedTab
                                                    }
                                                    showSettings = false
                                                    showProfile = false
                                                    showDownloads = false
                                                    showConnectSettings = false
                                                    playerSheet.collapse()
                                                },
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isSelected) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopCenter)
                                                    .padding(top = 2.dp)
                                                    .width(24.dp)
                                                    .height(2.dp)
                                                    .clip(RoundedCornerShape(1.dp))
                                                    .background(colors.primary),
                                            )
                                        }
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (isSelected) icons.first else icons.second,
                                                contentDescription = null,
                                                tint = if (isSelected) colors.primary else colors.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp),
                                            )
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                                color = if (isSelected) colors.onSurface else colors.onSurfaceVariant,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
          // consumeWindowInsets: the Scaffold already padded the status bar, so nested TopAppBars must not add it again.
          Column(Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).background(MaterialTheme.colorScheme.background)) {
            if (offlineOnly) Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(KasaneIcons.CloudOff, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text("Offline Only · playing saved and cached music", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    TextButton(onClick = { app.settings.setOfflineOnly(false) }) { Text("Turn off") }
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = if (displayedState.currentTrack != null) 76.dp else 0.dp)) {
                if (showConnectSettings) {
                    val connectOn by app.settings.connectEnabled.collectAsState()
                    cord.kasane.music.ui.components.ConnectDevicesScreen(remote, connectOn, app.settings::setConnectEnabled,
                        localName = remote?.manager?.localDeviceName ?: cord.kasane.music.connect.AndroidConnect.deviceName(app),
                        onBack = { showConnectSettings = false })
                } else if (showDownloads) {
                    // Saved bytes only exist on this device, so saved music always plays locally
                    // (a remote Connect target could not read this file anyway).
                    DownloadsScreen(app, onBack = { showDownloads = false },
                        onPlay = { tracks, index -> app.playbackManager.playTracksAt(tracks, index) })
                } else if (showSettings) {
                    SettingsScreen(
                        app = app, state = accountState,
                        onBack = { showSettings = false },
                        onSignIn = startWebSessionLogin,
                        onSignOut = { scope.launch {
                            app.accountRepository.signOut()
                            app.settings.setSessionMode(cord.kasane.music.auth.SessionMode.UNDECIDED)
                            clearYtMusicWebSession()
                        } },
                        onRetry = { scope.launch { app.accountRepository.restore() } },
                        onCancel = {
                            app.accountRepository.cancelSignIn()
                            showLoginDialog = false
                            clearYtMusicWebSession()
                        },
                        onExportLocalData = { exportLocalData.launch("kasane-local-data.json") },
                        onManageSaved = { showDownloads = true },
                        onOpenConnect = { showConnectSettings = true })
                } else if (showProfile) {
                    val connectOn by app.settings.connectEnabled.collectAsState()
                    ProfileScreen(accountState, connectOn,
                        onBack = { showProfile = false },
                        onSignIn = startWebSessionLogin,
                        onSignOut = { scope.launch {
                            app.accountRepository.signOut()
                            app.settings.setSessionMode(cord.kasane.music.auth.SessionMode.UNDECIDED)
                            clearYtMusicWebSession()
                        } },
                        onRetry = { scope.launch { app.accountRepository.restore() } },
                        onCancel = {
                            app.accountRepository.cancelSignIn()
                            showLoginDialog = false
                            clearYtMusicWebSession()
                        },
                        onOpenDownloads = { showDownloads = true },
                        onOpenHistory = {
                            showProfile = false
                            selectedTab = 2
                            libraryFilter = "History"; libraryOnline = false
                        },
                        onOpenConnect = { showConnectSettings = true },
                        onOpenSettings = { showSettings = true })
                } else if (detailStack.isNotEmpty()) {
                    val detail = detailStack.last()
                    screenState.SaveableStateProvider("detail:${detail.kind}:${detail.id}") {
                        CatalogDetailScreen(detail, app.ytProvider.catalog,
                            { setDetailStack(detailStack.dropLast(1)) }, openCatalog,
                            { tracks, shuffle -> routePlayList(tracks, shuffle) },
                            { routeAddToQueue(it) }, app.cachedCatalog, catalogScope,
                            app.accountRepository.session().takeIf { accountState is AccountState.SignedIn },
                            (accountState as? AccountState.SignedIn)?.identity,
                            onPlayNext = if (remoteActive) null else ({ tracks -> app.playbackManager.playAllNext(tracks) }),
                            onAddAllToQueue = if (remoteActive) null else ({ tracks -> app.playbackManager.addAllToQueue(tracks) }),
                            onSaveAll = { tracks -> if (app.settings.offlineNoticeAccepted.value) runSave(tracks) else pendingSave = tracks },
                            bulkAddToPlaylist = { tracks, playlistId ->
                                val session = app.accountRepository.session()
                                if (session != null) tracks.forEach { app.ytProvider.catalog.addVideoToPlaylist(session, playlistId, it.id) }
                            })
                    }
                } else Crossfade(selectedTab, animationSpec = cord.kasane.ui.theme.KasaneMotion.effectsDefault(), label = "tabSwitch") { tab ->
                screenState.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> HomeScreen(
                        sections = homeSections, loading = if (selectedChip != null) chipLoading else isHomeLoading,
                        refreshing = isHomeRefreshing, error = if (selectedChip != null) chipError else homeError,
                        chips = if (offlineOnly) emptyList() else homeChips, selectedChip = selectedChip,
                        onChip = { selectedChip = it?.params },
                        offlineOnly = offlineOnly, currentTrackId = playbackState.currentTrack?.id,
                        actions = HomeActions(
                            playTrack = { routePlayTrack(it) },
                            playList = { tracks, index -> routePlayList(tracks.drop(index.coerceAtLeast(0)), false) },
                            startRadio = { t -> if (remoteActive && !t.isLocal) remote!!.playTrack(t) else app.playbackManager.startRadio(t) },
                            open = openCatalog, openSearch = { selectedTab = 1 }, openProfile = { showProfile = true },
                            openSaved = { showDownloads = true }, refresh = { homeRevision++ },
                            goOnline = { app.settings.setOfflineOnly(false) },
                            openShelf = { title, id -> openCatalog(CatalogItem(id, cord.kasane.music.model.CatalogKind.PLAYLIST, title)) }),
                        accountAvatar = (accountState as? AccountState.SignedIn)?.identity?.avatar,
                        sessionMood = sessionMood,
                        onOpenMood = { showMoodSheet = true },
                        onResetMood = app.profileManager::resetMoodToAuto,
                        hasMore = !offlineOnly && (if (selectedChip != null) chipContinuation != null else homeContinuation != null),
                        loadingMore = if (selectedChip != null) chipLoadingMore else isHomeLoadingMore,
                        onLoadMore = loadMoreHome)
                    1 -> if (offlineOnly) OfflineSearchScreen(app.database.trackDao(), playbackState.currentTrack?.id) { routePlayTrack(it) }
                    else CatalogSearchScreen(
                        app.ytProvider.catalog, openCatalog, playbackState.currentTrack?.id, likedIds,
                        { track -> cloud?.toggle(track.id) }, { routeAddToQueue(it) }, { t -> if (remoteActive && !t.isLocal) remote!!.playNext(t) else app.playbackManager.playNextInQueue(t) },
                        cachedCatalog = app.cachedCatalog, cacheScope = catalogScope,
                        recentSearches = recentSearches, onCommitSearch = app.searchHistory::add,
                        onRemoveRecent = app.searchHistory::remove, onClearRecent = app.searchHistory::clear)
                    2 -> LibraryScreen(
                        accountState = accountState,
                        accountProvider = app.accountLibraryProvider,
                        filter = libraryFilter,
                        onFilter = { libraryFilter = it; libraryOnline = it in setOf("Playlists", "Albums", "Artists") },
                        onSignIn = startWebSessionLogin,
                        onExpired = { scope.launch { app.accountRepository.expire() } },
                        cachedCatalog = app.cachedCatalog,
                        session = app.accountRepository.session(),
                        historyCount = history.size,
                        savedCount = savedCount,
                        onOpenDownloads = { showDownloads = true },
                        onOpenSettings = { showSettings = true },
                        onCatalogOpen = { entry -> entry.track()?.let { routePlayTrack(it) }
                            ?: run { setDetailStack(detailStack + entry) } },
                        onAddToQueue = { routeAddToQueue(it) },
                        localContent = {
                            cord.kasane.music.locallibrary.LocalLibraryScreen(
                                tracks = localTracks,
                                playlists = app.localLibrary.playlists.collectAsState().value,
                                onPlayList = { routePlayList(it, false) },
                                currentTrackId = playbackState.currentTrack?.id,
                                isPlaying = playbackState.isPlaying,
                                isLoading = playbackState.isLoading,
                                favoriteIds = likedIds,
                                importState = importUiState,
                                onImportFiles = { importFilesLauncher.launch(arrayOf("audio/*")) },
                                onImportFolder = { importFolderLauncher.launch(null) },
                                // "*/*" on purpose: OEM document providers report zip under half a dozen
// inconsistent mime types (or none for adb-pushed files) — a strict filter greys out
// perfectly good archives. The import itself skips non-zip/non-audio honestly.
                                onImportZip = { importZipLauncher.launch(arrayOf("*/*")) },
                                onRemove = { ids ->
                                    scope.launch {
                                        importUiState = cord.kasane.music.locallibrary.ImportUiState.Running
                                        try {
                                            val count = app.localLibrary.removeCopies(ids)
                                            appNotice = "Removed $count of ${ids.size} imported copies"
                                        } catch (e: java.io.IOException) {
                                            appNotice = "Could not save changes to the local library"
                                        } finally {
                                            importUiState = cord.kasane.music.locallibrary.ImportUiState.Idle
                                        }
                                    }
                                },
                                onPlay = { routePlayTrack(it) },
                                onAddToQueue = { routeAddToQueue(it) },
                                onToggleFavorite = { track -> cloud?.toggle(track.id) },
                            )
                        },
                        historyContent = { HistoryScreen(
                            local = history,
                            remote = remoteHistory,
                            currentTrackId = playbackState.currentTrack?.id,
                            isPlaying = playbackState.isPlaying,
                            isLoading = playbackState.isLoading,
                            favoriteIds = likedIds,
                            onPlay = { routePlayTrack(it) },
                            onAddToQueue = { routeAddToQueue(it) },
                            onToggleFavorite = { track -> cloud?.toggle(track.id) },
                            onOpenCatalog = openCatalog,
                            onRelaunchMix = { item -> app.playbackManager.startRadio(Track(item.trackId,
                                item.title.removePrefix("Mix — "), item.artist, thumbnailUri = item.thumbnailUri)) }
                        ) }
                    )
                }
                }
                }
            }
          }
        }
        val current = displayedState.currentTrack
        if (current != null) {
            val currentMood = remember(current.id, sessionMood.updatedAtMs) { app.profileManager.moodOf(current.id) }
            PlayerSheet(
                state = displayedState, sheet = playerSheet, isFavorite = likedIds.contains(current.id),
                dockedBottom = with(androidx.compose.ui.platform.LocalDensity.current) { navBarHeightPx.toDp() },
                remoteName = remoteName.takeIf { remoteActive },
                onOpenDevices = remote?.let { { showDevices = true } },
                sessionMood = sessionMood,
                onOpenMood = { showMoodSheet = true },
                onResetMood = app.profileManager::resetMoodToAuto,
                trackMood = currentMood,
                actions = if (remoteActive) PlayerActions(
                    togglePlay = { remote!!.toggle() }, next = { remote!!.next() },
                    previous = { remote!!.previous() }, seekTo = { remote!!.seekTo(it) },
                    shuffle = { remote!!.toggleShuffle(displayedState.shuffleEnabled) },
                    repeat = { remote!!.cycleRepeat(displayedState.repeatMode) },
                    retry = { }, dismissError = { },
                    toggleFavorite = { cloud?.toggle(current.id) },
                    openQueue = { showQueue = true }, openLyrics = { openLyrics(current) })
                else PlayerActions(
                    togglePlay = { app.playbackManager.togglePlayPause() }, next = { app.playbackManager.playNext() },
                    previous = { app.playbackManager.playPrevious() }, seekTo = { app.playbackManager.seekTo(it) },
                    shuffle = { app.playbackManager.toggleShuffle() }, repeat = { app.playbackManager.cycleRepeat() },
                    retry = { app.playbackManager.retryPlayback() }, dismissError = { app.playbackManager.clearError() },
                    toggleFavorite = { cloud?.toggle(current.id) },
                    openQueue = { showQueue = true }, openLyrics = { openLyrics(current) }))
        }
        val nowPlayingForLyrics = playbackState.currentTrack
        LaunchedEffect(nowPlayingForLyrics?.id, showLyrics) {
            val np = nowPlayingForLyrics
            if (showLyrics && lyricsFollowPlayback && np != null && np.id != lyricsTrack?.id) openLyrics(np)
        }
        lyricsTrack?.takeIf { showLyrics }?.let { t ->
            cord.kasane.music.ui.components.LyricsSheet(t, lyricsState,
                positionMs = displayedState.currentPositionMs,
                isPlaying = displayedState.isPlaying,
                introOffsetMs = app.introSilenceMs.collectAsState().value,
                lyrics = app.lyrics,
                onDismiss = { showLyrics = false },
                onSeek = { ms -> if (remoteActive) remote?.seekTo(ms) else app.playbackManager.seekTo(ms) },
                onSourceChosen = { _, doc ->
                    lyricsState = doc?.let { cord.kasane.music.ui.components.LyricsState.Ready(it) }
                        ?: cord.kasane.music.ui.components.LyricsState.Unavailable
                })
        }
        if (showQueue) QueueSheet(displayedState,
            onPlayIndex = { if (remoteActive) remote!!.playQueueIndex(it) else app.playbackManager.playQueueIndex(it) },
            onMove = { from, to -> if (remoteActive) remote!!.moveQueueItem(from, to) else app.playbackManager.moveQueueItem(from, to) },
            onRemove = { if (remoteActive) remote!!.removeQueueItem(it) else app.playbackManager.removeQueueItem(it) },
            onDismiss = { showQueue = false },
            trackMood = app.profileManager::moodOf)
        }
        if (showMoodSheet) {
            ModalBottomSheet(
                onDismissRequest = { showMoodSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                ) {
                    Text(
                        "Listening mood",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                    cord.kasane.ui.components.MoodSelectorContent(
                        session = sessionMood,
                        onOverrideMood = app.profileManager::overrideMood,
                        onResetToAuto = app.profileManager::resetMoodToAuto,
                    )
                }
            }
        }
        val devicesRemote = remote
        if (showDevices && devicesRemote != null) {
            cord.kasane.music.ui.components.ConnectSheet(devicesRemote,
                localName = devicesRemote.manager.localDeviceName,
                localTrack = playbackState.currentTrack?.let { t -> listOf(t.title, t.artist).filter(String::isNotBlank).joinToString(" — ") },
                onAddDevice = { showSettings = true; showConnectSettings = true },
                onDismiss = { showDevices = false })
        }
        remotePrompts.firstOrNull()?.let { prompt ->
            cord.kasane.music.ui.components.PairingDialog(prompt) { ok ->
                devicesRemote?.confirm(prompt.promptId, ok)
            }
        }
        cord.kasane.music.ui.components.PlaylistPickerHost()
        val onboardingDone by app.settings.onboardingDone.collectAsState()
        var welcomeVisible by remember { mutableStateOf(!app.settings.onboardingDone.value) }
        LaunchedEffect(accountState) {
            if (welcomeVisible && accountState is AccountState.SignedIn) {
                app.settings.completeOnboarding(); welcomeVisible = false
            }
        }
        if (welcomeVisible && accountState is AccountState.Checking) {
            // A stored session is being validated — hold a neutral screen so onboarding never flashes for it.
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { OnboardingSplash() }
        } else if (welcomeVisible && cord.kasane.music.auth.SessionPolicy.showsOnboarding(onboardingDone, accountState)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val signInPhase by app.accountRepository.signInPhase.collectAsState()
                OnboardingScreen(accountState, app.settings, signInPhase,
                    onSignIn = startWebSessionLogin,
                    onDone = { app.settings.completeOnboarding(); welcomeVisible = false })
            }
        }
    }
    }
}

@Composable
fun LibraryScreen(
    accountState: AccountState,
    accountProvider: cord.kasane.music.provider.AccountLibraryProvider,
    filter: String,
    onFilter: (String) -> Unit,
    onSignIn: () -> Unit,
    onExpired: () -> Unit,
    onCatalogOpen: (CatalogItem) -> Unit,
    onAddToQueue: (Track) -> Unit,
    historyContent: @Composable () -> Unit,
    localContent: @Composable () -> Unit = {},
    cachedCatalog: cord.kasane.music.data.CachedCatalogRepository? = null,
    session: AccountSession? = null,
    historyCount: Int = 0,
    onOpenSettings: () -> Unit = {},
    savedCount: Int = 0,
    onOpenDownloads: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Library", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = onOpenSettings) { Icon(KasaneIcons.Settings, "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("All", "History", "Local files", "Playlists", "Albums", "Artists")) { item ->
                cord.kasane.music.ui.components.KasaneChoiceChip(item, filter == item, { onFilter(item) })
            }
        }
        when (filter) {
            "History" -> Box(Modifier.weight(1f)) { historyContent() }
            "Local files" -> Box(Modifier.weight(1f)) { localContent() }
            "Playlists", "Albums", "Artists" -> AccountLibraryScreen(
                accountState, accountProvider, onSignIn, onCatalogOpen, onAddToQueue, onExpired,
                modifier = Modifier.weight(1f).fillMaxWidth(), cachedCatalog = cachedCatalog, session = session,
                selected = when (filter) {
                    "Albums" -> cord.kasane.music.provider.AccountCollection.ALBUMS
                    "Artists" -> cord.kasane.music.provider.AccountCollection.ARTISTS
                    else -> cord.kasane.music.provider.AccountCollection.PLAYLISTS
                }
            )
            else -> {
                Column(Modifier.weight(1f).fillMaxWidth()) {
                    LibraryCollectionRow("Saved music", plural(savedCount, "song") + " · offline", KasaneIcons.DownloadDone, onOpenDownloads)
                    LibraryCollectionRow("History", if (historyCount == 0) "Nothing played yet" else "$historyCount recently played", KasaneIcons.History) {
                        onFilter("History")
                    }
                    LibraryCollectionRow("Local files", "Import OpenTune, ZIP or audio · Manage tracks", KasaneIcons.Folder) {
                        onFilter("Local files")
                    }
                    HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Text("Your YouTube Music playlists", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp))
                    AccountLibraryScreen(accountState, accountProvider, onSignIn, onCatalogOpen, onAddToQueue, onExpired,
                        modifier = Modifier.weight(1f).fillMaxWidth(), cachedCatalog = cachedCatalog, session = session,
                        selected = cord.kasane.music.provider.AccountCollection.PLAYLISTS)
                }
            }
        }
    }
}

@Composable
private fun LibraryCollectionRow(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Icon(KasaneIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
fun SearchScreenPreview() {
    KasaneTheme(dynamicColor = false) {
        CatalogSearchScreen(cord.kasane.music.provider.OnlineCatalog(okhttp3.OkHttpClient()), {}, null, emptySet(), {}, {})
    }
}
@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
fun LibraryScreenPreview() {
    KasaneTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            val provider = remember { object : cord.kasane.music.provider.AccountLibraryProvider {
                override suspend fun collection(collection: cord.kasane.music.provider.AccountCollection, continuation: String?) = cord.kasane.music.model.CatalogPage("", "", null, emptyList())
                override suspend fun playlist(playlistId: String, continuation: String?) = cord.kasane.music.model.CatalogPage("", "", null, emptyList())
                override suspend fun setLiked(videoId: String, liked: Boolean) = Unit
            } }
            LibraryScreen(accountState = AccountState.Guest, accountProvider = provider, filter = "All", onFilter = {},
                onSignIn = {}, onExpired = {}, onCatalogOpen = {}, onAddToQueue = {}, historyContent = {})
        }
    }
}

@Preview(name = "Library · YouTube Music", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
fun LibraryOnlinePreview() {
    KasaneTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            val provider = remember { object : cord.kasane.music.provider.AccountLibraryProvider {
                override suspend fun collection(collection: cord.kasane.music.provider.AccountCollection, continuation: String?) =
                    when (collection) {
                        cord.kasane.music.provider.AccountCollection.PLAYLISTS -> cord.kasane.music.model.CatalogPage(
                            "Playlists", "", null, listOf(cord.kasane.music.model.CatalogShelf("Playlists", listOf(
                                CatalogItem("PLpreview", cord.kasane.music.model.CatalogKind.PLAYLIST, "Late night drive", "Kasane Preview")
                            )))
                        )
                        cord.kasane.music.provider.AccountCollection.ALBUMS -> cord.kasane.music.model.CatalogPage("Albums", "", null, emptyList())
                        cord.kasane.music.provider.AccountCollection.ARTISTS -> cord.kasane.music.model.CatalogPage("Artists", "", null, emptyList())
                    }
                override suspend fun playlist(playlistId: String, continuation: String?) = cord.kasane.music.model.CatalogPage("", "", null, emptyList())
                override suspend fun setLiked(videoId: String, liked: Boolean) = Unit
            } }
            LibraryScreen(
                accountState = AccountState.SignedIn(cord.kasane.music.auth.AccountIdentity("Preview Listener", null, "UCpreview")),
                accountProvider = provider,
                filter = "Playlists",
                onFilter = {},
                onSignIn = {},
                onExpired = {},
                onCatalogOpen = {},
                onAddToQueue = {},
                historyContent = {},
            )
        }
    }
}
