package cord.kasane.desktop.ui

import androidx.compose.material3.Text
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
import cord.kasane.ui.theme.KasaneMaterialTheme
import cord.kasane.ui.theme.NightlyBlueSeed
import cord.kasane.ui.theme.seedColorScheme
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NowPlayingStateTest {

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun hidingAndOpeningQueueOrLyricsNeverCollapsesNowPlaying() {
        val nav = Nav().apply {
            nowPlaying = true
            queueOpen = true
            lyricsOpen = false
        }
        val track = Track("vid00000001", "Pain", "PinkPantheress", album = "To hell with it", durationSeconds = 98.0)
        val playerState = PlayerState(
            queue = listOf(track, Track("vid00000002", "Next Song", "Artist", durationSeconds = 180.0)),
            index = 0,
            isPlaying = true,
            positionSec = 25.0,
            durationSec = 98.0,
            volume = 0.0f,
        )
        val noopControls = object : PlayerControls {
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
        val noopActions = object : Actions {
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

        val loader = DesktopArtworkLoader(OkHttpClient())
        var queueOpen by mutableStateOf(nav.queueOpen)
        var lyricsOpen by mutableStateOf(nav.lyricsOpen)
        var nowPlayingOpen by mutableStateOf(nav.nowPlaying)

        val scene = ImageComposeScene(1362, 767, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, NightlyBlueSeed, loader, dynamicAccents = false) {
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
                        lyricsContent = { Text("Lyrics pane") },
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

        step()
        assertTrue(nowPlayingOpen)
        assertTrue(queueOpen)

        // Click the Close `×` button in QueuePanel's top-right header (~ x=1312, y=104 in 1362x767)
        click(1312f, 104f)
        assertFalse(queueOpen, "Clicking QueuePanel close button must close Queue")
        assertTrue(nowPlayingOpen, "Hiding Queue must NEVER collapse NowPlaying")

        // Re-open Queue via top-bar toggle, then switch to Lyrics via top-bar toggle — NowPlaying stays open throughout!
        queueOpen = true; step()
        assertTrue(nowPlayingOpen)
        lyricsOpen = true; queueOpen = false; step()
        assertTrue(nowPlayingOpen)
        lyricsOpen = false; step()
        assertTrue(nowPlayingOpen)

        scene.close()
    }
}
