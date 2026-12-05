package cord.kasane.music.automix

import cord.kasane.music.analysis.BeatSection
import cord.kasane.music.analysis.Segment
import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.analysis.VocalSection
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Engine-side verification of the Sona CORE wave: beat snapping of transition points,
 * vocal-aware exit adjustment, plan-quality prediction ordering, anti-loop rotation.
 * Fixtures are constructed analyses — the measurement side is covered in SonaWaveCoreTest.
 */
class SonaWaveEngineTest {

    private fun analysis(
        duration: Float = 200f,
        bpm: Float = 120f,
        outroAt: Float = 180f,
        beatSections: List<BeatSection> = emptyList(),
        vocalSections: List<VocalSection> = emptyList(),
        tonic: Int = 9, minor: Boolean = true,
    ): TrackAnalysis {
        val structure = mutableListOf<Segment>()
        structure += Segment(0f, 20f, Segment.MID, Segment.LBL_INTRO)
        structure += Segment(20f, outroAt, Segment.HIGH, Segment.LBL_BODY)
        structure += Segment(outroAt, duration, Segment.LOW, Segment.LBL_OUTRO)
        return TrackAnalysis(
            version = 3, durationSec = duration, bpm = bpm, beatPhaseSec = 0f,
            keyTonic = tonic, keyMinor = minor, keyConfidence = 0.6f,
            lufsI = -14f, energyDb = -12f, structure = structure,
            beatSections = beatSections, vocalSections = vocalSections)
    }

    private fun grid(bpm: Float, end: Float = 200f, conf: Float = 0.8f) =
        BeatSection(0f, end, bpm, 0.0f, conf, downbeatPhase = 0)

    // ---- P0-5: snapping ----

    @Test fun `transition points snap onto the beat grid when confident`() {
        val out = analysis(bpm = 120f, outroAt = 180.3f, beatSections = listOf(grid(120f)))
        val inc = analysis(bpm = 120f, beatSections = listOf(grid(120f)))
        val p = AutomixEngine.transitionPoints(out, inc, 8.0)
        // outro structural start 180.3 — at 120bpm the grid hits 180.0 exactly (beat 360)
        assertTrue("snapped to grid: ${p.outroStartSec}", abs(p.outroStartSec - 180.0) < 0.01)
        assertTrue("reason reports snapping: ${p.reason}", p.reason.contains("beat-snapped"))
    }

    @Test fun `off-grid material keeps structural points untouched`() {
        val out = analysis(bpm = 120f, outroAt = 180.3f) // no beat sections — rubato/ambient
        val inc = analysis(bpm = 120f)
        val p = AutomixEngine.transitionPoints(out, inc, 8.0)
        assertEquals(180.3, p.outroStartSec, 0.01)
    }

    // ---- P0-4: vocal-aware exit ----

    @Test fun `voice-on-voice overlap moves the exit toward the quiet pocket`() {
        // outgoing: voice everywhere except one instrumental pocket at 170-176
        val vocalFull = listOf(
            VocalSection(0f, 170f, 0.8f),
            VocalSection(176f, 200f, 0.8f))
        val out = analysis(outroAt = 180f, vocalSections = vocalFull)
        val inc = analysis(vocalSections = listOf(VocalSection(0f, 200f, 0.8f)))
        val p = AutomixEngine.transitionPoints(out, inc, 8.0)
        assertTrue("vocal-aware adjustment engaged: ${p.reason}", p.reason.contains("vocal-aware"))
        assertTrue("exit moved toward the pocket: ${p.outroStartSec}",
            p.outroStartSec in 168.0..177.0)
    }

    @Test fun `no voice evidence anywhere leaves the structural exit alone`() {
        val out = analysis(outroAt = 180f) // no vocal sections at all
        val inc = analysis()
        val p = AutomixEngine.transitionPoints(out, inc, 8.0)
        assertEquals(180.0, p.outroStartSec, 0.01)
        assertTrue(!p.reason.contains("vocal-aware"))
    }

    // ---- P2-9: quality prediction ----

    @Test fun `vocal-clashing pair predicts lower quality than clean pair`() {
        val hotOut = analysis(outroAt = 180f,
            vocalSections = listOf(VocalSection(0f, 200f, 0.9f)))
        val hotIn = analysis(vocalSections = listOf(VocalSection(0f, 200f, 0.9f)))
        val cleanIn = analysis(vocalSections = listOf(VocalSection(30f, 150f, 0.9f)))
        val ptsHot = AutomixEngine.transitionPoints(hotOut, hotIn, 8.0)
        val ptsClean = AutomixEngine.transitionPoints(hotOut, cleanIn, 8.0)
        val qHot = AutomixEngine.transitionQuality(hotOut, hotIn, ptsHot)
        val qClean = AutomixEngine.transitionQuality(hotOut, cleanIn, ptsClean)
        assertTrue("clash ${qHot.score} < clean ${qClean.score}", qHot.score < qClean.score - 0.1)
    }

    @Test fun `tempo-mismatched pair predicts lower quality than locked pair`() {
        val out = analysis(bpm = 120f, beatSections = listOf(grid(120f)))
        val locked = analysis(bpm = 120f, beatSections = listOf(grid(120f)))
        val drifting = analysis(bpm = 138f, beatSections = listOf(grid(138f)))
        val pLock = AutomixEngine.transitionPoints(out, locked, 8.0)
        val pDrift = AutomixEngine.transitionPoints(out, drifting, 8.0)
        val qLock = AutomixEngine.transitionQuality(out, locked, pLock)
        val qDrift = AutomixEngine.transitionQuality(out, drifting, pDrift)
        assertTrue("locked ${qLock.score} > drifting ${qDrift.score}", qLock.score > qDrift.score + 0.15)
    }

    @Test fun `quality ordering agrees with final candidate scoring`() {
        // two candidates identical in features — one vocally clean, one clashing through
        // the whole overlap: feature similarity ties, quality must break it honestly
        val cur = MixTrack("cur", analysis = analysis(outroAt = 180f,
            vocalSections = listOf(VocalSection(0f, 200f, 0.9f))))
        val clean = MixTrack("clean", analysis = analysis(tonic = 9, minor = true,
            vocalSections = listOf(VocalSection(30f, 150f, 0.9f))))
        val clashing = MixTrack("clash", analysis = analysis(tonic = 9, minor = true,
            vocalSections = listOf(VocalSection(0f, 200f, 0.9f))))
        val settings = AutomixSettings(mode = MixMode.SMART_MIX)
        val sClean = AutomixEngine.score(cur, clean, settings)
        val sClash = AutomixEngine.score(cur, clashing, settings)
        assertTrue("clean ${sClean.score} > clash ${sClash.score} — ${sClash.explanation}",
            sClean.score > sClash.score)
        assertTrue("quality visible in explanation", sClash.explanation.contains("mix quality"))
    }

    // ---- P2-12/13: anti-loop ----

    @Test fun `dayEpoch zero keeps deterministic argmax`() {
        val cur = MixTrack("cur", analysis = analysis())
        val better = MixTrack("better", analysis = analysis(bpm = 121f))
        val worse = MixTrack("worse", analysis = analysis(bpm = 139f))
        val settings = AutomixSettings(mode = MixMode.SMART_MIX)
        val picks = (1..5).map {
            AutomixEngine.pickNext(cur, listOf(better, worse), settings, dayEpoch = 0)?.track?.id
        }.toSet()
        assertEquals(setOf("better"), picks)
    }

    @Test fun `near-tie pool rotates across days but is deterministic within a day`() {
        val cur = MixTrack("cur", analysis = analysis(bpm = 120f))
        // three near-identical candidates — scoring ties within the pool radius
        val cands = listOf("aa", "bb", "cc", "dd").map {
            MixTrack(it, analysis = analysis(bpm = 120.4f))
        }
        val settings = AutomixSettings(mode = MixMode.SMART_MIX)
        val dayPicks = (1L..14L).map { d ->
            AutomixEngine.pickNext(cur, cands, settings, dayEpoch = d)?.track?.id
        }
        // within-day determinism
        for (d in 1L..5L) {
            val a = AutomixEngine.pickNext(cur, cands, settings, dayEpoch = d)?.track?.id
            val b = AutomixEngine.pickNext(cur, cands, settings, dayEpoch = d)?.track?.id
            assertEquals("day $d deterministic", a, b)
        }
        assertTrue("rotation across days: $dayPicks", dayPicks.toSet().size > 1)
        // a dominant winner must still win regardless of rotation — quality first, jitter second
        val dominant = MixTrack("dominant", analysis = analysis(bpm = 120.0f, tonic = 9, minor = true))
        val junk = listOf("x", "y").map { MixTrack(it, analysis = analysis(bpm = 170f, tonic = 3, minor = false)) }
        for (d in 1L..10L) {
            assertEquals("dominant wins day $d", "dominant",
                AutomixEngine.pickNext(cur, junk + dominant, settings, dayEpoch = d)?.track?.id)
        }
    }

    // ---- P2-11: Smart Mix Vibe presets ----

    @Test fun `vibe presets steer selection across high-energy, chill, instrumental and night-drive`() {
        val cur = MixTrack("cur", analysis = analysis(bpm = 122f))
        val banger = MixTrack(
            "banger",
            analysis = TrackAnalysis(
                version = 3, durationSec = 200f, bpm = 128f, energyDb = -8f,
                spectralCentroidHz = 2900f, keyTonic = 0, keyMinor = false, keyConfidence = 0.7f,
                vocalSections = listOf(VocalSection(15f, 185f, 0.85f)),
            ),
            mood = cord.kasane.music.profile.MoodVector.of(cord.kasane.music.profile.Mood.ENERGETIC to 0.8f, cord.kasane.music.profile.Mood.EUPHORIC to 0.2f, confidence = 0.8f),
        )
        val chill = MixTrack(
            "chill",
            analysis = TrackAnalysis(
                version = 3, durationSec = 200f, bpm = 86f, energyDb = -26f,
                spectralCentroidHz = 1400f, keyTonic = 4, keyMinor = false, keyConfidence = 0.7f,
                vocalSections = listOf(VocalSection(30f, 150f, 0.6f)),
            ),
            mood = cord.kasane.music.profile.MoodVector.of(cord.kasane.music.profile.Mood.RELAXED to 0.8f, cord.kasane.music.profile.Mood.ATMOSPHERIC to 0.2f, confidence = 0.8f),
        )
        val instrumental = MixTrack(
            "inst",
            analysis = TrackAnalysis(
                version = 3, durationSec = 200f, bpm = 118f, energyDb = -16f,
                spectralCentroidHz = 1800f, keyTonic = 9, keyMinor = true, keyConfidence = 0.7f,
                // scanned vocal sections with near-zero vocal presence
                vocalSections = listOf(VocalSection(80f, 84f, 0.05f)),
            ),
            mood = cord.kasane.music.profile.MoodVector.of(cord.kasane.music.profile.Mood.FOCUSED to 0.7f, cord.kasane.music.profile.Mood.ATMOSPHERIC to 0.3f, confidence = 0.8f),
        )

        val pool = listOf(banger, chill, instrumental)
        assertEquals(
            "banger",
            AutomixEngine.pickNext(cur, pool, AutomixSettings(mode = MixMode.SMART_MIX, vibe = SmartMixVibe.HIGH_ENERGY))?.track?.id,
        )
        assertEquals(
            "chill",
            AutomixEngine.pickNext(cur, pool, AutomixSettings(mode = MixMode.SMART_MIX, vibe = SmartMixVibe.CHILL))?.track?.id,
        )
        assertEquals(
            "inst",
            AutomixEngine.pickNext(cur, pool, AutomixSettings(mode = MixMode.SMART_MIX, vibe = SmartMixVibe.INSTRUMENTAL))?.track?.id,
        )
        assertEquals(
            "inst",
            AutomixEngine.pickNext(cur, listOf(banger, instrumental), AutomixSettings(mode = MixMode.SMART_MIX, vibe = SmartMixVibe.NIGHT_DRIVE))?.track?.id,
        )
    }
}
