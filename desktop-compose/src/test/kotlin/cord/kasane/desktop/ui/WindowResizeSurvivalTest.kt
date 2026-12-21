package cord.kasane.desktop.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import cord.kasane.desktop.DesktopApp
import cord.kasane.music.automix.AutomixSettings
import cord.kasane.music.automix.MixMode
import cord.kasane.music.automix.SmartMixVibe
import cord.kasane.music.backgroundwork.AnalysisWorkState
import cord.kasane.ui.settings.ThemeMode
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test

/**
 * Regression suite for tiling compositors (niri / Sway / Hyprland) that force arbitrary
 * window dimensions: exercises Home (Offline Saved), Library Downloads, Playlist detail,
 * Settings, and Now Playing + Queue across narrow-tall, wide-short, tiny, medium-queue,
 * and 2K-huge viewports without throwing negative-constraint or layout exceptions.
 */
class WindowResizeSurvivalTest {

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun allScreensSurviveExtremeTilingGeometriesWithoutCrashing() {
        val dumpDir = System.getenv("KASANE_RESIZE_DUMP_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
        val root = createTempDirectory("kasane-resize-survival").toFile()

        File(root, "playback.json").writeText(
            """
            {
              "version": 1,
              "queue": [
                {"id": "vid00000001", "title": "Holiday Cake", "artist": "jeniferr", "album": "Holiday Cake", "durationSeconds": 100.0},
                {"id": "vid00000002", "title": "Alter Ego", "artist": "Doechii & JT", "album": "Alter Ego", "durationSeconds": 185.0},
                {"id": "vid00000003", "title": "Look at Me", "artist": "DivusX", "album": "Y2K", "durationSeconds": 203.0}
              ],
              "index": 0,
              "positionSec": 30.0,
              "volume": 0.0,
              "shuffle": false,
              "repeat": "OFF"
            }
            """.trimIndent()
        )

        DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
            app.settings.update { it.copy(onboardingDone = true, volume = 0f, theme = ThemeMode.DARK) }
            app.settings.setAutomixSettings(
                AutomixSettings(mode = MixMode.SMART_MIX, crossfadeSec = 8.0, onlineCandidates = false, vibe = SmartMixVibe.NIGHT_DRIVE)
            )
            app.backgroundWork.bus.feedAnalysis {
                AnalysisWorkState(total = 49, completed = 43, currentTrackId = "vid00000001", paused = false)
            }

            val loader = DesktopArtworkLoader(app.http)
            val sizes = listOf(
                "narrow-tall-420x860" to (420 to 860),
                "wide-short-1280x340" to (1280 to 340),
                "tiny-380x340" to (380 to 340),
                "niri-tile-queue-680x700" to (680 to 700),
                "huge-2560x1440" to (2560 to 1440),
            )

            for ((sizeLabel, wh) in sizes) {
                val (w, h) = wh
                val nav = Nav()
                val scene = ImageComposeScene(w, h, Density(1f)) {
                    val p by app.settings.prefs.collectAsState()
                    KasaneTheme(ThemeMode.DARK, cord.kasane.ui.theme.TetoRedSeed, loader, dynamicAccents = false) {
                        KasaneWindow(app, nav)
                    }
                }
                var t = 0L
                fun verifyAndMaybeDump(scenario: String) {
                    repeat(24) { scene.render(t); t += 20_000_000L }
                    val img = scene.render(t)
                    if (dumpDir != null) {
                        img.encodeToData(EncodedImageFormat.PNG)?.bytes?.let {
                            File(dumpDir, "${scenario}__${sizeLabel}.png").writeBytes(it)
                        }
                    }
                }

                app.settings.update { it.copy(offlineOnly = true) }
                nav.tab = Tab.HOME; nav.stack = emptyList(); nav.nowPlaying = false
                nav.queueOpen = sizeLabel == "niri-tile-queue-680x700"
                verifyAndMaybeDump("1-saved-offline-home")

                nav.tab = Tab.LIBRARY; nav.libraryTab = cord.kasane.music.presentation.LibraryTab.Saved; nav.nowPlaying = false
                verifyAndMaybeDump("2-library-saved-downloads")

                app.settings.update { it.copy(offlineOnly = false) }
                nav.tab = Tab.LIBRARY; nav.stack = listOf(YtmLikedSongs); nav.nowPlaying = false
                verifyAndMaybeDump("3-playlist-detail")

                nav.stack = emptyList(); nav.tab = Tab.SETTINGS; nav.nowPlaying = false
                verifyAndMaybeDump("4-settings")

                nav.nowPlaying = true; nav.queueOpen = true
                verifyAndMaybeDump("5-nowplaying-with-queue")

                scene.close()
            }
        }
    }
}
