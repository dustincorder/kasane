package cord.kasane.desktop.ui

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

import cord.kasane.ui.screens.TrackDetails

import cord.kasane.music.presentation.OfflineState

import cord.kasane.music.presentation.TrackFacts

import androidx.compose.runtime.produceState
import androidx.compose.runtime.SideEffect


import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.StudioDialog
import cord.kasane.studio.components.StudioDialogAction

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.components.StudioVerticalDivider
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind



import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioSearchField
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import cord.kasane.studio.components.StudioDestination
import cord.kasane.studio.layout.NowPlayingMode
import cord.kasane.studio.layout.NowPlayingPref
import cord.kasane.studio.layout.PanelMetrics
import cord.kasane.studio.layout.SidebarMode
import cord.kasane.studio.layout.adaptPanels
import cord.kasane.studio.layout.reset
import cord.kasane.studio.layout.toggleNowPlaying
import cord.kasane.studio.layout.toggleSidebarHidden
import cord.kasane.studio.layout.toggleSidebarWidth
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.platform.LocalDensity
import cord.kasane.desktop.SystemScale
import cord.kasane.ui.components.MoodSelectorContent
import cord.kasane.ui.settings.AccentSource
import cord.kasane.ui.theme.FallbackSeed
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import cord.kasane.desktop.DesktopApp
import cord.kasane.desktop.playback.PlayerState
import cord.kasane.music.auth.AccountState
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.Track
import cord.kasane.music.provider.CloudLikeState
import cord.kasane.music.connect.toMeta
import kotlinx.serialization.json.put
import kotlinx.coroutines.launch

enum class Tab(val label: String) { HOME("Home"), SEARCH("Search"), LIBRARY("Library"), PROFILE("Account"), SETTINGS("Settings") }

private enum class SidePane { QUEUE, LYRICS }

/** Window-level navigation, so keyboard shortcuts work regardless of focus. */
class Nav {
    var tab by mutableStateOf(Tab.HOME)
    var returnTab by mutableStateOf(Tab.HOME)
    var stack by mutableStateOf(listOf<CatalogItem>())
    var connectOpen by mutableStateOf(false)
    var queueOpen by mutableStateOf(false)
    var lyricsOpen by mutableStateOf(false)
    /** Track the lyrics panel was opened for from a track menu; null = the playing track. */
    var lyricsTrack by mutableStateOf<Track?>(null)
    var detailsTrack by mutableStateOf<Track?>(null)
    var playingTrack by mutableStateOf<Track?>(null)
    var nowPlaying by mutableStateOf(false)
    var moodOpen by mutableStateOf(false)
    var automixOpen by mutableStateOf(false)
    var libraryTab by mutableStateOf(cord.kasane.music.presentation.LibraryTab.All)
    var searchQuery by mutableStateOf("")
    /** A text field has focus: plain keys belong to it. */
    var typing by mutableStateOf(false)
    val searchFocus = FocusRequester()
    /** The routed controls of the window (this computer or the current Connect device). */
    var controls: PlayerControls? = null
    /** Closes the Now Playing drawer when one is open; true when it handled the key. Set by the shell. */
    var closeDrawer: (() -> Boolean)? = null
    /** Toggles the Now Playing panel (Ctrl+J and the toolbar button). Set by the shell. */
    var toggleNowPlayingPanel: (() -> Unit)? = null
    /** Whether the Now Playing panel is drawn (inline or as a drawer) and how to close it. Set by the shell. */
    var panelVisible by mutableStateOf(false)
    var closePanelFn: (() -> Unit)? = null

    fun openSearch() {
        nowPlaying = false
        stack = emptyList()
        connectOpen = false
        tab = Tab.SEARCH
    }

    fun updateSearchQuery(query: String) {
        searchQuery = query
        if (query.isNotBlank()) openSearch()
    }

    fun openProfile() {
        if (tab != Tab.PROFILE) returnTab = tab
        nowPlaying = false
        connectOpen = false
        stack = emptyList()
        tab = Tab.PROFILE
    }

    fun back(): Boolean = when {
        nowPlaying -> { nowPlaying = false; true }
        connectOpen -> { connectOpen = false; true }
        stack.isNotEmpty() -> { stack = stack.dropLast(1); true }
        tab == Tab.PROFILE -> { tab = returnTab; true }
        tab == Tab.SETTINGS -> { tab = Tab.HOME; true }
        else -> false
    }
}

private object PendingArtworkLoader : cord.kasane.ui.components.ArtworkLoader {
    override fun peek(url: String): androidx.compose.ui.graphics.ImageBitmap? = null
    override suspend fun load(url: String): androidx.compose.ui.graphics.ImageBitmap? = null
}

fun runUi(
    existingApp: cord.kasane.desktop.DesktopApp? = null,
    initialSettings: cord.kasane.desktop.DesktopSettings? = null,
    appFuture: java.util.concurrent.CompletableFuture<cord.kasane.desktop.DesktopApp>? = null,
    systemScaleFuture: java.util.concurrent.CompletableFuture<Double>? = null,
) = application {
    val bootSettings = remember {
        existingApp?.settings ?: initialSettings ?: cord.kasane.desktop.DesktopSettings(java.io.File(cord.kasane.desktop.dataDir, "settings.json"))
    }
    val future = remember {
        appFuture ?: if (existingApp == null) java.util.concurrent.CompletableFuture.supplyAsync { DesktopApp(preloadedSettings = bootSettings) } else null
    }
    var app by remember { mutableStateOf(existingApp ?: future?.getNow(null)) }
    androidx.compose.runtime.LaunchedEffect(future) {
        if (app == null && future != null) {
            app = withContext(Dispatchers.IO) { future.get() }
        }
    }
    val nav = remember { Nav() }
    androidx.compose.runtime.LaunchedEffect(app) {
        val ready = app ?: return@LaunchedEffect
        if (!ready.settings.prefs.value.offlineOnly) ready.updates.checkOnStart()
    }
    androidx.compose.runtime.LaunchedEffect(app) {
        val ready = app ?: return@LaunchedEffect
        ready.mpris.onQuit = { ready.close(); exitApplication() }
        ready.mpris.start()
    }
    val systemScale = remember { systemScaleFuture?.join() ?: SystemScale.detect() }
    // KASANE_UI_SCALE is the last-resort override: it replaces the stored preference, so a window
    // that cannot open with the saved scale can be launched without editing the config file.
    val forcedScale = remember { envUiScale() }
    val tiling = remember { cord.kasane.desktop.TilingWm.isTilingSession(System::getenv) }
    val initial = remember { initialWindowSize(systemScale * (forcedScale ?: bootSettings.prefs.value.uiScale), tiling) }
    // Tiling WMs own the assigned rectangle; a maximized request can lock a column's width.
    val window = rememberWindowState(size = initial)
    Window(onCloseRequest = {
        val ready = app
        if (ready != null) ready.close() else future?.thenAccept { runCatching { it.close() } }
        exitApplication()
    }, state = window, title = cord.kasane.desktop.BuildInfo.appName,
        icon = painterResource(cord.kasane.desktop.BuildInfo.windowIconResource),
        onPreviewKeyEvent = { e ->
            // Consume both KeyDown and KeyUp so Space never triggers a focused clickable (e.g. a lyric line).
            if (e.key == Key.Spacebar && !nav.typing && !e.isCtrlPressed && !e.isAltPressed) {
                if (e.type == KeyEventType.KeyDown) nav.controls?.toggle()
                true
            } else false
        },
        onKeyEvent = { e ->
            if (e.type != KeyEventType.KeyDown) return@Window false
            val activeSettings = app?.settings ?: bootSettings
            when {
                e.isCtrlPressed && e.key == Key.DirectionRight -> { nav.controls?.next(); true }
                e.isCtrlPressed && e.key == Key.DirectionLeft -> { nav.controls?.previous(); true }
                e.isCtrlPressed && (e.key == Key.F || e.key == Key.K) -> {
                    nav.openSearch()
                    runCatching { nav.searchFocus.requestFocus() }; true
                }
                e.isCtrlPressed && (e.key == Key.Equals || e.key == Key.Plus) -> { activeSettings.update { it.copy(uiScale = stepScale(it.uiScale, +1)) }; true }
                e.isCtrlPressed && e.key == Key.Minus -> { activeSettings.update { it.copy(uiScale = stepScale(it.uiScale, -1)) }; true }
                e.isCtrlPressed && e.key == Key.Zero -> { activeSettings.update { it.copy(uiScale = 1f) }; true }
                e.isCtrlPressed && e.isShiftPressed && e.key == Key.B -> { activeSettings.setLayout(activeSettings.prefs.value.layout.toggleSidebarHidden()); true }
                e.isCtrlPressed && e.key == Key.B -> { activeSettings.setLayout(activeSettings.prefs.value.layout.toggleSidebarWidth()); true }
                e.isCtrlPressed && e.key == Key.J -> { nav.toggleNowPlayingPanel?.invoke(); true }
                e.key == Key.I && !nav.typing && !e.isCtrlPressed && !e.isAltPressed && nav.playingTrack != null -> {
                    nav.detailsTrack = nav.playingTrack
                    true
                }
                e.key == Key.Escape && nav.closeDrawer?.invoke() == true -> true
                e.key == Key.Escape || (e.isAltPressed && e.key == Key.DirectionLeft) -> nav.back()
                else -> false
            }
        }) {
        val activeSettings = app?.settings ?: bootSettings
        val prefs by activeSettings.prefs.collectAsState()
        // Under KWin/XWayland the AWT peer can miss WM-driven resizes entirely (the component's
        // size stays at the last value it set itself) — the Compose scene then paints only its
        // old extent and the grown area stays black. State changes DO arrive, so on maximize we
        // write the maximized bounds back through AWT and on restore return the last sane size;
        // a WM that did deliver the resize simply sees the same numbers it already applied.
        androidx.compose.runtime.LaunchedEffect(Unit) {
            if (tiling) return@LaunchedEffect // WM configure events are authoritative in tiling sessions.
            var restored = java.awt.Rectangle(this@Window.window.bounds)
            this@Window.window.addComponentListener(object : java.awt.event.ComponentAdapter() {
                override fun componentResized(e: java.awt.event.ComponentEvent) {
                    if ((this@Window.window.extendedState and java.awt.Frame.MAXIMIZED_BOTH) == 0) {
                        restored = java.awt.Rectangle(this@Window.window.bounds)
                    }
                }
            })
            this@Window.window.addWindowStateListener { e ->
                val w = this@Window.window
                if ((e.newState and java.awt.Frame.MAXIMIZED_BOTH) != 0) {
                    val b = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
                    if (w.bounds != b) w.bounds = b
                } else if ((e.oldState and java.awt.Frame.MAXIMIZED_BOTH) != 0) {
                    w.bounds = restored
                }
            }
        }
        val artwork = remember(app) { app?.let { DesktopArtworkLoader(it.artworkHttp) } ?: PendingArtworkLoader }
        val channelSeed = cord.kasane.ui.theme.channelDefaultSeed(cord.kasane.desktop.BuildInfo.isNightly)
        val seed = if (prefs.accentSource == AccentSource.MANUAL) Color(prefs.accent) else channelSeed
        KasaneTheme(
            mode = prefs.theme,
            seed = seed,
            artwork = artwork,
            dynamicAccents = prefs.accentSource == AccentSource.AUTO,
            monetStyle = prefs.monetStyle,
            tintSurfaces = prefs.tintSurfaces,
            pureBlack = prefs.pureBlack,
        ) {
            ScaledDensity(systemScale, forcedScale ?: prefs.uiScale) {
                val density = LocalDensity.current
                androidx.compose.runtime.LaunchedEffect(density.density) {
                    // The minimum must never exceed the usable screen — a WM handed min > screen
                    // may place the window off-screen or refuse it outright.
                    val bounds = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull()
                    val minW = (MIN_WIDTH_DP * density.density).toInt()
                    val minH = (MIN_HEIGHT_DP * density.density).toInt()
                    this@Window.window.minimumSize = if (tiling) java.awt.Dimension(1, 1) else if (bounds != null) {
                        java.awt.Dimension(minW.coerceAtMost(bounds.width), minH.coerceAtMost(bounds.height))
                    } else java.awt.Dimension(minW, minH)
                }
                val ready = app
                if (ready != null) {
                    androidx.compose.runtime.LaunchedEffect(ready) { ready.mpris.onRaise = { this@Window.window.toFront() } }
                    KasaneWindow(ready, nav)
                } else {
                    Box(Modifier.fillMaxSize().background(Studio.colors.ground))
                }
            }
        }
    }
}

const val MIN_WIDTH_DP = 480
const val MIN_HEIGHT_DP = 360

/** 10 % steps between 75 % and 250 %, for Ctrl +/-. */
fun stepScale(current: Float, direction: Int): Float =
    ((current * 100).toInt() / 5 * 5 + direction * 10).coerceIn(
        (cord.kasane.desktop.MIN_UI_SCALE * 100).toInt(),
        (cord.kasane.desktop.MAX_UI_SCALE * 100).toInt(),
    ) / 100f

/** Emergency user-scale override for setups that crash before the settings UI can be reached. */
fun envUiScale(env: Map<String, String> = System.getenv()): Float? =
    env["KASANE_UI_SCALE"]?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }

/** About 1320x860 dp, never more than 90 % of the screen, so a scaled UI still opens fully on screen. */
private fun initialWindowSize(effective: Double, fillWorkArea: Boolean = false): DpSize {
    val screen = runCatching { java.awt.Toolkit.getDefaultToolkit().screenSize }.getOrNull() ?: java.awt.Dimension(1280, 800)
    val awt = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX }.getOrDefault(1.0)
        .let { if (it.isFinite() && it > 0.01) it else 1.0 }
    // Window sizes are in AWT units; the UI draws at awt * effective-if-not-already-applied.
    val density = (if (awt > 1.01) awt else effective).let { if (it.isFinite() && it > 0.01) it else 1.0 }
    // Request the usable work area in tiling sessions, then accept every WM configure.
    // This is an initial size hint only: no maximized state or fixed-size constraint.
    val work = if (fillWorkArea) runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull() else null
    val w = if (work != null) work.width / awt else minOf(1320.0 * density, screen.width * 0.9) / awt
    val h = if (work != null) work.height / awt else minOf(860.0 * density, screen.height * 0.9) / awt
    return DpSize(
        (if (w.isFinite()) w else 1280.0).coerceAtLeast(240.0).dp,
        (if (h.isFinite()) h else 800.0).coerceAtLeast(240.0).dp,
    )
}

@Composable
internal fun KasaneWindow(app: DesktopApp, nav: Nav) {
    val likeStates by app.likes.states.collectAsState()
    val likePending by app.likes.pending.collectAsState()
    val trackLinks by app.catalog.trackLinks.collectAsState()
    val offlineRecords by app.offline.records.collectAsState()
    val sessionMood by app.intelligence.sessionMood.collectAsState()
    val playlistPicker = remember { cord.kasane.desktop.library.DesktopPlaylistPicker(app.scope, { app.account.session() }, app.catalog) }
    val localState: PlayerState by app.player.state.collectAsState()
    val connect by app.connectState.collectAsState()
    val remote = connect?.remote
    val target by (remote?.target ?: remember { kotlinx.coroutines.flow.MutableStateFlow<String?>(null) }).collectAsState()
    val remoteStates by (connect?.manager?.remoteStates ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyMap()) }).collectAsState()
    val devices by (connect?.manager?.devices ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    // Re-project the remote position every half second while it plays.
    var tick by remember { mutableStateOf(0L) }
    androidx.compose.runtime.LaunchedEffect(target) { while (target != null) { kotlinx.coroutines.delay(500); tick++ } }
    val remoteFrame = target?.let(remoteStates::get)
    val state: PlayerState = if (remote != null && target != null && remoteFrame != null) { tick; remote.project(target!!, remoteFrame) } else localState
    SideEffect { nav.playingTrack = state.current }
    val remoteName = if (remoteFrame != null) target?.let { id -> devices.firstOrNull { it.id == id }?.name } else null
    val saveable = rememberSaveableStateHolder()
    fun routed(local: () -> Unit, action: String, args: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap())) =
        if (remote != null && remoteName != null) remote.send(action, args) else local()
    fun trackArgs(t: Track) = kotlinx.serialization.json.buildJsonObject {
        put("track", cord.kasane.music.connect.ConnectJson.json.encodeToJsonElement(cord.kasane.music.connect.TrackMeta.serializer(), t.toMeta()))
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        launch { playlistPicker.messages.collect { app.player.notify(it) } }
        launch { app.likes.errors.collect { app.player.notify(it) } }
        // One-time notice when a previous run left a captured crash behind.
        if (app.diagnostics.uiState.value.pendingCrashes > 0) {
            app.player.notify("Kasane quit unexpectedly last time — a crash report is saved in Settings")
        }
    }
    val analyses by app.analysis.analyses.collectAsState()
    val neuralPack by app.neural.state.collectAsState()
    val actions = remember(likeStates, likePending, trackLinks, offlineRecords, remoteName,
        analyses.size, neuralPack.enabled, neuralPack.count) {
        object : Actions {
            override fun play(track: Track) = routed({ app.player.playTrack(track) }, "playTrack", trackArgs(track))
            override fun playNext(track: Track) = routed({ app.player.playNext(track) }, "playNext", trackArgs(track))
            override fun addToQueue(track: Track) = routed({ app.player.addToQueue(track) }, "addToQueue", trackArgs(track))
            override fun startRadio(track: Track) {
                // Belt and braces behind the hidden menu entry: radio pages need the network.
                if (app.offline.offlineOnly) { app.player.notify("Radio needs a connection — Offline Only is on."); return }
                routed({ app.player.startRadio(track) }, "playTrack", trackArgs(track))
            }
            override fun open(item: CatalogItem) { nav.stack = nav.stack + item }
            private suspend fun fetchCollection(item: CatalogItem, allPages: Boolean): Pair<cord.kasane.music.model.CatalogPage, List<Track>>? {
                val first = runCatching {
                    if (item.kind == CatalogKind.PLAYLIST) app.catalog.playlist(item.id, null) else app.catalog.browse(item.id, null)
                }.getOrNull() ?: return null
                val pages = mutableListOf(first)
                if (allPages && item.kind == CatalogKind.PLAYLIST) {
                    var cont = first.continuation
                    var guard = 0
                    while (cont != null && guard++ < 20) {
                        val token = cont
                        val next = runCatching { app.catalog.playlist(item.id, token) }.getOrNull() ?: break
                        pages += next
                        cont = next.continuation?.takeUnless { it == token }
                    }
                }
                val albumArt = if (item.kind == CatalogKind.ALBUM) first.artwork ?: item.artwork else null
                val tracks = pages.flatMap { p -> p.shelves.flatMap { it.items } }
                    .mapNotNull { it.track() }
                    .distinctBy { it.id }
                    .map { t -> if (t.thumbnailUri.isNullOrBlank() && !albumArt.isNullOrBlank()) t.copy(thumbnailUri = albumArt) else t }
                return first to tracks
            }

            private fun withCollectionTracks(item: CatalogItem, allPages: Boolean, verb: String, block: suspend (cord.kasane.music.model.CatalogPage, List<Track>) -> Unit) {
                if (app.offline.offlineOnly) { app.player.notify("Offline Only is on — cloud collections cannot load."); return }
                app.scope.launch {
                    val (page, tracks) = fetchCollection(item, allPages) ?: run {
                        app.player.notify("Could not load ${item.kind.label.removeSuffix("s").lowercase()}. Check your connection.")
                        return@launch
                    }
                    if (tracks.isEmpty()) { app.player.notify("Nothing to $verb here yet."); return@launch }
                    block(page, tracks)
                }
            }

            override fun playItem(item: CatalogItem) = withCollectionTracks(item, allPages = false, verb = "play") { _, tracks ->
                playList(tracks, index = 0, shuffle = false)
            }
            override fun shuffleItem(item: CatalogItem) = withCollectionTracks(item, allPages = false, verb = "shuffle") { _, tracks ->
                playList(tracks, index = tracks.indices.random(), shuffle = true)
            }
            override fun playItemNext(item: CatalogItem) = withCollectionTracks(item, allPages = true, verb = "queue") { _, tracks ->
                tracks.asReversed().forEach { playNext(it) }
                app.player.notify("Playing ${tracks.size} tracks next")
            }
            override fun addItemToQueue(item: CatalogItem) = withCollectionTracks(item, allPages = true, verb = "queue") { _, tracks ->
                tracks.forEach { addToQueue(it) }
                app.player.notify("Added ${tracks.size} tracks to the queue")
            }
            override fun startItemRadio(item: CatalogItem) = withCollectionTracks(item, allPages = false, verb = "play") { page, tracks ->
                val seed = page.radioVideoId?.let { id -> Track(id, page.title.ifBlank { item.title }, item.subtitle) } ?: tracks.first()
                startRadio(seed)
            }
            override fun saveItemOffline(item: CatalogItem) = withCollectionTracks(item, allPages = true, verb = "save") { _, tracks ->
                val summary = app.offline.save(tracks)
                app.player.notify(
                    when {
                        summary.queued > 0 -> "Queued ${summary.queued} tracks for offline playback"
                        summary.alreadySaved > 0 -> "Already saved on this computer"
                        else -> "These tracks cannot be saved offline"
                    }
                )
            }
            override fun shareItem(item: CatalogItem) {
                val link = cord.kasane.ui.components.catalogShareUrl(item) ?: return
                runCatching {
                    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(link), null)
                    app.player.notify("Link copied to clipboard")
                }.onFailure { app.player.notify("Could not copy the link.") }
            }
            override fun playList(tracks: List<Track>, index: Int, shuffle: Boolean) {
                val id = target
                if (remote == null || remoteName == null || id == null) return app.player.playCollection(tracks, index, shuffle)
                val start = if (shuffle && tracks.isNotEmpty()) tracks.indices.random() else index
                app.scope.launch { runCatching { remote.manager.handoff(id, cord.kasane.music.connect.Frame.Handoff("",
                    tracks.map { it.toMeta() }, start.coerceIn(0, (tracks.size - 1).coerceAtLeast(0)), 0, true, shuffle, "off")) } }
            }
            // YouTube Music ratings exist only while a session does; the UI hides the actions otherwise.
            override val likesEnabled: Boolean get() = app.account.session() != null
            override fun likeState(id: String): CloudLikeState? {
                app.likes.refresh(id)
                return likeStates[id]
            }
            override fun isLikePending(id: String) = id in likePending
            override fun toggleLike(track: Track) = app.likes.toggle(track)
            override fun toggleDislike(track: Track) {
                val disliking = app.likes.states.value[track.id] != CloudLikeState.DISLIKED
                app.likes.toggleDislike(track)
                if (disliking) {
                    if (remote != null) {
                        val idx = state.queue.indexOfFirst { it.id == track.id }
                        if (idx >= 0) nav.controls?.remove(idx)
                    } else {
                        app.player.removeTrack(track.id)
                    }
                }
            }
            override fun addToPlaylist(track: Track) = playlistPicker.open(track)
            override val openTrackDetails: (Track) -> Unit = { nav.detailsTrack = it }
            override fun lyrics(track: Track) {
                nav.lyricsTrack = track
                if (nav.nowPlaying) {
                    app.settings.update { it.copy(nowPlayingLyricsOpen = true) }
                } else {
                    nav.queueOpen = false
                    nav.lyricsOpen = true
                }
            }
            override fun share(track: Track) {
                val link = "https://music.youtube.com/watch?v=${track.id}"
                runCatching {
                    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(link), null)
                    app.player.notify("Link copied to clipboard")
                }.onFailure { app.player.notify("Could not copy the link.") }
            }
            override fun linksFor(id: String) = trackLinks[id]
            override fun loadLinks(track: Track) {
                if (track.isLocal || track.sourceProvider != "youtube" || !track.id.matches(Regex("[A-Za-z0-9_-]{11}"))) return
                if (trackLinks.containsKey(track.id)) return
                app.scope.launch { runCatching { app.catalog.loadTrackLinks(track.id) } }
            }
            // Offline badge states mirror Android's OfflineBadge→menu mapping.
            override fun offlineBadge(track: Track): cord.kasane.desktop.offline.OfflineBadge? =
                if (cord.kasane.desktop.offline.DesktopOffline.canSave(track)) app.offline.badge(track) else null
            override fun saveOffline(track: Track) {
                app.scope.launch {
                    val summary = app.offline.save(listOf(track))
                    app.player.notify(if (summary.queued > 0) "Saving for offline playback"
                        else if (summary.alreadySaved > 0) "Already saved on this computer" else "This song cannot be saved offline")
                }
            }
            override fun removeOffline(track: Track) = app.offline.remove(track.id)
            override fun retryOffline(track: Track) = app.offline.retry(track.id)
            override val offlineOnly: Boolean get() = app.offline.offlineOnly
            override fun trackMood(id: String) = app.intelligence.moodFor(id)
        }
    }
    val controls = remember(remoteName, state.shuffle, state.repeat) {
        object : PlayerControls {
            override fun toggle() = routed({ app.player.toggle() }, "toggle")
            override fun next() = routed({ app.player.next() }, "next")
            override fun previous() = routed({ app.player.previous() }, "previous")
            override fun seek(sec: Double) = routed({ app.player.seek(sec) }, "seek", kotlinx.serialization.json.buildJsonObject { put("positionMs", (sec * 1000).toLong()) })
            override fun setVolume(v: Float) = if (remote != null && remoteName != null) remote.setVolume(v) else app.player.setVolume(v)
            override fun toggleShuffle() = routed({ app.player.toggleShuffle() }, "setShuffle", kotlinx.serialization.json.buildJsonObject { put("enabled", !state.shuffle) })
            override fun cycleRepeat() = routed({ app.player.cycleRepeat() }, "setRepeat", kotlinx.serialization.json.buildJsonObject {
                put("mode", cord.kasane.desktop.playback.RepeatMode.entries[(state.repeat.ordinal + 1) % 3].name.lowercase()) })
            override fun playIndex(i: Int) = routed({ app.player.playIndex(i) }, "playQueueIndex", kotlinx.serialization.json.buildJsonObject { put("index", i); put("queueRev", remote?.queueRev() ?: 0) })
            override fun remove(i: Int) = routed({ app.player.removeAt(i) }, "removeQueueIndex", kotlinx.serialization.json.buildJsonObject { put("index", i); put("queueRev", remote?.queueRev() ?: 0) })
            override fun move(from: Int, to: Int) = routed({ app.player.move(from, to) }, "moveQueue", kotlinx.serialization.json.buildJsonObject { put("from", from); put("to", to); put("queueRev", remote?.queueRev() ?: 0) })
            override fun selectRadioChip(chip: cord.kasane.music.provider.RadioChip) {
                if (remote == null || remoteName == null) app.player.selectRadioChip(chip)
            }
        }
    }
    val openSettings = { nav.nowPlaying = false; nav.stack = emptyList(); nav.tab = Tab.SETTINGS; nav.connectOpen = true }
    androidx.compose.runtime.SideEffect { nav.controls = controls }
    val openMore: (String) -> Unit = { id -> nav.stack = nav.stack + CatalogItem(id, CatalogKind.PLAYLIST.takeIf { id.startsWith("VL") } ?: CatalogKind.ALBUM, "") }

    val prefs by app.settings.prefs.collectAsState()
    val accountState by app.account.state.collectAsState()
    // Seed sidebar playlists from disk cache immediately, then refresh in the background when online.
    var sidebarPlaylists by remember(accountState) {
        mutableStateOf(
            if (accountState is AccountState.SignedIn) loadCachedPlaylists(app.sidebarPlaylistsFile)
            else listOf(YtmLikedSongs),
        )
    }
    androidx.compose.runtime.LaunchedEffect(accountState, prefs.offlineOnly) {
        if (accountState is AccountState.SignedIn && !prefs.offlineOnly) {
            val refreshed = try {
                val page = app.catalog.collection(cord.kasane.music.provider.AccountCollection.PLAYLISTS, null)
                normalizeSidebarPlaylists(page.shelves.flatMap { it.items })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (refreshed != null && refreshed.isNotEmpty()) {
                sidebarPlaylists = refreshed
                withContext(Dispatchers.IO) { saveCachedPlaylists(app.sidebarPlaylistsFile, refreshed) }
            }
        } else if (accountState !is AccountState.SignedIn) {
            sidebarPlaylists = listOf(YtmLikedSongs)
        }
    }
    Box(Modifier.fillMaxSize().studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
        // A stored session being validated must not flash the first-run flow — hold a splash.
        if (!prefs.onboardingDone && accountState == AccountState.Checking) {
            OnboardingSplash()
        // A live session skips the first-run flow even if `onboardingDone` was lost or never set.
        } else if (cord.kasane.music.auth.SessionPolicy.showsOnboarding(prefs.onboardingDone, accountState)) {
            OnboardingScreen(app, onDone = {})
        } else Box(Modifier.fillMaxSize()) {
            val activeSidePane: SidePane? = when {
                nav.lyricsOpen && (state.current != null || nav.lyricsTrack != null) -> SidePane.LYRICS
                nav.queueOpen -> SidePane.QUEUE
                else -> null
            }
            var lastSidePane by remember { mutableStateOf(SidePane.QUEUE) }
            if (activeSidePane != null) lastSidePane = activeSidePane
            val panelTab: (SidePane) -> Unit = {
                lastSidePane = it
                if (activeSidePane != null) { nav.queueOpen = it == SidePane.QUEUE; nav.lyricsOpen = it == SidePane.LYRICS; if (it == SidePane.QUEUE) nav.lyricsTrack = null }
            }

            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val winWidth = maxWidth
                val winHeight = maxHeight
                val layout = prefs.layout
                // A request from the player bar or a track menu (queue, lyrics) shows the panel for now without changing the preference.
                val requestedLayout = if (activeSidePane != null) layout.copy(nowPlayingPanel = NowPlayingPref.Shown) else layout
                val hasQueue = state.queue.isNotEmpty()
                val eff = adaptPanels(winWidth.value.toInt(), if (hasQueue) requestedLayout else requestedLayout.copy(nowPlayingPanel = NowPlayingPref.Hidden))
                val compactNav = eff.useBottomNavigation
                val overlaySidePane = eff.nowPlaying == NowPlayingMode.Drawer
                val inlinePanel = eff.nowPlaying == NowPlayingMode.Inline
                val panelVisible = eff.nowPlaying != NowPlayingMode.Off
                val shortRail = winHeight < 480.dp
                val sidePaneWidth = if (overlaySidePane) (winWidth - 16.dp).coerceIn(180.dp, 380.dp).coerceAtLeast(1.dp) else PanelMetrics.NOW_PLAYING.dp
                val closePanel: () -> Unit = {
                    nav.queueOpen = false; nav.lyricsOpen = false; nav.lyricsTrack = null
                    if (layout.nowPlayingPanel == NowPlayingPref.Shown) app.settings.setLayout(layout.toggleNowPlaying())
                }
                val togglePanel: () -> Unit = { if (panelVisible) closePanel() else app.settings.setLayout(layout.toggleNowPlaying()) }
                androidx.compose.runtime.SideEffect {
                    nav.toggleNowPlayingPanel = if (hasQueue) togglePanel else null
                    nav.closeDrawer = { if (overlaySidePane) { closePanel(); true } else false }
                    nav.panelVisible = panelVisible; nav.closePanelFn = closePanel
                }
                val sidebarWidth by androidx.compose.animation.core.animateDpAsState(eff.sidebarWidthDp.dp, cord.kasane.studio.theme.StudioMotion.panel(false), label = "sidebarWidth")
                var drawnSidebar by remember { mutableStateOf(eff.sidebar) }
                if (eff.sidebar != SidebarMode.Hidden) drawnSidebar = eff.sidebar
                var drawnSidebarWidth by remember { mutableStateOf(eff.sidebarWidthDp.coerceAtLeast(PanelMetrics.SIDEBAR_COMPACT)) }
                if (eff.sidebarWidthDp > 0) drawnSidebarWidth = eff.sidebarWidthDp

                Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                if (!compactNav) ShellTopBar(
                    sidebarPref = layout.sidebar, sidebarMode = eff.sidebar, showSidebarToggle = true,
                    onToggleSidebar = { app.settings.setLayout(layout.toggleSidebarWidth()) },
                    onSelectSidebar = { app.settings.setLayout(layout.copy(sidebar = it)) },
                    onResetLayout = { app.settings.setLayout(layout.reset()) },
                    panelVisible = panelVisible, canTogglePanel = hasQueue, onTogglePanel = togglePanel,
                    search = {
                        StudioSearchField(
                            value = nav.searchQuery,
                            onValueChange = nav::updateSearchQuery,
                            placeholder = if (prefs.offlineOnly) "Search saved music" else "Search songs, albums, artists",
                            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                            clearLabel = "Clear search",
                            onSearch = nav::openSearch,
                            height = 36.dp,
                            fieldModifier = Modifier.focusRequester(nav.searchFocus).onFocusChanged { nav.typing = it.isFocused },
                        )
                    },
                )
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (!compactNav && sidebarWidth > 0.5.dp) {
                        Box(Modifier.width(sidebarWidth).fillMaxHeight().clipToBounds()) {
                            ShellSidebar(
                                mode = drawnSidebar,
                                targetWidth = if (drawnSidebar == SidebarMode.Compact) PanelMetrics.SIDEBAR_COMPACT.dp else drawnSidebarWidth.dp,
                                destinations = listOf(Tab.HOME, Tab.SEARCH, Tab.LIBRARY).map { t ->
                                    when (t) {
                                        Tab.SEARCH -> StudioDestination(t.name, t.label, KasaneIcons.Search, KasaneIcons.SearchFilled)
                                        Tab.LIBRARY -> StudioDestination(t.name, t.label, KasaneIcons.Library, KasaneIcons.LibraryFilled)
                                        else -> StudioDestination(t.name, t.label, KasaneIcons.Home, KasaneIcons.HomeFilled)
                                    }
                                },
                                selected = nav.tab.name.takeIf { nav.stack.isEmpty() },
                                playlists = {
                                    if (accountState is AccountState.SignedIn && !prefs.offlineOnly) {
                                        StudioText("Playlists", Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp),
                                            style = Studio.type.label, color = Studio.colors.inkSecondary)
                                        sidebarPlaylists.forEach { item ->
                                            val icon = KasaneIcons.PlaylistPlay
                                            cord.kasane.studio.components.StudioSidebarItem(
                                                StudioDestination(item.id, item.title, icon, icon),
                                                selected = nav.stack.lastOrNull()?.let { it.kind == item.kind && it.id == item.id } == true,
                                                compact = false,
                                                leading = {
                                                    if (item.id == cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID && item.artwork.isNullOrBlank()) {
                                                        cord.kasane.ui.components.LikedSongsArtwork(Modifier.size(28.dp), StudioShapes.round8)
                                                    } else {
                                                        Artwork(item.artwork, 28.dp, StudioShapes.round8)
                                                    }
                                                },
                                                onClick = {
                                                    nav.nowPlaying = false
                                                    nav.connectOpen = false
                                                    nav.tab = Tab.LIBRARY
                                                    nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Playlists
                                                    nav.stack = listOf(item)
                                                },
                                            )
                                        }
                                    }
                                },
                                onSelect = { key -> nav.tab = Tab.valueOf(key); nav.stack = emptyList(); nav.connectOpen = false },
                                profile = {
                                    ProfileMenu(
                                        app = app,
                                        selected = nav.tab == Tab.PROFILE && nav.stack.isEmpty(),
                                        compact = drawnSidebar == SidebarMode.Compact,
                                        onAccount = { nav.openProfile() },
                                        onHistory = { nav.nowPlaying = false; nav.stack = emptyList(); nav.connectOpen = false; nav.libraryTab = cord.kasane.music.presentation.LibraryTab.History; nav.tab = Tab.LIBRARY },
                                        onDownloads = { nav.nowPlaying = false; nav.stack = emptyList(); nav.connectOpen = false; nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Saved; nav.tab = Tab.LIBRARY },
                                        onConnect = { nav.nowPlaying = false; nav.stack = emptyList(); nav.tab = Tab.SETTINGS; nav.connectOpen = true },
                                        onSettings = { nav.nowPlaying = false; nav.stack = emptyList(); nav.tab = Tab.SETTINGS; nav.connectOpen = false },
                                    )
                                },
                                footer = StudioDestination(Tab.SETTINGS.name, Tab.SETTINGS.label, KasaneIcons.Settings, KasaneIcons.SettingsFilled),
                                footerSelected = nav.tab == Tab.SETTINGS,
                                onFooter = { nav.tab = Tab.SETTINGS; nav.stack = emptyList(); nav.connectOpen = false },
                            )
                        }
                        StudioVerticalDivider()
                    }
                    Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 1400.dp).fillMaxSize()) {
                        val goToSearch = nav::openSearch
                        val goToHome: () -> Unit = {
                            nav.nowPlaying = false
                            nav.stack = emptyList()
                            nav.connectOpen = false
                            nav.tab = Tab.HOME
                        }
                        val goToSaved: () -> Unit = {
                            nav.nowPlaying = false
                            nav.stack = emptyList()
                            nav.connectOpen = false
                            nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Saved
                            nav.tab = Tab.LIBRARY
                        }
                        val top = nav.stack.lastOrNull()
                        if (top != null) {
                            Column(Modifier.fillMaxSize()) {
                                SubScreenHeader(
                                    title = top.kind.label.removeSuffix("s"),
                                    onBack = { nav.back() },
                                )
                                saveable.SaveableStateProvider("browse:${nav.stack.size}:${top.id}") {
                                    BrowseScreen(app, top, actions, openMore, onOpenSearch = goToSearch)
                                }
                            }
                        } else Crossfade(nav.tab, animationSpec = cord.kasane.ui.theme.KasaneMotion.effectsDefault(), label = "tabSwitch") { tab ->
                            saveable.SaveableStateProvider(tab.name) {
                            when (tab) {
                                Tab.HOME -> HomeScreen(
                                    app = app,
                                    actions = actions,
                                    onMore = openMore,
                                    onShowAllSaved = goToSaved,
                                    onOpenSearch = goToSearch,
                                    sessionMood = sessionMood,
                                    onOpenMood = { nav.moodOpen = true },
                                    onResetMood = app.intelligence::resetMoodToAuto,
                                )
                                Tab.SEARCH -> SearchScreen(
                                    app = app,
                                    actions = actions,
                                    focus = nav.searchFocus,
                                    query = nav.searchQuery,
                                    onQueryChange = { nav.searchQuery = it },
                                    onTyping = { nav.typing = it },
                                    onOpenSaved = goToSaved,
                                    showSearchField = compactNav,
                                )
                                Tab.LIBRARY -> LibraryScreen(
                                    app = app,
                                    actions = actions,
                                    tab = nav.libraryTab,
                                    onPlaylistsLoaded = { loaded ->
                                        sidebarPlaylists = loaded
                                        app.scope.launch(Dispatchers.IO) { saveCachedPlaylists(app.sidebarPlaylistsFile, loaded) }
                                    },
                                    onOpenSearch = goToSearch,
                                    onOpenHome = goToHome,
                                ) { nav.libraryTab = it }
                                Tab.PROFILE -> ProfileScreen(
                                    app = app,
                                    onBack = { nav.back() },
                                    onOpenLikes = {
                                        nav.tab = Tab.LIBRARY; nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Playlists
                                        if (accountState is AccountState.SignedIn) nav.stack = listOf(YtmLikedSongs)
                                    },
                                    onOpenHistory = { nav.libraryTab = cord.kasane.music.presentation.LibraryTab.History; nav.tab = Tab.LIBRARY },
                                    onOpenDownloads = { nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Saved; nav.tab = Tab.LIBRARY },
                                    onOpenConnect = { nav.tab = Tab.SETTINGS; nav.connectOpen = true },
                                    onOpenSettings = { nav.tab = Tab.SETTINGS; nav.connectOpen = false },
                                )
                                Tab.SETTINGS -> if (nav.connectOpen) {
                                    Column(Modifier.fillMaxSize()) {
                                        SubScreenHeader(
                                            title = "Kasane Connect",
                                            onBack = { nav.back() },
                                        )
                                        ConnectSettings(app)
                                    }
                                } else SettingsScreen(
                                    app = app,
                                    onConnect = { nav.connectOpen = true },
                                    onAccount = { nav.openProfile() },
                                    onManageSaved = { nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Saved; nav.tab = Tab.LIBRARY },
                                )
                            }
                        }
                    }
                    }
                    }
                    // Inline side-panel on ≥840 dp windows; on narrower windows it renders as an overlay drawer below
                    AnimatedVisibility(
                        visible = inlinePanel,
                        enter = expandHorizontally(cord.kasane.ui.theme.KasaneMotion.spatialDefault(), expandFrom = androidx.compose.ui.Alignment.Start) + fadeIn(cord.kasane.ui.theme.KasaneMotion.effectsDefault()),
                        exit = shrinkHorizontally(cord.kasane.ui.theme.KasaneMotion.spatialDefault(), shrinkTowards = androidx.compose.ui.Alignment.Start) + fadeOut(cord.kasane.ui.theme.KasaneMotion.effectsDefault()),
                    ) {
                        Row(Modifier.width(sidePaneWidth).fillMaxHeight()) {
                            StudioVerticalDivider()
                            Box(Modifier.fillMaxSize().studioSurface(Studio.colors.raised), propagateMinConstraints = true) {
                                PanelBody(lastSidePane, panelTab, state, controls, actions, app, nav.lyricsTrack, closePanel)
                            }
                        }
                    }
                }
                }
                if (overlaySidePane) {
                    Box(
                        Modifier
                            .fillMaxSize().padding(top = if (compactNav) 0.dp else ShellTopBarHeight)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { closePanel() },
                    )
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = overlaySidePane,
                    modifier = Modifier.align(androidx.compose.ui.Alignment.CenterEnd).padding(top = if (compactNav) 0.dp else ShellTopBarHeight),
                    enter = slideInHorizontally(cord.kasane.ui.theme.KasaneMotion.spatialDefault()) { it } + fadeIn(cord.kasane.ui.theme.KasaneMotion.effectsDefault()),
                    exit = slideOutHorizontally(cord.kasane.ui.theme.KasaneMotion.spatialDefault()) { it } + fadeOut(cord.kasane.ui.theme.KasaneMotion.effectsDefault()),
                ) {
                    Row(Modifier.width(sidePaneWidth).fillMaxHeight()) {
                        StudioVerticalDivider()
                        Box(Modifier.fillMaxSize().studioSurface(Studio.colors.raised), propagateMinConstraints = true) {
                            PanelBody(lastSidePane, panelTab, state, controls, actions, app, nav.lyricsTrack, closePanel)
                        }
                    }
                }
                }
                }
                val automixCfg = cord.kasane.desktop.DesktopSettings.automixSettingsOf(prefs)
                if (state.queue.isNotEmpty()) PlayerBar(state, controls, actions, nav.panelVisible && lastSidePane == SidePane.QUEUE,
                    onToggleQueue = { if (nav.panelVisible && lastSidePane == SidePane.QUEUE) nav.closePanelFn?.invoke() else { lastSidePane = SidePane.QUEUE; nav.queueOpen = true; nav.lyricsOpen = false } },
                    onExpand = { if (state.current != null) nav.nowPlaying = true },
                    deviceButton = { DeviceButton(app, openSettings) }, deviceLabel = remoteName?.let { "Playing on $it" },
                    lyricsOpen = nav.panelVisible && lastSidePane == SidePane.LYRICS, onToggleLyrics = { if (nav.panelVisible && lastSidePane == SidePane.LYRICS) nav.closePanelFn?.invoke() else { lastSidePane = SidePane.LYRICS; nav.lyricsTrack = null; nav.lyricsOpen = true; nav.queueOpen = false } },
                    workChip = { BackgroundWorkChip(app.backgroundWork.bus) },
                    automixChip = {
                        cord.kasane.ui.screens.AutomixStatusPill(
                            settings = automixCfg,
                            onClick = { nav.automixOpen = true },
                            showWhenOff = true,
                        )
                    })
                // Compact Studio bottom bar when window width < 600 dp (tiling column / phone-width)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth < PanelMetrics.BOTTOM_NAV_BELOW.dp) {
                        val showLabels = maxWidth >= 380.dp && maxHeight >= 300.dp
                        Box(Modifier.fillMaxWidth().studioSurface(Studio.colors.raised), propagateMinConstraints = true) {
                            Column {
                                StudioDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(if (showLabels) 56.dp else 46.dp)
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    listOf(Tab.HOME, Tab.SEARCH, Tab.LIBRARY, Tab.SETTINGS, Tab.PROFILE).forEach { t ->
                                        val selected = nav.tab == t
                                        StudioBottomNavItem(
                                            label = t.label,
                                            icon = when (t) {
                                                Tab.HOME -> if (selected) KasaneIcons.HomeFilled else KasaneIcons.Home
                                                Tab.SEARCH -> if (selected) KasaneIcons.SearchFilled else KasaneIcons.Search
                                                Tab.LIBRARY -> if (selected) KasaneIcons.LibraryFilled else KasaneIcons.Library
                                                Tab.SETTINGS -> if (selected) KasaneIcons.SettingsFilled else KasaneIcons.Settings
                                                Tab.PROFILE -> KasaneIcons.AccountCircle
                                            },
                                            selected = selected,
                                            showLabel = showLabels,
                                            onClick = {
                                                if (t == Tab.PROFILE) nav.openProfile()
                                                else { nav.tab = t; nav.stack = emptyList(); nav.connectOpen = false }
                                            },
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val automixCfgForOverlay = cord.kasane.desktop.DesktopSettings.automixSettingsOf(prefs)
            nav.detailsTrack?.let { track ->
                val close = { nav.detailsTrack = null }
                StudioDialog("Track details", close, StudioDialogAction("Close", close)) {
                    DesktopTrackFacts(app, track, app.offline.badge(track))
                }
            }
            val showNowPlaying = nav.nowPlaying && state.current != null
            val npSlide by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (showNowPlaying) 0f else 1f,
                animationSpec = cord.kasane.ui.theme.KasaneMotion.spatialDefault(),
                label = "nowPlayingSpringSlide",
            )
            val npAlpha by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (showNowPlaying) 1f else 0f,
                animationSpec = cord.kasane.ui.theme.KasaneMotion.effectsDefault(),
                label = "nowPlayingSpringAlpha",
            )
            if (showNowPlaying || npAlpha > 0.01f) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wideNowPlaying = maxWidth >= 1180.dp && maxHeight >= 640.dp
                    val slidePx = with(LocalDensity.current) { (maxHeight * 0.14f * npSlide).roundToPx() }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .offset { androidx.compose.ui.unit.IntOffset(0, slidePx) }
                            .graphicsLayer { alpha = npAlpha.coerceIn(0f, 1f) },
                    ) {
                        NowPlaying(
                        state = state,
                        controls = controls,
                        actions = actions,
                        onClose = { nav.nowPlaying = false },
                        deviceButton = { DeviceButton(app, openSettings) },
                        deviceLabel = remoteName?.let { "Playing on $it" },
                        queueOpen = prefs.nowPlayingQueueOpen,
                        onToggleQueue = {
                            val next = !prefs.nowPlayingQueueOpen
                            app.settings.update {
                                it.copy(
                                    nowPlayingQueueOpen = next,
                                    nowPlayingLyricsOpen = if (next && !wideNowPlaying) false else it.nowPlayingLyricsOpen,
                                )
                            }
                        },
                        lyricsOpen = prefs.nowPlayingLyricsOpen,
                        onToggleLyrics = {
                            val next = !prefs.nowPlayingLyricsOpen
                            if (!next) nav.lyricsTrack = null
                            app.settings.update {
                                it.copy(
                                    nowPlayingLyricsOpen = next,
                                    nowPlayingQueueOpen = if (next && !wideNowPlaying) false else it.nowPlayingQueueOpen,
                                )
                            }
                        },
                        lyricsContent = {
                            LyricsPanel(app, state, controls, track = nav.lyricsTrack) {
                                nav.lyricsTrack = null
                                app.settings.update { it.copy(nowPlayingLyricsOpen = false) }
                            }
                        },
                        stageLyrics = { close -> LyricsPanel(app, state, controls, track = nav.lyricsTrack, stage = true, onClose = close) },
                        detailsContent = {
                            state.current?.let { track -> DesktopTrackFacts(app, track, app.offline.badge(track)) }
                        },
                        workChip = { BackgroundWorkChip(app.backgroundWork.bus) },
                        automixChip = {
                            cord.kasane.ui.screens.AutomixStatusPill(
                                settings = automixCfgForOverlay,
                                onClick = { nav.automixOpen = true },
                                showWhenOff = true,
                            )
                        },
                        sessionMood = sessionMood,
                        onOpenMood = { nav.moodOpen = true },
                        onResetMood = app.intelligence::resetMoodToAuto,
                    )
                    }
                }
            }
            if (nav.automixOpen) {
                cord.kasane.ui.screens.AutomixQuickDialog(
                    settings = automixCfgForOverlay,
                    onChange = app.settings::setAutomixSettings,
                    onDismiss = { nav.automixOpen = false },
                )
            }
            if (nav.moodOpen) {
                StudioDialog(title = "Listening mood", onDismiss = { nav.moodOpen = false }, confirm = StudioDialogAction("Done", { nav.moodOpen = false }, StudioButtonKind.Quiet)) {
                        MoodSelectorContent(
                            session = sessionMood,
                            onOverrideMood = app.intelligence::overrideMood,
                            onResetToAuto = app.intelligence::resetMoodToAuto,
                            modifier = Modifier.widthIn(max = 520.dp),
                        )
                    }
            }
            PlaylistPickerDialog(playlistPicker)
            PairingPrompts(app)
            localState.notice?.let { notice ->
                Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 96.dp).studioSurface(Studio.colors.inkPrimary, StudioShapes.round12), propagateMinConstraints = true) {
                    StudioText(notice, color = Studio.colors.ground, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                }
            }
        }
    }
}

@Composable
private fun StudioRailItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    showLabel: Boolean,
    onClick: () -> Unit,
) {
    val colors = Studio.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .width(56.dp)
            .height(if (showLabel) 52.dp else 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    selected -> colors.track
                    hovered -> colors.control
                    else -> Color.Transparent
                },
            )
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClickLabel = label,
                onClick = onClick,
            ),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Column(
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            StudioIcon(icon, if (selected) colors.inkPrimary else colors.inkSecondary, modifier = Modifier.size(18.dp), contentDescription = if (showLabel) null else label)
            if (showLabel) {
                StudioText(
                    text = label,
                    style = Studio.type.label,
                    color = if (selected) colors.inkPrimary else colors.inkSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun StudioBottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    showLabel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Studio.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    selected -> colors.track
                    hovered -> colors.control
                    else -> Color.Transparent
                },
            )
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClickLabel = label,
                onClick = onClick,
            ),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Column(
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            StudioIcon(icon, if (selected) colors.inkPrimary else colors.inkSecondary, modifier = Modifier.size(18.dp), contentDescription = if (showLabel) null else label)
            if (showLabel) {
                StudioText(
                    text = label,
                    style = Studio.type.label,
                    color = if (selected) colors.inkPrimary else colors.inkSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun SubScreenHeader(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        StudioIconButton(KasaneIcons.ArrowBack, "Back", onBack, tint = Studio.colors.inkSecondary)
        Spacer(Modifier.width(4.dp))
        StudioText(title, style = Studio.type.h2)
    }
}

/** The Now Playing panel body: a two-tab header (Up next, Lyrics) above the existing queue and lyrics panels. */
@Composable
private fun PanelBody(
    tab: SidePane, onTab: (SidePane) -> Unit, state: cord.kasane.desktop.playback.PlayerState, controls: PlayerControls,
    actions: Actions, app: cord.kasane.desktop.DesktopApp, lyricsTrack: Track?, onClose: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(cord.kasane.studio.theme.Studio.colors.ground)) {
        Box(Modifier.padding(12.dp)) {
            cord.kasane.studio.components.StudioSegmented(listOf("Up next", "Lyrics"), tab.ordinal, { onTab(SidePane.entries[it]) })
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                SidePane.QUEUE -> QueuePanel(state, controls, actions) { onClose() }
                SidePane.LYRICS -> LyricsPanel(app, state, controls, track = lyricsTrack) { onClose() }
            }
        }
    }
}


@Composable
private fun DesktopTrackFacts(app: DesktopApp, track: Track, badge: cord.kasane.desktop.offline.OfflineBadge?) {
    val cachedAnalysis by produceState<cord.kasane.music.analysis.TrackAnalysis?>(null, track.id) {
        value = withContext(Dispatchers.IO) { app.analysis.analysisFor(track.id) }
    }
    val metadata by produceState<cord.kasane.music.metadata.TrackMetadata?>(null, track.id) {
        value = withContext(Dispatchers.IO) { app.metadata.stored(track.id) }
    }
    val fresh by app.analysis.analyses.collectAsState()
    val offline = when (badge) {
        cord.kasane.desktop.offline.OfflineBadge.SAVED -> OfflineState.SAVED
        cord.kasane.desktop.offline.OfflineBadge.DOWNLOADING -> OfflineState.DOWNLOADING
        cord.kasane.desktop.offline.OfflineBadge.QUEUED -> OfflineState.QUEUED
        cord.kasane.desktop.offline.OfflineBadge.FAILED -> OfflineState.FAILED
        null -> null
    }
    TrackDetails(track, TrackFacts.of(track, fresh[track.id] ?: cachedAnalysis, offline, metadata)) {
        Artwork(track.thumbnailUri, 56.dp, StudioShapes.round8)
    }
}

private val sidebarJson = Json { ignoreUnknownKeys = true }
private val sidebarListSerializer = ListSerializer(CatalogItem.serializer())

private fun normalizeSidebarPlaylists(items: List<CatalogItem>): List<CatalogItem> =
    (sequenceOf(YtmLikedSongs) + items.asSequence())
        .filter { it.kind == CatalogKind.PLAYLIST }
        .distinctBy { it.id }
        .take(8)
        .toList()

private fun loadCachedPlaylists(file: File): List<CatalogItem> =
    runCatching {
        if (!file.isFile) return@runCatching listOf(YtmLikedSongs)
        normalizeSidebarPlaylists(sidebarJson.decodeFromString(sidebarListSerializer, file.readText()))
    }.getOrDefault(listOf(YtmLikedSongs))

private fun saveCachedPlaylists(file: File, items: List<CatalogItem>) {
    runCatching {
        val bounded = normalizeSidebarPlaylists(items)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(sidebarJson.encodeToString(sidebarListSerializer, bounded))
        if (!tmp.renameTo(file)) {
            file.writeText(sidebarJson.encodeToString(sidebarListSerializer, bounded))
            tmp.delete()
        }
    }
}
