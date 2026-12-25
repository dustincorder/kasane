package cord.kasane.desktop.ui

import cord.kasane.studio.components.StudioText

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import cord.kasane.desktop.playback.PlayerState
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.Track
import cord.kasane.ui.settings.ThemeMode
import cord.kasane.ui.theme.NightlyBlueSeed
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NowPlayingStateTest {

    private val track = Track("vid00000001", "Pain", "PinkPantheress", album = "To hell with it", durationSeconds = 98.0)
    private val playerState = PlayerState(
        queue = listOf(track, Track("vid00000002", "Next Song", "Artist", durationSeconds = 180.0)),
        index = 0,
        isPlaying = true,
        positionSec = 25.0,
        durationSec = 98.0,
        volume = 0.0f,
    )
    private val noopControls = object : PlayerControls {
        override fun toggle() {}
        override fun next() {}
        override fun previous() {}
        override fun seek(sec: Double) {}
        override fun setVolume(v: Float) {}
        override fun toggleShuffle() {}
        override fun cycleRepeat() {}
        override fun playIndex(i: Int) {}
        override fun remove(i: Int) {}
        override fun move(from: Int, to: Int) {}
    }
    private val noopActions = object : Actions {
        override val offlineOnly = false
        override val likesEnabled = false
        override fun play(track: Track) {}
        override fun playNext(track: Track) {}
        override fun addToQueue(track: Track) {}
        override fun startRadio(track: Track) {}
        override fun open(item: CatalogItem) {}
        override fun playList(tracks: List<Track>, index: Int, shuffle: Boolean) {}
        override fun likeState(id: String) = null
        override fun isLikePending(id: String) = false
        override fun toggleLike(track: Track) {}
        override fun toggleDislike(track: Track) {}
        override fun addToPlaylist(track: Track) {}
        override fun lyrics(track: Track) {}
        override fun share(track: Track) {}
        override fun linksFor(id: String) = null
        override fun loadLinks(track: Track) {}
        override fun offlineBadge(track: Track) = null
        override fun saveOffline(track: Track) {}
        override fun removeOffline(track: Track) {}
        override fun retryOffline(track: Track) {}
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun hidingQueueNeverCollapsesNowPlayingWhileDownwardDragAndChevronDismissIt() {
        val loader = DesktopArtworkLoader(OkHttpClient())
        var queueOpen by mutableStateOf(true)
        var lyricsOpen by mutableStateOf(false)
        var nowPlayingOpen by mutableStateOf(true)

        val scene = ImageComposeScene(1362, 767, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, NightlyBlueSeed, loader, dynamicAccents = false, pureBlack = true) {
                if (nowPlayingOpen) {
                    NowPlaying(
                        state = playerState,
                        controls = noopControls,
                        actions = noopActions,
                        onClose = { nowPlayingOpen = false },
                        deviceButton = {},
                        queueOpen = queueOpen,
                        onToggleQueue = { queueOpen = !queueOpen; if (queueOpen) lyricsOpen = false },
                        lyricsOpen = lyricsOpen,
                        onToggleLyrics = { lyricsOpen = !lyricsOpen; if (lyricsOpen) queueOpen = false },
                        lyricsContent = { StudioText("Lyrics pane") },
                    )
                }
            }
        }

        var t = 0L
        fun step(frames: Int = 8) { repeat(frames) { scene.render(t); t += 32_000_000L } }
        fun click(x: Float, y: Float) {
            scene.sendPointerEvent(PointerEventType.Press, position = Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, position = Offset(x, y), buttons = PointerButtons(), button = PointerButton.Primary)
            step()
        }
        fun dragVertical(x: Float, yStart: Float, yEnd: Float) {
            scene.sendPointerEvent(PointerEventType.Press, position = Offset(x, yStart), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
            step(2)
            val steps = 8
            for (i in 1..steps) {
                val y = yStart + (yEnd - yStart) * (i.toFloat() / steps)
                scene.sendPointerEvent(PointerEventType.Move, position = Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true))
                step(2)
            }
            scene.sendPointerEvent(PointerEventType.Release, position = Offset(x, yEnd), buttons = PointerButtons(), button = PointerButton.Primary)
            step(6)
        }

        step()
        // 1) Dragging inside the right-side Queue panel must NOT dismiss NowPlaying
        dragVertical(x = 1150f, yStart = 220f, yEnd = 460f)
        assertTrue(nowPlayingOpen, "Dragging inside Queue panel must not dismiss NowPlaying")
        assertTrue(queueOpen)

        // 2) Clicking QueuePanel's `×` close button (~ x=1312, y=110) closes Queue ONLY
        click(1312f, 110f)
        assertFalse(queueOpen, "Clicking Queue close button must hide Queue")
        assertTrue(nowPlayingOpen, "Hiding Queue must never collapse NowPlaying")

        // 3) Dragging downward on the NowPlaying stage/artwork (>110dp) dismisses NowPlaying!
        dragVertical(x = 400f, yStart = 200f, yEnd = 380f)
        assertFalse(nowPlayingOpen, "Dragging downward on the stage/header must dismiss NowPlaying")

        // 4) Re-open and verify top-left chevron click also dismisses NowPlaying
        nowPlayingOpen = true; step()
        assertTrue(nowPlayingOpen)
        click(44f, 42f)
        assertFalse(nowPlayingOpen, "Clicking top-left minimize chevron must dismiss NowPlaying")

        scene.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun wideNowPlayingRespectsClosedDefaultsAndUserToggles() {
        val loader = DesktopArtworkLoader(OkHttpClient())
        var queueOpen by mutableStateOf(false)
        var lyricsOpen by mutableStateOf(false)
        var stageLyricsRenders = 0
        var closeStageLyrics: (() -> Unit)? = null

        val scene = ImageComposeScene(1362, 767, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, NightlyBlueSeed, loader, dynamicAccents = false, pureBlack = true) {
                NowPlaying(
                    state = playerState,
                    controls = noopControls,
                    actions = noopActions,
                    onClose = {},
                    deviceButton = {},
                    queueOpen = queueOpen,
                    onToggleQueue = { queueOpen = !queueOpen },
                    lyricsOpen = lyricsOpen,
                    onToggleLyrics = { lyricsOpen = !lyricsOpen },
                    lyricsContent = { StudioText("Lyrics pane") },
                    stageLyrics = { onClose ->
                        stageLyricsRenders++
                        closeStageLyrics = onClose
                        StudioText("Stage lyrics")
                    },
                )
            }
        }

        var t = 0L
        fun step(frames: Int = 8) { repeat(frames) { scene.render(t); t += 32_000_000L } }

        step()
        assertTrue(stageLyricsRenders == 0, "Wide NowPlaying must NOT force stage lyrics open by default")
        assertFalse(queueOpen, "Wide NowPlaying must NOT force queue open by default")

        lyricsOpen = true
        step()
        assertTrue(stageLyricsRenders > 0, "Turning lyrics on must render stageLyrics")
        closeStageLyrics?.invoke()
        step()
        assertFalse(lyricsOpen, "Closing stage lyrics must toggle lyricsOpen off")
        assertFalse(queueOpen, "Closing stage lyrics must not open queue")

        scene.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun queueListSupportsClickToPlayAndImmediateClickAndDragReorder() {
        val loader = DesktopArtworkLoader(OkHttpClient())
        val queueTracks = listOf(
            Track("q1", "Now", "Artist", durationSeconds = 120.0),
            Track("q2", "Second", "Artist", durationSeconds = 120.0),
            Track("q3", "Third", "Artist", durationSeconds = 120.0),
            Track("q4", "Fourth", "Artist", durationSeconds = 120.0),
        )
        val played = mutableListOf<Int>()
        val moved = mutableListOf<Pair<Int, Int>>()
        val controls = object : PlayerControls {
            override fun toggle() {}
            override fun next() {}
            override fun previous() {}
            override fun seek(sec: Double) {}
            override fun setVolume(v: Float) {}
            override fun toggleShuffle() {}
            override fun cycleRepeat() {}
            override fun playIndex(i: Int) { played += i }
            override fun remove(i: Int) {}
            override fun move(from: Int, to: Int) { moved += from to to }
        }
        val state = PlayerState(queue = queueTracks, index = 0, isPlaying = true, durationSec = 120.0)
        val scene = ImageComposeScene(380, 600, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, NightlyBlueSeed, loader, dynamicAccents = false, pureBlack = true) {
                QueueList(state = state, controls = controls, actions = noopActions)
            }
        }
        var t = 0L
        fun step(frames: Int = 6, dt: Long = 16_000_000L) {
            repeat(frames) { scene.render(t); t += dt }
        }
        step()
        // Quick click on the first "Up next" row ("Second", index 1) should play without dragging.
        val row1Y = 200f
        val row2Y = 264f
        scene.sendPointerEvent(PointerEventType.Press, position = Offset(120f, row1Y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        step(1)
        scene.sendPointerEvent(PointerEventType.Release, position = Offset(120f, row1Y), buttons = PointerButtons(), button = PointerButton.Primary)
        step()
        assertTrue(played.contains(1), "Quick click on Up next row must play index 1, played=$played")
        assertTrue(moved.isEmpty(), "Quick click must not trigger reorder, moved=$moved")

        // Immediate press + drag (no 500ms long-press wait!) from row 2 ("Third", index 2) up onto row 1 ("Second", index 1).
        scene.sendPointerEvent(PointerEventType.Press, position = Offset(120f, row2Y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        step(1)
        val steps = 8
        for (i in 1..steps) {
            val y = row2Y + (row1Y - row2Y) * (i.toFloat() / steps)
            scene.sendPointerEvent(PointerEventType.Move, position = Offset(120f, y), buttons = PointerButtons(isPrimaryPressed = true))
            step(1)
        }
        scene.sendPointerEvent(PointerEventType.Release, position = Offset(120f, row1Y), buttons = PointerButtons(), button = PointerButton.Primary)
        step(6)
        assertTrue(moved.isNotEmpty(), "Immediate click-and-drag must reorder the queue without holding for long-press")
        scene.close()
    }
}
