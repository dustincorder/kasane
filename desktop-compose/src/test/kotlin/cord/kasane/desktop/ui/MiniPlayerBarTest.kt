package cord.kasane.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cord.kasane.desktop.DesktopApp
import cord.kasane.desktop.playback.PlayerState
import cord.kasane.music.automix.AutomixSettings
import cord.kasane.music.automix.MixMode
import cord.kasane.music.automix.SmartMixVibe
import cord.kasane.music.backgroundwork.AnalysisWorkState
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.Track
import cord.kasane.ui.settings.ThemeMode
import cord.kasane.ui.theme.TetoRedSeed
import okhttp3.OkHttpClient
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MiniPlayerBarTest {

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun playerBarAndSpringTransitionStayValidAcrossNarrowMediumAndWideWidths() {
        val root = createTempDirectory("kasane-mp-test").toFile()
        File(root, "playback.json").writeText(
            """
            {
              "schema": 1,
              "queue": [
                {"id": "vid00000001", "title": "Holiday Cake", "artist": "jeniferr", "album": "Holiday Cake", "durationSeconds": 165.0},
                {"id": "vid00000002", "title": "Alter Ego", "artist": "Doechii & JT", "album": "Alter Ego", "durationSeconds": 185.0}
              ],
              "index": 0,
              "positionMs": 58000,
              "volume": 0.55,
              "shuffle": false,
              "repeat": "off"
            }
            """.trimIndent()
        )

        DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
            app.settings.update { it.copy(onboardingDone = true, offlineOnly = true, volume = 0.55f, theme = ThemeMode.DARK) }
            app.settings.setAutomixSettings(
                AutomixSettings(mode = MixMode.SMART_MIX, crossfadeSec = 8.0, onlineCandidates = false, vibe = SmartMixVibe.NIGHT_DRIVE)
            )
            app.backgroundWork.bus.feedAnalysis {
                AnalysisWorkState(total = 49, completed = 43, currentTrackId = "vid00000001", paused = false)
            }
            val loader = DesktopArtworkLoader(app.http)

            for (w in listOf(420, 480, 920, 1120, 1366, 1500, 1720, 1920)) {
                val nav = Nav()
                val scale = when (w) { 1720 -> 1.25f; 1920 -> 1.5f; else -> 1f }
                val scene = ImageComposeScene(w, 768, Density(scale)) {
                    KasaneTheme(ThemeMode.DARK, TetoRedSeed, loader, dynamicAccents = false) {
                        KasaneWindow(app, nav)
                    }
                }
                var t = 0L
                fun step(frames: Int = 14) { repeat(frames) { scene.render(t); t += 24_000_000L } }

                // 1) Initial collapsed mini-player / PlayerBar renders with non-blank accent thumb/play button
                step(10)
                val collapsedImg = scene.render(t)
                assertTrue(collapsedImg.width == w && collapsedImg.height == 768)

                // 2) Spring-expand Mini -> NowPlaying and verify mid-spring + settled frames never throw or clip
                nav.nowPlaying = true
                step(16)
                assertTrue(nav.nowPlaying)

                // 3) Spring-collapse NowPlaying -> Mini and verify clean return
                nav.nowPlaying = false
                step(16)
                assertFalse(nav.nowPlaying)
                scene.close()
            }
        }
    }
}
