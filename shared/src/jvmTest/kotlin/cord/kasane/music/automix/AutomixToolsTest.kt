package cord.kasane.music.automix

import cord.kasane.music.analysis.BeatSection
import cord.kasane.music.analysis.Segment
import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.analysis.VocalSection
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Execution-planning verification: tool selection matrix, tempo-sync ≤1% rule,
 *  loudness clamping, envelope shapes. Pure shared — no players. */
class AutomixToolsTest {
    @Test fun `half time tempo sync and phase survive the EOF safety margin`() {
        val (ratio, synced) = AutomixTools.tempoSyncRatio(120.0, 61.0)
        assertTrue(synced)
        assertEquals(120.0, ratio * 122.0, .001)
        fun track(phase: Float) = TrackAnalysis(5, durationSec = 100f, bpm = 120f,
            beatSections = listOf(BeatSection(0f, 100f, 120f, phase, .9f)))
        val points = AutomixEngine.transitionPoints(track(.4f), track(.2f), 8.0, 100.0)
        assertTrue(points.outroStartSec <= 90.8)
        assertEquals(.4, points.outroStartSec % .5, .001)
        assertEquals(.2, points.introStartSec % .5, .001)
    }

    private fun analysis(bpm: Float = 120f, vocal: List<VocalSection> = emptyList(),
        grid: Boolean = true, lufs: Float = -12f, dur: Float = 200f) = TrackAnalysis(
        version = 3, durationSec = dur, bpm = bpm, keyTonic = 9, keyMinor = true, keyConfidence = 0.6f,
        lufsI = lufs, energyDb = -12f,
        beatSections = if (grid) listOf(BeatSection(0f, dur, bpm, 0f, 0.8f, 0)) else emptyList(),
        vocalSections = vocal)

    private fun points(outro: Double = 180.0, intro: Double = 0.0, fade: Double = 8.0) =
        TransitionPoints(outro, intro, fade, true, "test")

    // ---- tool selection ----
    @Test fun uncertainCuesBlendInsteadOfCuttingOrDucking() {
        val hot = listOf(VocalSection(0f, 200f, .8f))
        for (pair in listOf(analysis() to analysis(145f, grid = false),
            analysis(vocal = hot, grid = false) to analysis(vocal = hot),
            analysis() to analysis(145f).copy(beatSections = listOf(BeatSection(0f, 200f, 145f, 0f, .5f))))) {
            assertEquals(AutomixTools.TransitionTool.CROSSFADE,
                AutomixTools.planExecution(pair.first, pair.second, points()).tool)
        }
    }

    @Test fun echoDoesNotLeaveAPowerHole() {
        val tool = AutomixTools.TransitionTool.ECHO_OUT
        for (i in 0..160) {
            val a = AutomixTools.gainOut(tool, i / 20.0, 8.0)
            val b = AutomixTools.gainIn(tool, i / 20.0, 8.0)
            assertEquals(1.0, a*a + b*b, .001)
        }
    }

    @Test fun `compatible pair picks bass swap and chill pair picks crossfade`() {
        val p = AutomixTools.planExecution(analysis(120f), analysis(121f), points())
        assertEquals(AutomixTools.TransitionTool.BASS_SWAP, p.tool)
        assertNull(p.echo)

        val chill = AutomixTools.planExecution(
            analysis(120f).copy(energyDb = -28f),
            analysis(121f).copy(energyDb = -28f),
            points(),
        )
        assertEquals(AutomixTools.TransitionTool.CROSSFADE, chill.tool)
        assertNull(chill.echo)
    }

    @Test fun `wide tempo gap picks beat cut`() {
        val p = AutomixTools.planExecution(analysis(120f), analysis(140f), points())
        assertEquals(AutomixTools.TransitionTool.BEAT_CUT, p.tool)
        assertTrue(p.reason.contains("tempo gap"))
    }

    @Test fun `ost or moderate tempo instrumental gap uses smooth transition instead of beat cut`() {
        val moderatePts = points().copy(structureBased = false)
        val moderate = AutomixTools.planExecution(analysis(101f), analysis(119f), moderatePts)
        assertEquals(AutomixTools.TransitionTool.ECHO_OUT, moderate.tool)
        assertTrue("fade should stay smooth: ${moderate.effectiveFadeSec}", moderate.effectiveFadeSec >= 2.5)

        val calmOut = analysis(101f).copy(energyDb = -22f)
        val calmIn = analysis(119f).copy(energyDb = -22f)
        val calm = AutomixTools.planExecution(calmOut, calmIn, points().copy(structureBased = true))
        assertEquals(AutomixTools.TransitionTool.CROSSFADE, calm.tool)
        assertTrue("fade should stay smooth: ${calm.effectiveFadeSec}", calm.effectiveFadeSec >= 2.5)
    }

    @Test fun `octave-equivalent tempo gap does NOT trigger beat cut`() {
        // 120 vs 240 — grooves lock 1:2 without stretch; folded gap ≈ 0
        val p = AutomixTools.planExecution(analysis(120f), analysis(240f), points())
        assertEquals(AutomixTools.TransitionTool.BASS_SWAP, p.tool)
    }

    @Test fun `voice-on-voice overlap picks echo out`() {
        val hot = listOf(VocalSection(0f, 200f, 0.8f))
        val p = AutomixTools.planExecution(analysis(120f, vocal = hot), analysis(121f, vocal = hot), points())
        assertEquals(AutomixTools.TransitionTool.ECHO_OUT, p.tool)
        assertTrue("echo beat-synced: ${p.echo?.delayMs}", p.echo!!.delayMs in 400..600) // 500ms at 120bpm
    }

    @Test fun `no confident grid falls back to crossfade even with wide tempo gap`() {
        val p = AutomixTools.planExecution(analysis(120f, grid = false), analysis(140f, grid = false), points())
        assertEquals(AutomixTools.TransitionTool.CROSSFADE, p.tool)
    }

    @Test fun `missing analyses degrade to plain crossfade honestly`() {
        val p = AutomixTools.planExecution(null, null, points())
        assertEquals(AutomixTools.TransitionTool.CROSSFADE, p.tool)
        assertEquals(1.0f, p.incomingSpeed)
        assertEquals(1.0f, p.incomingGain)
    }

    // ---- tempo-sync rule ----

    @Test fun `sync applies when gap small and reports honest ratio`() {
        val (speed, synced) = AutomixTools.tempoSyncRatio(120.0, 124.0)
        assertTrue(synced)
        assertEquals(120.0 / 124.0, speed.toDouble(), 0.001)
    }

    @Test fun `sync applies partially when clamped residual stays within 1 percent`() {
        // gap 6.5% — clamped stretch 6% leaves 0.5% residual: tight enough to lock
        val (speed, synced) = AutomixTools.tempoSyncRatio(120.0, 127.8)
        assertTrue("residual small — should sync", synced)
        assertEquals(0.94f, speed, 0.001f)
    }

    @Test fun `sync honestly refuses when residual exceeds 1 percent`() {
        // gap 8% — clamp leaves ~2%: drifts instead of locking, honest 1.0
        val (speed, synced) = AutomixTools.tempoSyncRatio(120.0, 129.6)
        assertFalse(synced)
        assertEquals(1.0f, speed)
    }

    @Test fun `sync refuses garbage input`() {
        assertEquals(1.0f, AutomixTools.tempoSyncRatio(0.0, 120.0).first)
        assertEquals(1.0f, AutomixTools.tempoSyncRatio(120.0, -5.0).first)
    }

    // ---- loudness ----

    @Test fun `louder incoming attenuates toward outgoing`() {
        val g = AutomixTools.loudnessIncomingGain(-14f, -8f) // incoming 6dB louder
        assertTrue("attenuate: $g", g < 0.51f && g > 0.49f) // ≈ -6dB
    }

    @Test fun `quieter incoming boosts within clamp`() {
        val g = AutomixTools.loudnessIncomingGain(-10f, -13f) // incoming 3dB quieter
        assertTrue("boost: $g", g in 1.3f..1.5f)
    }

    @Test fun `extreme mismatch clamps at 6dB`() {
        val g = AutomixTools.loudnessIncomingGain(-8f, -30f)
        assertTrue("clamped: $g", g <= 2.0f)
    }

    // ---- envelopes ----

    @Test fun `crossfade envelope is the equal-power identity`() {
        for (t in listOf(0.0, 2.0, 4.0, 6.0, 8.0)) {
            assertEquals(AutomixTiming.rampFactors(t / 8.0).first,
                AutomixTools.gainOut(AutomixTools.TransitionTool.CROSSFADE, t, 8.0), 0.001)
        }
    }

    @Test fun `beat cut compresses the transition into a quarter second`() {
        val tool = AutomixTools.TransitionTool.BEAT_CUT
        assertEquals(1.0, AutomixTools.gainOut(tool, 0.0, 8.0), 0.001)
        assertEquals(0.0, AutomixTools.gainOut(tool, 0.26, 8.0), 0.001)
        assertEquals(1.0, AutomixTools.gainIn(tool, 0.09, 8.0), 0.001)
        // the rest of the fade window: outgoing silent, incoming full — no long blend
        assertEquals(0.0, AutomixTools.gainOut(tool, 4.0, 8.0), 0.001)
        assertEquals(1.0, AutomixTools.gainIn(tool, 4.0, 8.0), 0.001)
    }

    @Test fun `echo out ducks the voice early but keeps power decay through the fade`() {
        val tool = AutomixTools.TransitionTool.ECHO_OUT
        val early = AutomixTools.gainOut(tool, 1.5, 8.0)
        val crossfadeAtSame = AutomixTools.gainOut(AutomixTools.TransitionTool.CROSSFADE, 1.5, 8.0)
        assertTrue("voice leaves earlier than crossfade: $early vs $crossfadeAtSame",
            early < crossfadeAtSame * 0.6)
        assertEquals(0.0, AutomixTools.gainOut(tool, 8.0, 8.0), 0.001)
    }
    @Test fun `unknown analysis never presents neutral score as measured match`() {
        assertNull(AutomixTools.measuredMatchPercent(null, analysis(120f), 0.5))
        assertNull(AutomixTools.measuredMatchPercent(analysis(120f).copy(energyDb = -100f), analysis(120f), 0.5))
        assertNull(AutomixTools.measuredMatchPercent(analysis(120f), null, 0.5))
        assertEquals(83, AutomixTools.measuredMatchPercent(analysis(120f), analysis(121f), 0.83))
        assertEquals(0, AutomixTools.measuredMatchPercent(analysis(120f), analysis(121f), 0.0))
    }
    @Test fun `tempo stretch requires both cue grids`() {
        val plan = AutomixTools.planExecution(analysis(120f), analysis(121f, grid = false), points())
        assertFalse(plan.tempoSynced)
        assertEquals(1f, plan.incomingSpeed)
    }

    // ------- PRYOMKA-1: the crossfade must never punch a hole -------
    @Test fun `crossfade envelope keeps total power constant across the whole fade`() {
        val fade = 6.0
        var t = 0.0
        while (t <= fade) {
            val out = AutomixTools.gainOut(AutomixTools.TransitionTool.CROSSFADE, t, fade)
            val inn = AutomixTools.gainIn(AutomixTools.TransitionTool.CROSSFADE, t, fade)
            val power = out * out + inn * inn
            assertEquals("equal-power sum must hold at t=$t", 1.0, power, 1e-9)
            // no discontinuities: consecutive 50ms ticks (the execution cadence) never jump
            if (t > 0.05) {
                val po = AutomixTools.gainOut(AutomixTools.TransitionTool.CROSSFADE, t - 0.05, fade)
                val pi = AutomixTools.gainIn(AutomixTools.TransitionTool.CROSSFADE, t - 0.05, fade)
                assertTrue("out step too big at t=$t", kotlin.math.abs(out - po) < 0.03)
                assertTrue("in step too big at t=$t", kotlin.math.abs(inn - pi) < 0.03)
            }
            t += 0.05
        }
    }

    @Test fun `fallback geometry completes the fade inside the stream with margin`() {
        // unanalyzed outgoing of 200s, fade 6s: the fade must END no later than end-1.2s,
        // or a truncated real stream fires EOF mid-fade and kills the outgoing deck instantly
        val pts = AutomixEngine.transitionPoints(null, null, 6.0, outgoingDurationHintSec = 200.0)
        assertTrue("fade end ${pts.outroStartSec + pts.fadeSec} must respect the EOF margin in 200s",
            pts.outroStartSec + pts.fadeSec <= 200.0 - AutomixEngine.EOF_SAFETY_MARGIN_SEC + 1e-9)
        // structural points are clamped the same way even when analysis wants the very tail
        val a = TrackAnalysis(version = 4, durationSec = 200f, bpm = 120f,
            structure = listOf(Segment(193.5f, 200f, 2, Segment.LBL_OUTRO)))
        val sp = AutomixEngine.transitionPoints(a, null, 6.0, outgoingDurationHintSec = 200.0)
        assertTrue("structural fade end ${sp.outroStartSec + sp.fadeSec} must respect the EOF margin",
            sp.outroStartSec + sp.fadeSec <= 200.0 - AutomixEngine.EOF_SAFETY_MARGIN_SEC + 1e-9)
    }

    @Test fun `sona toolkit selects filter sweep, vinyl brake, vocal handoff, and avoids tool repeats`() {
        val riser = AutomixTools.planExecution(
            analysis(124f).copy(energyDb = -18f),
            analysis(124f).copy(energyDb = -12f),
            points(),
        )
        assertEquals(AutomixTools.TransitionTool.FILTER_SWEEP, riser.tool)

        val brake = AutomixTools.planExecution(
            analysis(128f).copy(energyDb = -8f),
            analysis(92f).copy(energyDb = -26f),
            points(),
        )
        assertEquals(AutomixTools.TransitionTool.VINYL_BRAKE, brake.tool)

        val outVocal = listOf(VocalSection(175f, 182f, 0.8f))
        val inInst = listOf(VocalSection(0f, 20f, 0.05f))
        val handoff = AutomixTools.planExecution(
            analysis(120f, vocal = outVocal),
            analysis(120f, vocal = inInst),
            points(outro = 180.0, fade = 8.0),
        )
        assertEquals(AutomixTools.TransitionTool.VOCAL_HANDOFF, handoff.tool)
        assertTrue(handoff.handoffFraction in 0.20f..0.70f)

        val varied = AutomixTools.planExecution(
            analysis(120f),
            analysis(121f),
            points(),
            previousTool = AutomixTools.TransitionTool.BASS_SWAP,
        )
        assertEquals(AutomixTools.TransitionTool.FILTER_SWEEP, varied.tool)
    }

    @Test fun `bidirectional tempoSyncPair splits stretch across both decks up to 12 percent gap`() {
        val (outSpeed, inSpeed, synced) = AutomixTools.tempoSyncPair(120.0, 131.0)
        assertTrue(synced)
        assertTrue("outgoing speeds up: $outSpeed", outSpeed > 1.0f)
        assertTrue("incoming slows down: $inSpeed", inSpeed < 1.0f)
        assertEquals(120.0 * outSpeed, 131.0 * inSpeed, 0.5)
    }

    @Test fun `filter sweep sets energyLift true on rise and false on cool`() {
        val lift = AutomixTools.planExecution(
            analysis(124f).copy(energyDb = -18f),
            analysis(124f).copy(energyDb = -12f),
            points(),
        )
        assertEquals(AutomixTools.TransitionTool.FILTER_SWEEP, lift.tool)
        assertTrue(lift.energyLift)

        val cool = AutomixTools.planExecution(
            analysis(124f).copy(energyDb = -10f),
            analysis(124f).copy(energyDb = -16f),
            points(),
        )
        assertEquals(AutomixTools.TransitionTool.FILTER_SWEEP, cool.tool)
        assertFalse(cool.energyLift)
    }
}
