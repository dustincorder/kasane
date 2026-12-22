package cord.kasane.desktop.ui

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.theme.Studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.automix.AutomixTools
import cord.kasane.music.automix.MixMode
import cord.kasane.music.automix.SmartMixVibe
import cord.kasane.music.backgroundwork.AnalysisWorkState
import cord.kasane.music.backgroundwork.BackgroundWorkState
import cord.kasane.music.backgroundwork.DownloadWorkItem
import cord.kasane.ui.screens.QueueTransitionExplainDialog
import cord.kasane.ui.screens.buildTransitionExplanation
import cord.kasane.ui.screens.formatTransitionPillText
import cord.kasane.ui.settings.ThemeMode
import cord.kasane.ui.theme.TetoRedSeed
import okhttp3.OkHttpClient
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExplainabilityUiTest {

    @Test
    fun analysisWorkStateFormatsCurrentTrackCleanlyAcrossActiveBetweenPausedAndIdle() {
        val active = AnalysisWorkState(
            total = 462,
            completed = 301,
            currentTrackId = "vid0001",
            currentTitle = "Midnight City",
            currentArtist = "M83",
            paused = false,
        )
        assertEquals("Midnight City — M83", active.currentTrackLabel())

        // Between tracks (currentTrackId == null while pending > 0): no stale title
        val between = active.copy(currentTrackId = null)
        assertNull(between.currentTrackLabel())
        assertTrue(between.active)

        // Paused: never claims active track decoding
        val paused = active.copy(paused = true)
        assertNull(paused.currentTrackLabel())

        // Missing metadata: never leaks raw currentTrackId
        val unknownMeta = active.copy(currentTitle = null, currentArtist = null)
        assertNull(unknownMeta.currentTrackLabel())
    }

    @Test
    fun transitionExplanationCoversAnalyzedPairAndHonestUnanalyzedFallback() {
        val outA = TrackAnalysis(
            version = 4, durationSec = 210f, bpm = 124f, energyDb = -11f,
            keyTonic = 0, keyMinor = false, keyConfidence = 0.78f, // C major
        )
        val inA = TrackAnalysis(
            version = 4, durationSec = 220f, bpm = 126f, energyDb = -10.5f,
            keyTonic = 9, keyMinor = true, keyConfidence = 0.82f, // A minor (relative minor!)
        )
        val plan = AutomixTools.ExecutionPlan(
            tool = AutomixTools.TransitionTool.CROSSFADE,
            reason = "smooth",
            incomingSpeed = 0.984f,
            tempoSynced = true,
            incomingGain = 1.0f,
            tempoGapRel = 0.016,
            vocalConflict = 0.1f,
            echo = null,
        )
        val analyzedInfo = AutomixTools.buildQueueTransitionInfo(
            outA = outA,
            inA = inA,
            plan = plan,
            matchPercent = 88,
            autoAdded = true,
            mode = MixMode.SMART_MIX,
            vibe = SmartMixVibe.NIGHT_DRIVE,
            fadeSec = 6.0,
        )
        assertEquals("Auto · 88% match · Smooth blend", formatTransitionPillText(analyzedInfo, compact = false))
        val exp = buildTransitionExplanation(analyzedInfo)
        assertEquals("Picked for Night drive · 88% compatibility", exp.headline)
        assertTrue(exp.whyLines.any { it.contains("124 → 126 BPM") })
        assertTrue(exp.whyLines.any { it.contains("C major → A minor") })
        assertTrue(exp.whyLines.any { it.contains("Night drive") })
        assertTrue(exp.howLine.contains("Smooth 6 s blend"))

        // Honest unanalyzed fallback (#336 item 3): no analysis yet -> honest simple blend copy, never silence!
        val unanalyzedInfo = AutomixTools.buildQueueTransitionInfo(
            outA = outA,
            inA = null,
            plan = AutomixTools.ExecutionPlan(
                tool = AutomixTools.TransitionTool.CROSSFADE,
                reason = "unanalyzed",
                incomingSpeed = 1f,
                tempoSynced = false,
                incomingGain = 1f,
                tempoGapRel = 1.0,
                vocalConflict = 0f,
                echo = null,
            ),
            matchPercent = null,
            autoAdded = false,
            mode = MixMode.AUTOMIX,
            fadeSec = 6.0,
        )
        assertTrue(unanalyzedInfo.analysisPending)
        assertEquals("Simple blend · analyzing", formatTransitionPillText(unanalyzedInfo, compact = false))
        assertEquals("Simple blend", formatTransitionPillText(unanalyzedInfo, compact = true))
        val pendingExp = buildTransitionExplanation(unanalyzedInfo)
        assertTrue(pendingExp.headline.contains("Analysis still in progress"))
        assertTrue(pendingExp.howLine.contains("clean 6 s volume blend"))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun rendersBackgroundActivityAndTransitionExplainDialogsCleanly() {
        val outDir = File("/tmp/kasane-explainability-verify").apply { mkdirs() }
        val loader = DesktopArtworkLoader(OkHttpClient())

        // 1) Background activity dialog showing current analyzed track (301 of 462: Midnight City — M83)
        val bgState = BackgroundWorkState(
            analysis = AnalysisWorkState(
                total = 462,
                completed = 301,
                currentTrackId = "vid_m83",
                currentTitle = "Midnight City",
                currentArtist = "M83",
                paused = false,
            ),
            downloads = listOf(
                DownloadWorkItem("dl1", "Nightcall", "Kavinsky", 0.64f),
            ),
        )
        val bgScene = ImageComposeScene(680, 480, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, TetoRedSeed, loader, dynamicAccents = false) {
                Box(Modifier.fillMaxSize().studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
                    BackgroundWorkDialog(bgState, onDismiss = {})
                }
            }
        }
        repeat(8) { bgScene.render(it * 16_000_000L) }
        bgScene.render(140_000_000L).encodeToData(EncodedImageFormat.PNG)?.bytes?.let {
            File(outDir, "01-desktop-background-activity-dialog.png").writeBytes(it)
        }
        bgScene.close()

        // 2) Transition explainability dialog — analyzed Smart Mix pick
        val analyzed = AutomixTools.QueueTransitionInfo(
            tool = AutomixTools.TransitionTool.ECHO_OUT,
            matchPercent = 91,
            bpm = 126,
            outgoingBpm = 124,
            autoAdded = true,
            keyRelation = AutomixTools.KeyRelation.COMPATIBLE_KEY,
            outgoingKey = "C major",
            incomingKey = "A minor",
            energyRelation = AutomixTools.EnergyRelation.STEADY,
            vibeTitle = "Night drive",
            fadeSeconds = 6,
            tempoSynced = true,
            analysisPending = false,
        )
        val expScene = ImageComposeScene(680, 500, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, TetoRedSeed, loader, dynamicAccents = false) {
                Box(Modifier.fillMaxSize().studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        QueueTransitionExplainDialog(
                            info = analyzed,
                            trackTitle = "Nightcall",
                            trackArtist = "Kavinsky",
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        repeat(8) { expScene.render(it * 16_000_000L) }
        expScene.render(140_000_000L).encodeToData(EncodedImageFormat.PNG)?.bytes?.let {
            File(outDir, "02-desktop-transition-explained-analyzed.png").writeBytes(it)
        }
        expScene.close()

        // 3) Transition explainability dialog — honest unanalyzed fallback ("Почему automix")
        val pending = AutomixTools.QueueTransitionInfo(
            tool = AutomixTools.TransitionTool.CROSSFADE,
            matchPercent = null,
            bpm = null,
            autoAdded = false,
            fadeSeconds = 6,
            analysisPending = true,
        )
        val pendingScene = ImageComposeScene(680, 440, Density(1f)) {
            KasaneTheme(ThemeMode.DARK, TetoRedSeed, loader, dynamicAccents = false) {
                Box(Modifier.fillMaxSize().studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        QueueTransitionExplainDialog(
                            info = pending,
                            trackTitle = "Resonance",
                            trackArtist = "HOME",
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        repeat(8) { pendingScene.render(it * 16_000_000L) }
        pendingScene.render(140_000_000L).encodeToData(EncodedImageFormat.PNG)?.bytes?.let {
            File(outDir, "03-desktop-transition-explained-unanalyzed.png").writeBytes(it)
        }
        pendingScene.close()
    }

    @Test
    fun noMixBoundaryRendersHonestPillAndExplanation() {
        val info = AutomixTools.QueueTransitionInfo(noMixReason = "fade window passed")
        // The degradation is visible: hasAnySignal so the badge row appears at all.
        assertTrue(info.hasAnySignal)
        assertEquals("No transition", formatTransitionPillText(info, compact = true))
        assertEquals("No transition · plain end", formatTransitionPillText(info, compact = false))
        val explanation = buildTransitionExplanation(info)
        assertEquals("No transition at this boundary", explanation.headline)
        assertTrue(explanation.whyLines.single().contains("blend could still start"))
    }

    @Test
    fun noMixGeometryAndRegionReasonsStayHonest() {
        val geometry = buildTransitionExplanation(AutomixTools.QueueTransitionInfo(noMixReason = "transition geometry impossible"))
        assertTrue(geometry.whyLines.single().contains("too short"))
        val region = buildTransitionExplanation(AutomixTools.QueueTransitionInfo(noMixReason = "no musical overlap region"))
        assertTrue(region.whyLines.single().contains("no musical overlap region"))
        // A no-mix badge never pretends a mix is planned.
        assertNull(formatTransitionPillText(AutomixTools.QueueTransitionInfo(), compact = true))
    }

}
