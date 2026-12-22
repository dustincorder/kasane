package cord.kasane.desktop.ui

import cord.kasane.studio.components.studioSurface

import androidx.compose.ui.Modifier

import androidx.compose.foundation.layout.Box

import cord.kasane.studio.theme.Studio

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
import cord.kasane.desktop.DesktopSettings
import cord.kasane.music.automix.AutomixSettings
import cord.kasane.music.automix.AutomixTools
import cord.kasane.music.automix.MixAggression
import cord.kasane.music.automix.MixMode
import cord.kasane.music.automix.MoodStrictness
import cord.kasane.music.automix.SmartMixVibe
import cord.kasane.ui.screens.AutomixSection
import cord.kasane.ui.screens.automixSummary
import cord.kasane.ui.screens.displayLabel
import cord.kasane.ui.screens.formatTransitionPillText
import cord.kasane.ui.settings.ThemeMode
import cord.kasane.ui.theme.NightlyBlueSeed
import okhttp3.OkHttpClient
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class AutomixUiTest {

    @Test
    fun summariesAndDesktopSettingsPersistAcrossReload() {
        assertEquals("Off", automixSummary(AutomixSettings(mode = MixMode.OFF)))
        assertEquals("Gapless", automixSummary(AutomixSettings(mode = MixMode.GAPLESS)))
        assertEquals("Crossfade · 6s", automixSummary(AutomixSettings(mode = MixMode.CROSSFADE, crossfadeSec = 6.0)))
        assertEquals("Automix · 8s", automixSummary(AutomixSettings(mode = MixMode.AUTOMIX, crossfadeSec = 8.0)))
        assertEquals(
            "Smart Mix · 5s · Offline",
            automixSummary(AutomixSettings(mode = MixMode.SMART_MIX, crossfadeSec = 5.0, onlineCandidates = false)),
        )
        assertEquals(
            "Smart Mix · Night drive · 6s",
            automixSummary(AutomixSettings(mode = MixMode.SMART_MIX, crossfadeSec = 6.0, vibe = SmartMixVibe.NIGHT_DRIVE)),
        )

        // Human-language transition tool labels — never raw enum names
        assertEquals("Smooth blend", AutomixTools.TransitionTool.CROSSFADE.displayLabel)
        assertEquals("Beat cut", AutomixTools.TransitionTool.BEAT_CUT.displayLabel)
        assertEquals("Echo fade", AutomixTools.TransitionTool.ECHO_OUT.displayLabel)
        val badge = AutomixTools.QueueTransitionInfo(
            tool = AutomixTools.TransitionTool.ECHO_OUT,
            matchPercent = 88,
            bpm = 126,
            autoAdded = true,
        )
        assertEquals("Auto · 88% match · Echo fade", formatTransitionPillText(badge, compact = false))
        assertEquals("Auto · 88% · Echo fade", formatTransitionPillText(badge, compact = true))

        val file = File(createTempDirectory("automix-prefs").toFile(), "settings.json")
        val first = DesktopSettings(file)
        val expected = AutomixSettings(
            mode = MixMode.SMART_MIX,
            crossfadeSec = 6.0,
            aggression = MixAggression.EXPERIMENTAL,
            onlineCandidates = false,
            moodStrictness = MoodStrictness.STRICT,
            vibe = SmartMixVibe.NIGHT_DRIVE,
        )
        first.setAutomixSettings(expected)

        val reloaded = DesktopSettings(file)
        assertEquals(expected, DesktopSettings.automixSettingsOf(reloaded.prefs.value))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun masterSwitchRemembersSelectedModeAcrossOffAndOnToggle() {
        val loader = DesktopArtworkLoader(OkHttpClient())
        var cfg by mutableStateOf(AutomixSettings(mode = MixMode.SMART_MIX, crossfadeSec = 7.0))
        val scene = ImageComposeScene(720, 760, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, NightlyBlueSeed, loader, dynamicAccents = false) {
                AutomixSection(settings = cfg, onChange = { cfg = it })
            }
        }
        var t = 0L
        fun step() { repeat(6) { scene.render(t); t += 16_000_000L } }
        fun click(x: Float, y: Float) {
            scene.sendPointerEvent(PointerEventType.Press, position = Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, position = Offset(x, y), buttons = PointerButtons(), button = PointerButton.Primary)
            step()
        }

        step()
        // Click top "Seamless transitions" row (~ x=300, y=30) -> turns OFF
        click(300f, 30f)
        assertEquals(MixMode.OFF, cfg.mode)

        // Click top "Seamless transitions" row again -> restores SMART_MIX (not default AUTOMIX)!
        click(300f, 30f)
        assertEquals(MixMode.SMART_MIX, cfg.mode)
        assertEquals(7.0, cfg.crossfadeSec)
        scene.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun nowPlayingRendersActiveAutomixPillAndQueueRendersAutoBadge() {
        val loader = DesktopArtworkLoader(OkHttpClient())
        val t1 = cord.kasane.music.model.Track("id1", "First Track", "Artist A", durationSeconds = 180.0)
        val t2 = cord.kasane.music.model.Track("id2", "Smart Picked Track", "Artist B", durationSeconds = 200.0)
        val state = cord.kasane.desktop.playback.PlayerState(
            queue = listOf(t1, t2),
            index = 0,
            isPlaying = true,
            positionSec = 42.0,
            durationSec = 180.0,
            volume = 0f,
            autoAddedIds = setOf("id2"),
            queueTransitionInfo = mapOf(
                "id2" to AutomixTools.QueueTransitionInfo(
                    tool = AutomixTools.TransitionTool.ECHO_OUT,
                    matchPercent = 89,
                    bpm = 128,
                    autoAdded = true,
                ),
            ),
        )
        val noopControls = object : PlayerControls {
            override fun toggle() {}; override fun next() {}; override fun previous() {}
            override fun seek(sec: Double) {}; override fun setVolume(v: Float) {}
            override fun toggleShuffle() {}; override fun cycleRepeat() {}
            override fun playIndex(i: Int) {}; override fun remove(i: Int) {}; override fun move(from: Int, to: Int) {}
        }
        val noopActions = object : Actions {
            override val offlineOnly = false; override val likesEnabled = false
            override fun play(track: cord.kasane.music.model.Track) {}
            override fun playNext(track: cord.kasane.music.model.Track) {}
            override fun addToQueue(track: cord.kasane.music.model.Track) {}
            override fun startRadio(track: cord.kasane.music.model.Track) {}
            override fun open(item: cord.kasane.music.model.CatalogItem) {}
            override fun playList(tracks: List<cord.kasane.music.model.Track>, index: Int, shuffle: Boolean) {}
            override fun likeState(id: String) = null; override fun isLikePending(id: String) = false
            override fun toggleLike(track: cord.kasane.music.model.Track) {}
            override fun toggleDislike(track: cord.kasane.music.model.Track) {}
            override fun addToPlaylist(track: cord.kasane.music.model.Track) {}
            override fun lyrics(track: cord.kasane.music.model.Track) {}
            override fun share(track: cord.kasane.music.model.Track) {}
            override fun linksFor(id: String) = null; override fun loadLinks(track: cord.kasane.music.model.Track) {}
            override fun offlineBadge(track: cord.kasane.music.model.Track) = null
            override fun saveOffline(track: cord.kasane.music.model.Track) {}
            override fun removeOffline(track: cord.kasane.music.model.Track) {}
            override fun retryOffline(track: cord.kasane.music.model.Track) {}
        }
        var dialogOpened = false
        val cfg = AutomixSettings(
            mode = MixMode.SMART_MIX,
            crossfadeSec = 6.0,
            onlineCandidates = false,
            vibe = SmartMixVibe.NIGHT_DRIVE,
        )
        val scene = ImageComposeScene(1360, 760, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, cord.kasane.ui.theme.TetoRedSeed, loader, dynamicAccents = false) {
                NowPlaying(
                    state = state,
                    controls = noopControls,
                    actions = noopActions,
                    onClose = {},
                    deviceButton = {},
                    queueOpen = true,
                    automixChip = {
                        cord.kasane.ui.screens.AutomixStatusPill(settings = cfg, onClick = { dialogOpened = true }, showWhenOff = true)
                    },
                )
            }
        }
        repeat(6) { scene.render(it * 16_000_000L) }
        val shotDir = File("/tmp/kasane-automix-vibe-verify").apply { mkdirs() }
        val bytes = scene.render(100_000_000L).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes
        if (bytes != null) File(shotDir, "06-desktop-nowplaying-vibe-and-queue-explainability.png").writeBytes(bytes)
        scene.close()

        val settingsScene = ImageComposeScene(720, 860, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, cord.kasane.ui.theme.TetoRedSeed, loader, dynamicAccents = false) {
                Box(Modifier.studioSurface(cord.kasane.studio.theme.Studio.colors.ground), propagateMinConstraints = true) {
                    AutomixSection(settings = cfg, onChange = {})
                }
            }
        }
        repeat(6) { settingsScene.render(it * 16_000_000L) }
        settingsScene.render(100_000_000L).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes?.let {
            File(shotDir, "05-desktop-settings-vibe-nightdrive.png").writeBytes(it)
        }
        settingsScene.close()
    }
}
