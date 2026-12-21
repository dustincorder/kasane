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
}
