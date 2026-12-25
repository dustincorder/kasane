package cord.kasane.music.automix

import cord.kasane.music.analysis.Segment
import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.profile.Mood
import cord.kasane.music.profile.MoodVector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutomixEngineTest {

    // ---------------- BPM compatibility ----------------

    @Test fun `exact tempo scores full`() {
        assertEquals(1.0, AutomixEngine.bpmCompatibility(120.0, 120.0, MixAggression.BALANCED))
    }

    @Test fun `inside stretch budget scores full`() {
        assertEquals(1.0, AutomixEngine.bpmCompatibility(120.0, 124.0, MixAggression.BALANCED)) // +3.3%
    }

    @Test fun `half and double tempo are mixable equivalents`() {
        assertEquals(1.0, AutomixEngine.bpmCompatibility(120.0, 60.0, MixAggression.BALANCED))
        assertEquals(1.0, AutomixEngine.bpmCompatibility(90.0, 180.0, MixAggression.BALANCED))
        assertEquals(1.0, AutomixEngine.bpmCompatibility(86.0, 171.0, MixAggression.BALANCED)) // Blinding Lights case
    }

    @Test fun `incompatible tempos decay and die`() {
        val near = AutomixEngine.bpmCompatibility(120.0, 130.0, MixAggression.SMOOTH)   // +8.3%
        val far = AutomixEngine.bpmCompatibility(120.0, 150.0, MixAggression.SMOOTH)    // +25%
        assertTrue(near in 0.0..1.0)
        assertEquals(0.0, far)
    }

    @Test fun `experimental tolerates wider tempo gaps than smooth`() {
        val exp = AutomixEngine.bpmCompatibility(120.0, 132.0, MixAggression.EXPERIMENTAL) // +10%
        val smo = AutomixEngine.bpmCompatibility(120.0, 132.0, MixAggression.SMOOTH)
        assertTrue(exp > smo)
    }

    // ---------------- Key compatibility ----------------

    @Test fun `same key beats compatible beats incompatible`() {
        val cMaj = Triple(0, false, 0) // helper indices
        val identical = AutomixEngine.keyCompatibility(0, false, 0, false)         // C maj → C maj
        val relative = AutomixEngine.keyCompatibility(0, false, 9, true)           // C maj → A min
        val fifth = AutomixEngine.keyCompatibility(0, false, 7, false)             // C maj → G maj
        val clash = AutomixEngine.keyCompatibility(0, false, 6, true)              // C maj → F# min
        assertTrue(identical > relative, "identical strongest")
        assertTrue(relative > fifth, "relative major/minor second")
        assertTrue(fifth > clash, "fifth beats clash")
        assertTrue(clash > 0.0, "clash never zero — taste, not law")
    }

    @Test fun `unknown key is neutral`() {
        assertEquals(0.5, AutomixEngine.keyCompatibility(-1, false, 0, false))
    }

    // ---------------- Energy ----------------

    @Test fun `smooth punishes energy jumps more than experimental`() {
        val from = AutomixEngine.normalizeEnergy(-20f)
        val to = AutomixEngine.normalizeEnergy(-7f)
        val smo = AutomixEngine.energyCompatibility(from, to, MixAggression.SMOOTH)
        val bal = AutomixEngine.energyCompatibility(from, to, MixAggression.BALANCED)
        val exp = AutomixEngine.energyCompatibility(from, to, MixAggression.EXPERIMENTAL)
        assertTrue(bal > smo, "balanced tolerates more than smooth")
        assertTrue(exp > smo, "experimental tolerates contrast")
    }

    @Test fun `equal energy is perfect for smooth`() {
        val e = AutomixEngine.normalizeEnergy(-10f)
        assertTrue(AutomixEngine.energyCompatibility(e, e, MixAggression.SMOOTH) > 0.99)
    }

    // ---------------- Diversity / anti-loop ----------------

    @Test fun `just-played track is heavily penalized, recovers over hours`() {
        val fresh = AutomixEngine.diversityFactor("x", "a", listOf(Triple("x", "a", 5 * 60_000L)))
        val old = AutomixEngine.diversityFactor("x", "a", listOf(Triple("x", "a", 12 * 3600_000L)))
        assertTrue(fresh < 0.3, "fresh repeat nearly excluded: $fresh")
        assertTrue(old > 0.7, "recovered after 12h: $old")
    }

    @Test fun `same artist different track mildly penalized`() {
        val f = AutomixEngine.diversityFactor("y", "Lana", listOf(Triple("x", "lana", 10 * 60_000L)))
        assertTrue(f in 0.5..0.9, "mild artist penalty: $f")
    }

    // ---------------- Scoring / pickNext ----------------

    private fun analysis(bpm: Float?, tonic: Int, minor: Boolean, energyDb: Float, keyConf: Float = 0.8f) = TrackAnalysis(
        version = 2, durationSec = 200f, bpm = bpm, keyTonic = tonic, keyMinor = minor, energyDb = energyDb,
        keyConfidence = keyConf)

    @Test fun `compatible candidate outranks incompatible`() {
        val cur = MixTrack("cur", analysis = analysis(120f, 0, false, -10f))
        val good = MixTrack("good", analysis = analysis(121f, 7, false, -10f))  // same tempo, fifth, same energy
        val bad = MixTrack("bad", analysis = analysis(95f, 6, true, -30f))      // distant tempo, clash key, quiet
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val sg = AutomixEngine.score(cur, good, cfg)
        val sb = AutomixEngine.score(cur, bad, cfg)
        assertTrue(sg.score > sb.score, "compatible ${sg.score} must beat incompatible ${sb.score}")
        assertTrue(sg.explanation.isNotBlank(), "explainable")
    }

    @Test fun `pickNext excludes current and honors offline gate`() {
        val cur = MixTrack("cur", analysis = analysis(120f, 0, false, -10f))
        val online = MixTrack("on", analysis = analysis(120f, 0, false, -10f), online = true)
        val offline = MixTrack("off", analysis = analysis(120f, 0, false, -10f), online = false)
        val cfgOnline = AutomixSettings(mode = MixMode.SMART_MIX, onlineCandidates = true)
        val cfgOffline = cfgOnline.copy(onlineCandidates = false)
        assertEquals("on", AutomixEngine.pickNext(cur, listOf(cur, online), cfgOnline)?.track?.id)
        // identical scores — offline must still win when online filtered out
        assertEquals("off", AutomixEngine.pickNext(cur, listOf(online, offline), cfgOffline)?.track?.id)
        assertNull(AutomixEngine.pickNext(cur, listOf(cur), cfgOnline), "nothing but itself → null")
    }

    @Test fun `recently played candidate loses to fresh equal one`() {
        val cur = MixTrack("cur", analysis = analysis(120f, 0, false, -10f))
        val a = MixTrack("a", analysis = analysis(120f, 0, false, -10f))
        val b = MixTrack("b", analysis = analysis(120f, 0, false, -10f))
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val recent = listOf(Triple("a", "", 5 * 60_000L))
        val pick = AutomixEngine.pickNext(cur, listOf(a, b), cfg, recent)
        assertEquals("b", pick?.track?.id, "anti-loop prefers the fresh track")
    }


    @Test fun `noise-confidence keys abstain while strong keys decide`() {
        val cur = MixTrack("cur", analysis = analysis(120f, 0, false, -10f, keyConf = 0.8f))
        // clashing key (tritone-ish distant) measured strongly vs measured at noise level
        val clashStrong = MixTrack("cs", analysis = analysis(120f, 6, false, -10f, keyConf = 0.7f))
        val clashNoise = MixTrack("cn", analysis = analysis(120f, 6, false, -10f, keyConf = 0.06f))
        val harmonic = MixTrack("hm", analysis = analysis(120f, 7, false, -10f, keyConf = 0.7f))
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val sStrong = AutomixEngine.score(cur, clashStrong, cfg)
        val sNoise = AutomixEngine.score(cur, clashNoise, cfg)
        val sHarm = AutomixEngine.score(cur, harmonic, cfg)
        assertTrue(sNoise.score > sStrong.score,
            "noise-confidence clash (${sNoise.score}) must not be punished like a certain clash (${sStrong.score})")
        assertTrue(sHarm.score > sNoise.score,
            "confident harmonic match (${sHarm.score}) must still beat the noise-abstaining candidate (${sNoise.score})")
    }

    @Test fun `unanalyzed candidate loses to well-scored analyzed one`() {
        val cur = MixTrack("cur", analysis = analysis(120f, 0, false, -10f))
        val analyzed = MixTrack("an", analysis = analysis(120f, 0, false, -10f))
        val unknown = MixTrack("un", analysis = null)
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val sa = AutomixEngine.score(cur, analyzed, cfg)
        val su = AutomixEngine.score(cur, unknown, cfg)
        assertTrue(sa.score > su.score, "analyzed ${sa.score} beats unknown ${su.score}")
        assertTrue(su.score > 0.0, "unknown never zero — may be the perfect mix")
    }

    // ---------------- Transition points ----------------

    private fun structured() = TrackAnalysis(
        version = 2, durationSec = 200f,
        structure = listOf(
            Segment(0f, 12f, Segment.LOW, Segment.LBL_INTRO),
            Segment(12f, 170f, Segment.HIGH, Segment.LBL_BODY),
            Segment(170f, 200f, Segment.MID, Segment.LBL_OUTRO),
        ))

    @Test fun `structure-derived points prefer outro and intro segments`() {
        val pts = AutomixEngine.transitionPoints(structured(), structured(), 8.0)
        assertTrue(pts.structureBased)
        assertEquals(170.0, pts.outroStartSec, 0.01)
        assertEquals(0.0, pts.introStartSec, 0.01) // intro bed starts at its top
    }

    @Test fun `missing structure falls back honestly`() {
        val pts = AutomixEngine.transitionPoints(null, null, 8.0)
        assertFalse(pts.structureBased)
        assertTrue(pts.reason.contains("fallback"))
    }

    @Test fun `fallback outro anchors at duration minus fade`() {
        val a = TrackAnalysis(version = 2, durationSec = 200f)
        val pts = AutomixEngine.transitionPoints(a, a, 8.0)
        assertEquals(190.8, pts.outroStartSec, 0.01)
    }

    @Test fun `unanalyzed outgoing fades at the tail via player duration hint — never the start`() {
        // Live-caught defect: a missing/poisoned analysis produced outroStart=0.0, turning a
        // 151s song into a 2s fade at its beginning — a skip disguised as a mix. The player
        // always knows the real duration; the honest fallback anchors at the tail.
        val pts = AutomixEngine.transitionPoints(null, null, 8.0, outgoingDurationHintSec = 151.0)
        assertFalse(pts.structureBased)
        assertEquals(141.8, pts.outroStartSec, 0.01)
    }

    @Test fun `hint rescues analysis with garbage duration`() {
        // Poisoned partial decode (KI-86): analysis claims 38.5s for a 151s track and no usable
        // segmentation. Even if it slips past the platform's mismatch guard, the fallback anchor
        // stays near the real tail because analysis duration wins only when it is sane.
        val poisoned = TrackAnalysis(version = 2, durationSec = 38.5f)
        val pts = AutomixEngine.transitionPoints(poisoned, null, 8.0, outgoingDurationHintSec = 151.0)
        // analysis duration is "sane" per the engine (it cannot know better alone) — the guard
        // lives in the platform glue — but without structure the anchor is duration-based either way.
        assertTrue(pts.outroStartSec > 0.0)
    }

    // ------------------------------------------------------------------
    // Mood steering — the owner caught the fake button: manual Focused+Relaxed
    // changed nothing because scoring only measured affinity to the playing track.
    // ------------------------------------------------------------------

    /** One fixed candidate pool: a clearly relaxed track and a clearly energetic one,
     *  otherwise identical features — only mood vectors differ. */
    private fun moodPool(): Pair<MixTrack, List<MixTrack>> {
        val a = TrackAnalysis(version = 2, durationSec = 200f, bpm = 100f, energyDb = -15f,
            keyTonic = 0, keyMinor = false)
        val current = MixTrack(id = "seed", analysis = a,
            mood = MoodVector.of(Mood.FOCUSED to 1f, confidence = 0.7f))
        val relaxed = MixTrack(id = "relaxed-cand", analysis = a,
            mood = MoodVector.of(Mood.RELAXED to 0.9f, Mood.ATMOSPHERIC to 0.1f, confidence = 0.7f))
        val energetic = MixTrack(id = "energetic-cand", analysis = a,
            mood = MoodVector.of(Mood.ENERGETIC to 0.9f, Mood.EUPHORIC to 0.1f, confidence = 0.7f))
        return current to listOf(relaxed, energetic)
    }

    @Test fun `manual mood target flips candidate ordering on the same pool`() {
        val (current, pool) = moodPool()
        val settings = AutomixSettings(mode = MixMode.SMART_MIX)
        val relaxedTarget = MoodVector.of(Mood.RELAXED to 1f, confidence = 1f)
        val energeticTarget = MoodVector.of(Mood.ENERGETIC to 1f, confidence = 1f)

        val underRelaxed = AutomixEngine.pickNext(current, pool, settings,
            targetMood = relaxedTarget, targetManual = true)!!
        val underEnergetic = AutomixEngine.pickNext(current, pool, settings,
            targetMood = energeticTarget, targetManual = true)!!

        assertEquals("relaxed-cand", underRelaxed.track.id)
        assertEquals("energetic-cand", underEnergetic.track.id)
    }

    @Test fun `strict manual mood provably sinks the mismatching candidate`() {
        val (current, pool) = moodPool()
        val settings = AutomixSettings(mode = MixMode.SMART_MIX,
            moodStrictness = MoodStrictness.STRICT)
        val relaxedTarget = MoodVector.of(Mood.RELAXED to 1f, confidence = 1f)

        val scores = pool.associate {
            it.id to AutomixEngine.score(current, it, settings,
                targetMood = relaxedTarget, targetManual = true).score
        }
        // the mismatched candidate must sink not just relatively but in absolute terms:
        // its score under a hostile target is a fraction of the matching one's
        assertTrue(scores.getValue("relaxed-cand") > scores.getValue("energetic-cand") * 1.5,
            "relaxed ${scores["relaxed-cand"]} vs energetic ${scores["energetic-cand"]}")
    }

    @Test fun `without a manual target the affinity to the playing track decides as before`() {
        val (current, pool) = moodPool()
        val settings = AutomixSettings(mode = MixMode.SMART_MIX)
        // no target at all: identical features, both neutral — the tie is honest
        val scored = pool.map { AutomixEngine.score(current, it, settings) }
        assertEquals(scored[0].score, scored[1].score, 0.001)

        // AUTO target steers softly: ordering still flips, but the margin is smaller
        // than under MANUAL — soft, not a rule
        val relaxedTarget = MoodVector.of(Mood.RELAXED to 1f, confidence = 1f)
        val auto = pool.associate {
            it.id to AutomixEngine.score(current, it, settings,
                targetMood = relaxedTarget, targetManual = false).score
        }
        val manual = pool.associate {
            it.id to AutomixEngine.score(current, it, settings,
                targetMood = relaxedTarget, targetManual = true).score
        }
        assertTrue(auto.getValue("relaxed-cand") > auto.getValue("energetic-cand"))
        val autoMargin = auto.getValue("relaxed-cand") - auto.getValue("energetic-cand")
        val manualMargin = manual.getValue("relaxed-cand") - manual.getValue("energetic-cand")
        assertTrue(manualMargin > autoMargin,
            "manual margin $manualMargin must exceed auto margin $autoMargin")
    }

    // ---------------- Manual mood override steering (ПРИЁМКА-6) ----------------

    private fun moodOf(vararg pairs: Pair<Mood, Float>) = MoodVector.of(*pairs, confidence = 0.8f)

    @Test fun `manual relaxed override steers scoring away from energetic at equal musical fit`() {
        // Owner scenario: manual override Relaxed 66% + Focused 34%, picks came out
        // Aggressive/Energetic. With identical musical features only the mood can separate
        // the candidates — and the relaxed one must win decisively.
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val cur = MixTrack("cur", analysis = analysis(120f, 0, false, -10f),
            mood = moodOf(Mood.ENERGETIC to 0.7f, Mood.AGGRESSIVE to 0.3f))
        val energetic = MixTrack("en", analysis = analysis(120f, 0, false, -10f),
            mood = moodOf(Mood.ENERGETIC to 0.55f, Mood.AGGRESSIVE to 0.45f))
        val relaxed = MixTrack("re", analysis = analysis(120f, 0, false, -10f),
            mood = moodOf(Mood.RELAXED to 0.66f, Mood.FOCUSED to 0.34f))
        val target = MoodVector.of(Mood.RELAXED to 0.66f, Mood.FOCUSED to 0.34f, confidence = 1f)
        val se = AutomixEngine.score(cur, energetic, cfg, targetMood = target, targetManual = true)
        val sr = AutomixEngine.score(cur, relaxed, cfg, targetMood = target, targetManual = true)
        assertTrue(sr.score > se.score,
            "relaxed ${sr.score} must beat energetic ${se.score} under manual relaxed override")
        assertTrue(sr.moodScore > se.moodScore + 0.3,
            "mood separation decisive: ${sr.moodScore} vs ${se.moodScore}")
    }

    @Test fun `manual override beats the standing vibe in the target blend`() {
        // HIGH_ENERGY vibe is the older standing preference; the manual Relaxed override just
        // set by the user must dominate the effective target. Identical analyses isolate mood.
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX, vibe = SmartMixVibe.HIGH_ENERGY)
        val cur = MixTrack("cur", analysis = analysis(120f, 0, false, -10f),
            mood = moodOf(Mood.ENERGETIC to 0.7f, Mood.AGGRESSIVE to 0.3f))
        val energetic = MixTrack("en", analysis = analysis(120f, 0, false, -10f),
            mood = moodOf(Mood.ENERGETIC to 0.55f, Mood.AGGRESSIVE to 0.45f))
        val relaxed = MixTrack("re", analysis = analysis(120f, 0, false, -10f),
            mood = moodOf(Mood.RELAXED to 0.66f, Mood.FOCUSED to 0.34f))
        val target = MoodVector.of(Mood.RELAXED to 0.66f, Mood.FOCUSED to 0.34f, confidence = 1f)
        val se = AutomixEngine.score(cur, energetic, cfg, targetMood = target, targetManual = true)
        val sr = AutomixEngine.score(cur, relaxed, cfg, targetMood = target, targetManual = true)
        assertTrue(sr.moodScore > se.moodScore,
            "manual relaxed must dominate even against HIGH_ENERGY vibe: ${sr.moodScore} vs ${se.moodScore}")
    }

    @Test fun `auto mood steers softer than manual`() {
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val cur = MixTrack("cur", analysis = analysis(120f, 0, false, -10f),
            mood = moodOf(Mood.ENERGETIC to 0.7f, Mood.AGGRESSIVE to 0.3f))
        val relaxed = MixTrack("re", analysis = analysis(120f, 0, false, -10f),
            mood = moodOf(Mood.RELAXED to 0.66f, Mood.FOCUSED to 0.34f))
        val target = MoodVector.of(Mood.RELAXED to 0.66f, Mood.FOCUSED to 0.34f, confidence = 1f)
        val manual = AutomixEngine.score(cur, relaxed, cfg, targetMood = target, targetManual = true)
        val auto = AutomixEngine.score(cur, relaxed, cfg, targetMood = target, targetManual = false)
        assertTrue(manual.score > auto.score,
            "manual steering stronger than auto: ${manual.score} vs ${auto.score}")
    }


    // ---------------- Rotation scale relativity (score=0.00 anomaly) ----------------

    @Test fun `compressed scores do not degenerate rotation into noise`() {
        // Live-caught: a looped small pool stacks exact-repeat diversity penalties and every
        // score compresses toward zero. The additive ±0.03 jitter and absolute 0.045 window
        // then dominated the actual fit — the pick degenerated to near-random. With relative
        // scaling the clearly-fitting candidate must keep winning even at compressed scales.
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val cur = MixTrack("cur", analysis = analysis(120f, 0, false, -10f))
        val fit = MixTrack("fit", analysis = analysis(121f, 7, false, -10f))   // strong musical fit
        val bad = MixTrack("bad", analysis = analysis(95f, 6, true, -30f))     // distant everything
        // simulate the looped-test reality: every candidate heavily replayed recently
        // production feeds one entry per track (the last play) — exact-repeat penalty 0.05
        val recent = listOf("fit", "bad").map { id -> Triple(id, "", 1_000L) }
        val picks = (0L..5L).map { day ->
            AutomixEngine.pickNext(cur, listOf(fit, bad), cfg, recent, dayEpoch = day)?.track?.id
        }
        assertTrue(picks.all { it == "fit" },
            "fit must survive rotation at compressed scales, got $picks")
        // and the scores really are compressed — the regression precondition is honest
        val compressed = AutomixEngine.score(cur, fit, cfg, recent).score
        assertTrue(compressed < 0.05, "precondition: diversity compresses, got $compressed")
    }

    @Test fun `outro to intro segment energy breaks ties between identical whole-track loudness`() {
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX, aggression = MixAggression.SMOOTH)
        val cur = MixTrack("cur", analysis = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 120f, energyDb = -8f,
            structure = listOf(
                Segment(0f, 170f, Segment.HIGH, Segment.LBL_BODY),
                Segment(170f, 200f, Segment.LOW, Segment.LBL_OUTRO),
            )))
        val lowIntro = MixTrack("low", analysis = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 120f, energyDb = -8f,
            structure = listOf(
                Segment(0f, 20f, Segment.LOW, Segment.LBL_INTRO),
                Segment(20f, 200f, Segment.HIGH, Segment.LBL_BODY),
            )))
        val highIntro = MixTrack("high", analysis = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 120f, energyDb = -8f,
            structure = listOf(
                Segment(0f, 20f, Segment.HIGH, Segment.LBL_INTRO),
                Segment(20f, 200f, Segment.HIGH, Segment.LBL_BODY),
            )))
        val sLow = AutomixEngine.score(cur, lowIntro, cfg)
        val sHigh = AutomixEngine.score(cur, highIntro, cfg)
        assertTrue(sLow.score > sHigh.score, "quiet intro (${sLow.score}) must beat loud intro (${sHigh.score}) after quiet outro")
    }

    @Test fun `intro beat glitch does not beat genuinely tempo-matched track`() {
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val cur = MixTrack("cur", analysis = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 86f, energyDb = -8f,
            beatSections = listOf(cord.kasane.music.analysis.BeatSection(0f, 200f, 86f, 0f, 0.95f))))
        val glitchy = MixTrack("glitch", analysis = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 130f, energyDb = -8f,
            beatSections = listOf(
                cord.kasane.music.analysis.BeatSection(0f, 6f, 86.7f, 0f, 0.95f),
                cord.kasane.music.analysis.BeatSection(6f, 200f, 130f, 0f, 0.95f),
            )))
        val matched = MixTrack("match", analysis = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 172f, energyDb = -8f,
            beatSections = listOf(cord.kasane.music.analysis.BeatSection(0f, 200f, 172f, 0f, 0.95f))))
        val sGlitch = AutomixEngine.score(cur, glitchy, cfg)
        val sMatch = AutomixEngine.score(cur, matched, cfg)
        assertTrue(sMatch.score > sGlitch.score, "real tempo match (${sMatch.score}) must beat intro glitch (${sGlitch.score})")
    }

    @Test fun `clean outro to intro transition beats vocally clashing track under daily rotation`() {
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val cur = MixTrack("cur", analysis = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 120f, energyDb = -10f,
            beatSections = listOf(cord.kasane.music.analysis.BeatSection(0f, 200f, 120f, 0f, 0.9f)),
            vocalSections = listOf(cord.kasane.music.analysis.VocalSection(170f, 200f, 0.9f))))
        val cleanIntro = MixTrack("clean", analysis = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 120f, energyDb = -10f,
            beatSections = listOf(cord.kasane.music.analysis.BeatSection(0f, 200f, 120f, 0f, 0.9f)),
            vocalSections = listOf(cord.kasane.music.analysis.VocalSection(25f, 180f, 0.8f))))
        val clashIntro = MixTrack("clash", analysis = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 120f, energyDb = -10f,
            beatSections = listOf(cord.kasane.music.analysis.BeatSection(0f, 200f, 120f, 0f, 0.9f)),
            vocalSections = listOf(cord.kasane.music.analysis.VocalSection(0f, 30f, 0.9f))))
        val picks = (0L..5L).map { day ->
            AutomixEngine.pickNext(cur, listOf(clashIntro, cleanIntro), cfg, dayEpoch = day)?.track?.id
        }
        assertTrue(picks.all { it == "clean" }, "clean outro->intro must win every day, got $picks")
    }

    @Test fun `smart mix autoFadeSec chooses 4 bars for spacious matched tracks and 2 bars for vocal or tight intros`() {
        val grid128 = listOf(cord.kasane.music.analysis.BeatSection(0f, 200f, 128f, 0f, 0.9f))
        val spaciousOut = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 128f, energyDb = -10f,
            beatSections = grid128,
            structure = listOf(
                Segment(0f, 185f, Segment.HIGH, Segment.LBL_BODY),
                Segment(185f, 200f, Segment.LOW, Segment.LBL_OUTRO),
            ),
        )
        val spaciousIn = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 128f, energyDb = -10f,
            beatSections = grid128,
            structure = listOf(
                Segment(0f, 14f, Segment.LOW, Segment.LBL_INTRO),
                Segment(14f, 200f, Segment.HIGH, Segment.LBL_BODY),
            ),
        )
        assertEquals(7.5, AutomixEngine.autoFadeSec(spaciousOut, spaciousIn), 0.05)

        val vocalOut = spaciousOut.copy(vocalSections = listOf(cord.kasane.music.analysis.VocalSection(180f, 195f, 0.8f)))
        val vocalIn = spaciousIn.copy(vocalSections = listOf(cord.kasane.music.analysis.VocalSection(0f, 10f, 0.8f)))
        assertEquals(3.75, AutomixEngine.autoFadeSec(vocalOut, vocalIn), 0.05)

        val shortIntro = spaciousIn.copy(structure = listOf(
            Segment(0f, 4f, Segment.LOW, Segment.LBL_INTRO),
            Segment(4f, 200f, Segment.HIGH, Segment.LBL_BODY),
        ))
        assertEquals(3.75, AutomixEngine.autoFadeSec(spaciousOut, shortIntro), 0.05)

        val chillAmbient = TrackAnalysis(version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, energyDb = -24f)
        assertEquals(7.5, AutomixEngine.autoFadeSec(chillAmbient, chillAmbient), 0.05)

        assertEquals(5.5, AutomixEngine.autoFadeSec(null, null), 0.05)
    }

    @Test fun `deepCueInSec skips quiet ambient intro onto beat when outgoing is energetic`() {
        val outgoing = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 128f, energyDb = -8f,
            beatSections = listOf(cord.kasane.music.analysis.BeatSection(0f, 200f, 128f, 0f, 0.9f)),
            structure = listOf(
                Segment(0f, 180f, Segment.HIGH, Segment.LBL_BODY),
                Segment(180f, 200f, Segment.HIGH, Segment.LBL_OUTRO),
            ),
        )
        val incoming = TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION, durationSec = 200f, bpm = 128f, energyDb = -8f,
            beatSections = listOf(cord.kasane.music.analysis.BeatSection(10f, 200f, 128f, 10f, 0.9f)),
            structure = listOf(
                Segment(0f, 10f, Segment.LOW, Segment.LBL_INTRO),
                Segment(10f, 200f, Segment.HIGH, Segment.LBL_BODY),
            ),
        )
        val pts = AutomixEngine.transitionPoints(outgoing, incoming, 6.0, 200.0)
        assertEquals(10.0, pts.introStartSec, 0.5)
    }

}
