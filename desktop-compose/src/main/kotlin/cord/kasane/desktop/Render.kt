package cord.kasane.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import cord.kasane.desktop.ui.DesktopArtworkLoader
import cord.kasane.desktop.ui.KasaneTheme
import cord.kasane.desktop.ui.KasaneWindow
import cord.kasane.desktop.ui.Nav
import cord.kasane.desktop.ui.ScaledDensity
import cord.kasane.desktop.ui.Tab
import cord.kasane.music.model.CatalogKind
import cord.kasane.ui.settings.ThemeMode
import cord.kasane.ui.theme.AccentPresets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/**
 * `--render DIR`: draws the real window composition offscreen (no window, no
 * sound) after starting real playback, and writes PNGs across screens, themes,
 * accents, interactive menus, and window sizes.
 */
/** Saved-music index + cover + audio bytes written before DesktopApp reads them — gives the
 *  offline Home shot real local sections (saved shelf + history) instead of an empty state.
 *  Byte files are mandatory: startup `verifySaved` marks index rows without bytes as failed. */
private fun seedOfflineFixture(root: File) {
    val art = File(root, "offline/art").apply { mkdirs() }
    val saved = File(root, "offline/saved").apply { mkdirs() }
    val spec = listOf(
        Pair("Offline Artist", "Saved Album"),
        Pair("Offline Artist", "Saved Album"),
        Pair("Second Artist", "Night Drive"),
        Pair("Second Artist", "Night Drive"),
        Pair("Kim Petras", "Feed the Beast"),
        Pair("Kim Petras", null),
        Pair("Offline Artist", "Saved Album"),
        Pair("Second Artist", "Night Drive"),
        Pair("Kim Petras", "Feed the Beast"),
        Pair("Offline Artist", "Afterlight"),
        Pair("Offline Artist", "Afterlight"),
        Pair("Second Artist", "Afterlight"),
        Pair("Kim Petras", null),
        Pair("Offline Artist", "Afterlight"),
    )
    val records = spec.mapIndexed { i, (artist, album) ->
        val n = i + 1
        val id = "savedTrack%02d".format(n)
        val key = "ytm:$id:140"
        val audio = if (System.getenv("KASANE_MD3E_EVIDENCE") == "1") {
            // Real silent PCM fixture: exercise presentation without network or speakers.
            val pcm = ByteArray(8000 * 2 * 120)
            java.io.ByteArrayOutputStream().apply {
                val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                header.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray())
                header.putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
                header.put("data".toByteArray()).putInt(pcm.size)
                write(header.array()); write(pcm)
            }.toByteArray()
        } else ByteArray(1024) { it.toByte() }
        File(saved, key).writeBytes(audio)
        File(art, "$id.img").writeBytes(solidPng(0x33691E + n * 0x201408))
        val albumJson = album?.let { ",\"album\":\"$it\"" } ?: ""
        """{"videoId":"$id","cacheKey":"$key","itag":140,"mimeType":"audio/webm","contentLength":${audio.size},"state":"saved","pinned":true,"track":{"id":"$id","title":"Saved Song $n","artist":"$artist"$albumJson}}"""
    }
    File(root, "offline").mkdirs()
    File(root, "offline/index.json").writeText("""{"records":[${records.joinToString(",")}],"transient":[]}""")
    // Enriched genres for the offline browser's Genres view — store format of FileMetadataStore.
    val genres = spec.mapIndexed { i, (artist, _) ->
        val id = "savedTrack%02d".format(i + 1)
        """"$id":{"genres":[${if (artist == "Kim Petras") "\"Pop\"" else "\"Synthwave\",\"Pop\""}]}"""
    }
    File(root, "metadata.json").writeText("{${genres.joinToString(",")}}")
    if (System.getenv("KASANE_MD3E_EVIDENCE") == "1") {
        File(root, "settings.json").writeText("""{"sessionMode":"GUEST","offlineOnly":true,"volume":0.0}""")
        File(root, "lyrics.json").writeText("""{"savedTrack01":{"providerId":"local","rawFormat":"lrc","rawPayload":"[00:00.00]A quiet start\n[00:06.00]The music stays with you\n[00:12.00]Another line begins\n[00:18.00]A little room to listen","userPicked":true}}""")
    }
}

private fun solidPng(rgb: Int): ByteArray {
    val img = java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.color = java.awt.Color(rgb)
    g.fillRect(0, 0, 64, 64)
    g.dispose()
    val bytes = java.io.ByteArrayOutputStream()
    javax.imageio.ImageIO.write(img, "png", bytes)
    return bytes.toByteArray()
}

@OptIn(ExperimentalComposeUiApi::class)
fun runRender(out: File, scale: Double = 1.0): Int {
    val root = kotlin.io.path.createTempDirectory("kasane-render").toFile()
    seedOfflineFixture(root)
    return DesktopApp(
    audioOutput = "null",
    root = root,
    autoStartConnect = false,
).use { app ->
    out.mkdirs()
    val offlineEvidence = System.getenv("KASANE_MD3E_EVIDENCE") == "1"
    app.player.setVolume(0f)
    if (!offlineEvidence) {
    val track = runBlocking { app.catalog.search("Massive Attack Teardrop", CatalogKind.SONG, null).tracks.first() }
    app.player.playTrack(track)
    runBlocking { withTimeout(30_000) { app.player.state.first { it.isPlaying && it.queue.size > 5 } } }
    }
    val nav = Nav()
    val loader = DesktopArtworkLoader(app.http)
    var mode by mutableStateOf(ThemeMode.DARK)
    var seed by mutableStateOf(cord.kasane.ui.theme.channelDefaultSeed(BuildInfo.isNightly))

    // The canvas stays 1320x860 px while the scale goes to the density: the dp viewport
    // shrinks to 1320/scale, so renders show the same layout a scaled user actually sees.
    val evidenceWidth = System.getenv("KASANE_RENDER_WIDTH")?.toIntOrNull()?.coerceIn(360, 2560) ?: 1320
    val evidenceHeight = System.getenv("KASANE_RENDER_HEIGHT")?.toIntOrNull()?.coerceIn(320, 1600) ?: 860
    val scene = ImageComposeScene(evidenceWidth, evidenceHeight, Density(1f)) {
        val prefs = app.settings.prefs.value
        KasaneTheme(
            mode = mode,
            seed = seed,
            artwork = loader,
            dynamicAccents = false,
            monetStyle = prefs.monetStyle,
            tintSurfaces = prefs.tintSurfaces,
            pureBlack = prefs.pureBlack,
        ) { ScaledDensity(detected = scale, user = 1f) { KasaneWindow(app, nav) } }
    }
    var t = 0L
    fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            scene.render(t)
            t += 16_000_000
            Thread.sleep(16)
        }
    }
    fun shot(name: String, ms: Long = 2_000) {
        settle(ms)
        val png = scene.render(t).encodeToData(EncodedImageFormat.PNG) ?: return
        File(out, "$name.png").writeBytes(png.bytes)
        println("wrote ${File(out, "$name.png")}")
    }

    if (offlineEvidence) {
        shot("onboarding", 800)
        app.settings.update { it.copy(onboardingDone = true, offlineOnly = true) }
        app.player.playCollection(app.offline.records.value.mapNotNull { it.track })
        shot("home-offline", 1500)
        nav.tab = Tab.LIBRARY; shot("library", 800)
        fun frames(name: String, change: () -> Unit) {
            change()
            val renderNanos = mutableListOf<Long>()
            repeat(40) { i ->
                settle(16)
                val started = System.nanoTime()
                val frame = scene.render(t)
                renderNanos += System.nanoTime() - started
                frame.encodeToData(EncodedImageFormat.PNG)?.let {
                    File(out, "%s-%03d.png".format(name, i)).writeBytes(it.bytes)
                }
            }
            File(out, "$name-render-nanos.txt").writeText(renderNanos.joinToString("\n"))
        }
        frames("player-expand") { nav.nowPlaying = true }
        frames("player-collapse") { nav.nowPlaying = false }
        frames("queue-expand") { nav.queueOpen = true }
        frames("queue-collapse") { nav.queueOpen = false }
        nav.lyricsOpen = true
        shot("lyrics", 1000)
        nav.lyricsOpen = false
        nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Saved
        shot("library-saved", 800)
        if (evidenceWidth >= 1000) {
            val barPoint = Offset(100f, evidenceHeight - 35f)
            scene.sendPointerEvent(PointerEventType.Move, position = barPoint)
            settle(100)
            scene.sendPointerEvent(PointerEventType.Press, position = barPoint, buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
            scene.sendPointerEvent(PointerEventType.Release, position = barPoint, buttons = PointerButtons(), button = PointerButton.Secondary)
            shot("track-menu", 700)
            scene.sendPointerEvent(PointerEventType.Press, position = Offset(900f, 40f), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, position = Offset(900f, 40f), buttons = PointerButtons(), button = PointerButton.Primary)
        }
        nav.tab = Tab.SEARCH
        shot("search", 800)
        nav.tab = Tab.SETTINGS
        shot("settings", 800)
        // Exercise the real category click, not a parallel settings mock.
        scene.sendPointerEvent(PointerEventType.Press, position = Offset(400f, 180f), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, position = Offset(400f, 180f), buttons = PointerButtons(), button = PointerButton.Primary)
        shot("settings-category", 800)
        nav.connectOpen = true
        shot("connect", 800)
        nav.connectOpen = false
        nav.tab = Tab.PROFILE
        shot("profile", 800)
        // Studio 2.0 panels: every preference state, the compact tooltip, and the width animation.
        nav.tab = Tab.HOME
        fun layout(sidebar: cord.kasane.studio.layout.SidebarPref, panel: cord.kasane.studio.layout.NowPlayingPref) =
            app.settings.setLayout(cord.kasane.studio.layout.LayoutPrefs(sidebar, panel))
        layout(cord.kasane.studio.layout.SidebarPref.Expanded, cord.kasane.studio.layout.NowPlayingPref.Hidden); shot("panels-1-expanded", 1200)
        layout(cord.kasane.studio.layout.SidebarPref.Compact, cord.kasane.studio.layout.NowPlayingPref.Hidden); shot("panels-2-compact", 1200)
        scene.sendPointerEvent(PointerEventType.Move, position = Offset(36f, 118f))
        shot("panels-3-compact-tooltip", 1500)
        scene.sendPointerEvent(PointerEventType.Move, position = Offset(700f, 400f))
        layout(cord.kasane.studio.layout.SidebarPref.Hidden, cord.kasane.studio.layout.NowPlayingPref.Hidden); shot("panels-4-sidebar-hidden", 1200)
        layout(cord.kasane.studio.layout.SidebarPref.Expanded, cord.kasane.studio.layout.NowPlayingPref.Shown); shot("panels-5-both", 1500)
        layout(cord.kasane.studio.layout.SidebarPref.Hidden, cord.kasane.studio.layout.NowPlayingPref.Shown); shot("panels-6-panel-only", 1200)
        layout(cord.kasane.studio.layout.SidebarPref.Expanded, cord.kasane.studio.layout.NowPlayingPref.Hidden)
        settle(800)
        frames("panels-width") { layout(cord.kasane.studio.layout.SidebarPref.Compact, cord.kasane.studio.layout.NowPlayingPref.Shown) }
        layout(cord.kasane.studio.layout.SidebarPref.Expanded, cord.kasane.studio.layout.NowPlayingPref.Hidden)
        scene.close()
        return@use 0
    }
    shot("0-onboarding", 1_500)
    app.settings.update { it.copy(onboardingDone = true) }
    shot("1-home", 8_000)
    // Scroll further down Home to verify infinite FEmusic_home continuation shelves + TrackRows 4-per-col pager
    repeat(14) {
        scene.sendPointerEvent(PointerEventType.Scroll, position = Offset(660f * scale.toFloat(), 430f * scale.toFloat()), scrollDelta = Offset(0f, 10.0f))
        settle(140)
    }
    shot("1a-home-scrolled-infinite", 4_500)
    repeat(18) {
        scene.sendPointerEvent(PointerEventType.Scroll, position = Offset(660f * scale.toFloat(), 430f * scale.toFloat()), scrollDelta = Offset(0f, -12.0f))
        settle(80)
    }

    // Player bar: hovering the track block resolves the artist into a primary-coloured page link,
    // and a right-click opens the same track menu the rows use.
    scene.sendPointerEvent(PointerEventType.Move, position = Offset(200f * scale.toFloat(), 815f * scale.toFloat()))
    shot("5e-bar-artist-link", 4_000)
    scene.sendPointerEvent(PointerEventType.Press, position = Offset(200f * scale.toFloat(), 815f * scale.toFloat()), buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset(200f * scale.toFloat(), 815f * scale.toFloat()), buttons = PointerButtons(), button = PointerButton.Secondary)
    shot("5f-bar-track-menu", 1_000)
    scene.sendPointerEvent(PointerEventType.Press, position = Offset(700f * scale.toFloat(), 400f * scale.toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset(700f * scale.toFloat(), 400f * scale.toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    settle(300)
    scene.sendPointerEvent(PointerEventType.Move, position = Offset(700f * scale.toFloat(), 30f * scale.toFloat()))

    // Offline home: the Offline Only gate takes the same code path as a lost connection —
    // banner + saved shelf only (history is unplayable and must not be offered).
    (1..4).forEach { app.library.recordPlayed(cord.kasane.music.model.Track("recent$it", "Recent Song $it", "History Artist", album = "Album")) }
    app.settings.update { it.copy(offlineOnly = true) }
    shot("1c-home-offline", 2_500)
    // Offline home presents the collection as an opened playlist (spec §4): the header Play button
    // queues everything in order, a row tap queues the collection from that row.
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((280 * scale).toFloat(), (250 * scale).toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((280 * scale).toFloat(), (250 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    settle(500)
    println("OFFLINE-QUEUE size=${app.player.state.value.queue.size} index=${app.player.state.value.index} current=${app.player.state.value.current?.title}")
    nav.queueOpen = true; shot("1e-offline-queue", 1_200); nav.queueOpen = false
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((400 * scale).toFloat(), (400 * scale).toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((400 * scale).toFloat(), (400 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    settle(500)
    println("OFFLINE-ROW-QUEUE size=${app.player.state.value.queue.size} index=${app.player.state.value.index} current=${app.player.state.value.current?.title}")
    // Context menu on a saved row: "Start radio" must not be offered under Offline Only.
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((400 * scale).toFloat(), (400 * scale).toFloat()), buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((400 * scale).toFloat(), (400 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Secondary)
    shot("1f-offline-menu", 800)
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((700 * scale).toFloat(), (500 * scale).toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((700 * scale).toFloat(), (500 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    settle(300)
    // The card shelf no longer exists on offline home (the playlist-view superseded it); the shelf
    // wheel-scroll and Show all behaviours on online home are covered by MANUAL_ACCEPTANCE.

    // Offline library browser: the Saved tab stays fully navigable with no network —
    // chip views Songs/Artists/Albums/Genres plus artist → album drill-down.
    fun click(x: Float, y: Float) {
        scene.sendPointerEvent(PointerEventType.Press, position = Offset(x * scale.toFloat(), y * scale.toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, position = Offset(x * scale.toFloat(), y * scale.toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    }
    nav.tab = Tab.LIBRARY; nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Saved; settle(800)
    click(215f, 200f); shot("3e-saved-artists", 800)          // Artists chip
    click(250f, 405f); shot("3f-saved-artist", 800)           // first artist → albums + songs
    click(250f, 250f); shot("3g-saved-album", 800)            // first album → album tracks
    click(112f, 200f); settle(300)                            // back → artist
    click(112f, 200f); settle(300)                            // back → artists root
    click(300f, 200f); shot("3h-saved-albums", 800)           // Albums chip
    click(390f, 200f); shot("3i-saved-genres", 800)           // Genres chip (enriched metadata)
    click(250f, 405f); shot("3j-saved-genre", 800)            // first genre → genre tracks
    click(112f, 200f); settle(300)                            // back → genres root
    println("SAVED-BROWSE done")
    nav.tab = Tab.HOME; nav.libraryTab = cord.kasane.music.presentation.LibraryTab.All

    app.offline.records.value.forEach { app.offline.remove(it.videoId) }
    shot("1d-home-offline-empty", 1_500)
    app.settings.update { it.copy(offlineOnly = false) }

    // Profile menu open
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((40 * scale).toFloat(), (30 * scale).toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((40 * scale).toFloat(), (30 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    shot("1b-profile-menu", 800)
    // Dismiss profile menu by clicking outside
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((600 * scale).toFloat(), (30 * scale).toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((600 * scale).toFloat(), (30 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    settle(300)

    nav.queueOpen = true; shot("2-home-queue", 2_000); nav.queueOpen = false
    nav.tab = Tab.LIBRARY; shot("3-library", 2_000)

    // Right-click track context menu in dark theme
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((320 * scale).toFloat(), (220 * scale).toFloat()), buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((320 * scale).toFloat(), (220 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Secondary)
    shot("3a-track-context-menu-dark", 1_000)
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((900 * scale).toFloat(), (40 * scale).toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((900 * scale).toFloat(), (40 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    settle(300)

    nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Saved; shot("3b-library-downloads", 2_000)
    nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Playlists; shot("3d-library-playlists", 2_500); nav.libraryTab = cord.kasane.music.presentation.LibraryTab.All

    val samplePlaylist = runBlocking {
        runCatching { app.catalog.search("Lofi Girl", CatalogKind.PLAYLIST, null).shelves.flatMap { it.items }.firstOrNull { it.kind == CatalogKind.PLAYLIST } }.getOrNull()
    }
    samplePlaylist?.let { nav.stack = listOf(it); shot("3c-playlist", 3_000); nav.stack = emptyList() }

    nav.tab = Tab.SETTINGS; shot("4-settings", 2_000)
    // Grouped settings: a root row opens its sub-screen, the header back arrow returns to the root.
    click(400f, 192f); shot("4b-settings-appearance", 1_200)  // Appearance group
    click(110f, 34f); settle(500)                             // back → root
    click(400f, 264f); shot("4c-settings-storage", 1_200)     // Library & storage group
    click(110f, 34f); shot("4d-settings-root-back", 800)      // back → root again
    nav.openProfile(); shot("8-profile", 2_000); nav.back()
    nav.tab = Tab.SEARCH; nav.searchQuery = ""; shot("9-search", 1_500)
    nav.searchQuery = "Massive Attack"; shot("9b-search-results", 3_000)
    // Hover a track row: the byline's artist/album resolve into page links (primary paint).
    scene.sendPointerEvent(PointerEventType.Move, position = Offset(400f * scale.toFloat(), 250f * scale.toFloat()))
    shot("9c-track-row-links", 4_000)
    val sampleArtist = runBlocking {
        runCatching { app.catalog.search("Massive Attack", CatalogKind.ARTIST, null).shelves.flatMap { it.items }.firstOrNull { it.kind == CatalogKind.ARTIST } }.getOrNull()
    }
    sampleArtist?.let {
        nav.stack = listOf(it)
        shot("9d-artist-bio", 3_000)
        click(140f, 447f); shot("9e-artist-bio-expanded", 1_500)   // "Show more" unfolds the full bio
        nav.stack = emptyList()
    }
    // Card hover: the artwork dims and offers the corner play button plus the overflow menu.
    nav.tab = Tab.HOME
    scene.sendPointerEvent(PointerEventType.Move, position = Offset(160f * scale.toFloat(), 320f * scale.toFloat()))
    shot("1g-card-hover-play", 1_500)
    scene.sendPointerEvent(PointerEventType.Move, position = Offset(700f * scale.toFloat(), 30f * scale.toFloat()))
    nav.tab = Tab.SETTINGS; nav.connectOpen = true; shot("7-connect", 1_500); nav.back()
    nav.tab = Tab.HOME; nav.queueOpen = true; shot("6-queue-panel", 1_500); nav.queueOpen = false
    nav.tab = Tab.HOME; nav.nowPlaying = true; shot("5-now-playing", 3_000); nav.nowPlaying = false
    nav.lyricsOpen = true; shot("5b-lyrics-panel", 20_000)
    // Sources view: search fields plus every candidate the providers can name.
    scene.sendPointerEvent(PointerEventType.Press, position = Offset(1240f * scale.toFloat(), 26f * scale.toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset(1240f * scale.toFloat(), 26f * scale.toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    shot("5c-lyrics-sources", 15_000)
    // Expand the first candidate — text preview plus the "Use this source" action.
    scene.sendPointerEvent(PointerEventType.Press, position = Offset(1100f * scale.toFloat(), 215f * scale.toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset(1100f * scale.toFloat(), 215f * scale.toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    shot("5d-lyrics-source-preview", 1_500)
    nav.lyricsOpen = false

    // Light theme + Coral/Teal accents verification
    mode = ThemeMode.LIGHT
    nav.tab = Tab.HOME; shot("12-light-home", 1_500)
    nav.tab = Tab.SETTINGS; shot("13-light-settings", 1_500)
    nav.tab = Tab.SEARCH; shot("14-light-search-results", 1_500)
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((320 * scale).toFloat(), (220 * scale).toFloat()), buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((320 * scale).toFloat(), (220 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Secondary)
    shot("14b-light-context-menu", 800)
    scene.sendPointerEvent(PointerEventType.Press, position = Offset((900 * scale).toFloat(), (40 * scale).toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, position = Offset((900 * scale).toFloat(), (40 * scale).toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
    settle(200)
    mode = ThemeMode.DARK
    seed = AccentPresets.first { it.first == "Coral" }.second
    nav.nowPlaying = true; shot("15-coral-now-playing", 1_500); nav.nowPlaying = false
    seed = AccentPresets.first { it.first == "Teal" }.second
    nav.tab = Tab.SETTINGS; shot("16-teal-settings", 1_500)
    seed = Color(0xFF4F8BE8)

    // Narrow window (760x600)
    nav.nowPlaying = false
    nav.tab = Tab.SETTINGS
    val narrow = ImageComposeScene(760, 600, Density(1f)) {
        KasaneTheme(ThemeMode.DARK, Color(0xFF4F8BE8), loader) { KasaneWindow(app, nav) }
    }
    fun settleScene(s: ImageComposeScene, ms: Long) {
        var nt = 0L
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { s.render(nt); nt += 16_000_000; Thread.sleep(16) }
        s.render(nt)
    }
    settleScene(narrow, 1_200)
    narrow.render(2_000_000_000L).encodeToData(EncodedImageFormat.PNG)?.let { File(out, "10-settings-narrow.png").writeBytes(it.bytes) }
    samplePlaylist?.let {
        nav.tab = Tab.LIBRARY; nav.stack = listOf(it)
        settleScene(narrow, 2_000)
        narrow.render(4_000_000_000L).encodeToData(EncodedImageFormat.PNG)?.let { png -> File(out, "10b-playlist-narrow.png").writeBytes(png.bytes) }
        nav.stack = emptyList()
    }
    nav.tab = Tab.HOME
    settleScene(narrow, 3_000)
    narrow.render(8_000_000_000L).encodeToData(EncodedImageFormat.PNG)?.let { File(out, "11-home-narrow.png").writeBytes(it.bytes) }
    narrow.close()

    // Wide desktop window (1680x960)
    nav.tab = Tab.SEARCH
    nav.searchQuery = "Massive Attack"
    val ultrawide = ImageComposeScene(1680, 960, Density(1f)) {
        KasaneTheme(ThemeMode.DARK, Color(0xFF4F8BE8), loader) { KasaneWindow(app, nav) }
    }
    settleScene(ultrawide, 2_000)
    ultrawide.render(3_000_000_000L).encodeToData(EncodedImageFormat.PNG)?.let { File(out, "17-ultrawide-search.png").writeBytes(it.bytes) }
    ultrawide.close()

    // Diagnostics section in the real window: seed a pending crash + a log on the render
    // root so the "previous run crashed" row and the bundle preview have real content.
    // (Standalone second ImageComposeScenes encode unreliably headless — these shots stay
    // in the main scene.)
    app.diagnostics.logsDir.mkdirs()
    File(app.diagnostics.logsDir, "kasane.log").writeText(
        "INFO  playback  queue started (12 tracks)\nWARN  catalog  slow response 850ms\n")
    app.diagnostics.crashesDir.mkdirs()
    File(app.diagnostics.crashesDir, "crash-1700000000000-abcd1234.json").writeText(
        """{"id":"abcd1234","timestampMs":1700000000000,"threadName":"render-demo","exceptionClass":"java.lang.IllegalStateException","message":"demo crash for render","stacktrace":"\tat cord.kasane.demo.Crasher.boom(Crasher.kt:1)"}""")
    app.settings.update { it.copy(diagnosticsEnabled = true) }
    nav.tab = Tab.SETTINGS
    settle(600)
    // Diagnostics live in the "Privacy & diagnostics" group — open it from the root list.
    click(400f, 408f)
    shot("18-diagnostics", 1_000)
    // Nightly only: open the bundle preview list, then the first entry's redacted content.
    if (cord.kasane.desktop.BuildInfo.isNightly) {
        click(400f, 590f)
        shot("18b-diagnostics-preview", 800)
        scene.sendPointerEvent(PointerEventType.Press, position = Offset(660f * scale.toFloat(), 400f * scale.toFloat()), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, position = Offset(660f * scale.toFloat(), 400f * scale.toFloat()), buttons = PointerButtons(), button = PointerButton.Primary)
        shot("18c-diagnostics-preview-entry", 800)
    }
    scene.close()
    0
}
}
