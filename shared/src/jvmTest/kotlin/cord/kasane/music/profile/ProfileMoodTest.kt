package cord.kasane.music.profile

import cord.kasane.music.analysis.TrackAnalysis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

/** Synthetic feature builder — only the fields mood classification reads. */
private fun features(
    bpm: Float? = null,
    energyDb: Float = -30f,
    valence: Float = 0.5f,
    arousal: Float = 0.5f,
    danceability: Float = 0.5f,
    minor: Boolean = false,
    keyConfidence: Float = 0.8f,
    // mid-bright default — post-calibration the classifier reads spectral darkness;
    // fixtures that don't care about brightness must not read as pitch-black ambient texture
    spectralCentroidHz: Float = 2000f,
    loudnessRange: Float = 5f,
) = TrackAnalysis(
    version = 1, durationSec = 200f, bpm = bpm, keyTonic = 0, keyMinor = minor,
    keyConfidence = keyConfidence, energyDb = energyDb, danceability = danceability,
    valence = valence, arousal = arousal, moodConfidence = 0.3f,
    spectralCentroidHz = spectralCentroidHz, loudnessRange = loudnessRange,
)

class ProfileMoodTest {

    // ---- events & skip thresholds ----

    @Test fun `skip classification — early before 30 percent, late after`() {
        val early = ListeningEvent(ListenEventType.SKIP, "t", positionMs = 20_000, durationMs = 200_000, timestampMs = 0)
        val late = ListeningEvent(ListenEventType.SKIP, "t", positionMs = 150_000, durationMs = 200_000, timestampMs = 0)
        val edge = ListeningEvent(ListenEventType.SKIP, "t", positionMs = 61_000, durationMs = 200_000, timestampMs = 0)
        assertTrue(early.skipEarly)
        assertTrue(late.skipLate)
        assertTrue(edge.skipLate) // 30.5% — just past the threshold
    }

    @Test fun `early skip hurts affinity, late skip nearly neutral`() {
        var p = ListenerProfile()
        val now = 1_000_000L
        p = p.record(ListeningEvent(ListenEventType.SKIP, "hated", positionMs = 5_000, durationMs = 200_000, timestampMs = now))
        p = p.record(ListeningEvent(ListenEventType.SKIP, "meh", positionMs = 190_000, durationMs = 200_000, timestampMs = now))
        assertTrue("early skip negative: ${p.trackAffinity("hated", now)}", p.trackAffinity("hated", now) < -0.5)
        assertTrue("late skip weakly negative: ${p.trackAffinity("meh", now)}",
            p.trackAffinity("meh", now) < 0 && p.trackAffinity("meh", now) > -0.3)
    }

    @Test fun `replay beats completion beats plain play`() {
        var p = ListenerProfile()
        val now = 1_000_000L
        p = p.record(ListeningEvent(ListenEventType.PLAY, "played", timestampMs = now))
        p = p.record(ListeningEvent(ListenEventType.COMPLETION, "completed", timestampMs = now))
        p = p.record(ListeningEvent(ListenEventType.REPLAY, "replayed", timestampMs = now))
        assertTrue(p.trackAffinity("replayed", now) > p.trackAffinity("completed", now))
        assertTrue(p.trackAffinity("completed", now) > p.trackAffinity("played", now))
    }

    // ---- decay ----

    @Test fun `affinity decays with half-life`() {
        var p = ListenerProfile()
        val t0 = 10_000_000L
        p = p.record(ListeningEvent(ListenEventType.COMPLETION, "old", timestampMs = t0))
        val fresh = p.trackAffinity("old", t0)
        val aged = p.trackAffinity("old", t0 + ListenerProfile.HALF_LIFE_DAYS * DAY)
        assertTrue("half-life decay: $aged vs $fresh", abs(aged - fresh / 2) < 0.05)
        val ancient = p.trackAffinity("old", t0 + 5 * ListenerProfile.HALF_LIFE_DAYS * DAY)
        assertTrue("ancient whispers but nonzero", ancient > 0 && ancient < fresh / 16 + 0.05)
    }

    @Test fun `recent completion outweighs ancient completion`() {
        var p = ListenerProfile()
        val now = 500L * DAY
        p = p.record(ListeningEvent(ListenEventType.COMPLETION, "ancient", timestampMs = now - 120 * DAY))
        p = p.record(ListeningEvent(ListenEventType.COMPLETION, "recent", timestampMs = now - DAY))
        assertTrue(p.trackAffinity("recent", now) > 2 * p.trackAffinity("ancient", now))
    }

    // ---- artists ----

    @Test fun `artist affinity aggregates across tracks`() {
        var p = ListenerProfile()
        val now = 1_000_000L
        repeat(3) { i ->
            p = p.record(ListeningEvent(ListenEventType.COMPLETION, "t$i", artist = "Radiohead", timestampMs = now))
        }
        assertTrue("3 completions accumulate", p.artistAffinity("Radiohead", now) >= 2.9)
        assertEquals(0.0, p.artistAffinity("Unknown", now), 0.001)
    }

    // ---- time-of-day ----

    @Test fun `daypart preferences separate morning from evening listening`() {
        var p = ListenerProfile()
        // morning = 9:00 UTC → 9*3600*1000 ms in day
        val morning = 9 * HOUR
        val evening = 20 * HOUR
        repeat(4) {
            p = p.record(ListeningEvent(ListenEventType.COMPLETION, "morning-track", timestampMs = morning + it * 1000))
            p = p.record(ListeningEvent(ListenEventType.COMPLETION, "evening-track", timestampMs = evening + it * 1000))
        }
        assertTrue(p.dayPartAffinity("morning-track", DayPart.MORNING, morning + 5000) >
            p.dayPartAffinity("morning-track", DayPart.EVENING, morning + 5000))
        assertTrue(p.dayPartAffinity("evening-track", DayPart.EVENING, evening + 5000) >
            p.dayPartAffinity("evening-track", DayPart.MORNING, evening + 5000))
    }

    // ---- anti-loop / diversity ----

    @Test fun `anti-loop factor halves per repeat in window`() {
        var p = ListenerProfile()
        val now = 10_000_000L
        assertEquals(1.0, p.antiLoopFactor("x", now), 0.001)
        p = p.record(ListeningEvent(ListenEventType.COMPLETION, "x", timestampMs = now - 30 * 60_000))
        assertEquals(0.5, p.antiLoopFactor("x", now), 0.001)
        p = p.record(ListeningEvent(ListenEventType.COMPLETION, "x", timestampMs = now - 20 * 60_000))
        assertEquals(0.25, p.antiLoopFactor("x", now), 0.01)
    }

    @Test fun `replays outside window stop counting`() {
        var p = ListenerProfile()
        val now = 10_000_000L
        p = p.record(ListeningEvent(ListenEventType.COMPLETION, "x", timestampMs = now - ListenerProfile.ANTI_LOOP_WINDOW_MS - HOUR))
        assertEquals("old repeat expired", 1.0, p.antiLoopFactor("x", now), 0.001)
    }

    @Test fun `repeat concentration detects looping`() {
        var p = ListenerProfile()
        val now = 10_000_000L
        repeat(5) { p = p.record(ListeningEvent(ListenEventType.COMPLETION, "loop", timestampMs = now - (5 - it) * 60_000L)) }
        p = p.record(ListeningEvent(ListenEventType.COMPLETION, "other", timestampMs = now - 30_000))
        val c = p.repeatConcentration(now)
        assertTrue("one track dominates: $c", c > 0.7)
    }

    @Test fun `skip rate uses early skips only`() {
        var p = ListenerProfile()
        val now = 1_000_000L
        p = p.record(ListeningEvent(ListenEventType.SKIP, "t", positionMs = 5_000, durationMs = 200_000, timestampMs = now))
        p = p.record(ListeningEvent(ListenEventType.COMPLETION, "t", timestampMs = now))
        assertEquals(0.5, p.skipRate("t"), 0.01)
    }

    // ---- profile storage compactness ----

    @Test fun `profile serializes compactly`() {
        var p = ListenerProfile()
        val now = 1_000_000L
        repeat(50) { i ->
            p = p.record(ListeningEvent(ListenEventType.COMPLETION, "track$i", artist = "artist${i / 5}", timestampMs = now + i))
        }
        val json = kotlinx.serialization.json.Json.encodeToString(ListenerProfile.serializer(), p)
        println("PROFILE-SIZE 50 tracks: ${json.length}B")
        assertTrue("compact: ${json.length}", json.length < 40 * 1024)
        val back = kotlinx.serialization.json.Json.decodeFromString(ListenerProfile.serializer(), json)
        assertEquals(p.totalEvents, back.totalEvents)
    }

    // ---- track mood classification ----

    @Test fun `high bpm + high energy classifies energetic`() {
        val m = TrackMoodClassifier.classify(features(bpm = 170f, energyDb = -18f, danceability = 0.9f, arousal = 0.85f))
        assertEquals(Mood.ENERGETIC, m.dominant)
        assertTrue("confidence positive", m.confidence > 0.3f)
        assertTrue("weights sum to 1", abs(m.weights.sum() - 1f) < 0.01f)
    }

    @Test fun `slow quiet major classifies relaxed`() {
        val m = TrackMoodClassifier.classify(features(bpm = 70f, energyDb = -45f, arousal = 0.2f, valence = 0.7f, danceability = 0.2f))
        assertEquals(Mood.RELAXED, m.dominant)
    }

    @Test fun `slow minor low valence classifies melancholic`() {
        val m = TrackMoodClassifier.classify(features(bpm = 65f, energyDb = -40f, valence = 0.15f, minor = true, arousal = 0.3f))
        assertTrue("melancholic in top-2: dominant=${m.dominant}",
            m[Mood.MELANCHOLIC] >= m.weights.sortedDescending()[1])
    }

    @Test fun `fast major high valence classifies euphoric`() {
        val m = TrackMoodClassifier.classify(features(bpm = 128f, energyDb = -20f, valence = 0.9f, arousal = 0.8f, danceability = 0.8f))
        assertTrue("euphoric strong: dominant=${m.dominant} w=${m[Mood.EUPHORIC]}",
            m[Mood.EUPHORIC] > 0.2f)
    }

    @Test fun `loud fast low valence tilts aggressive over euphoric`() {
        val m = TrackMoodClassifier.classify(features(bpm = 175f, energyDb = -15f, valence = 0.15f, arousal = 0.9f, danceability = 0.6f, minor = true))
        assertTrue("aggressive beats euphoric: ${m[Mood.AGGRESSIVE]} vs ${m[Mood.EUPHORIC]}",
            m[Mood.AGGRESSIVE] > m[Mood.EUPHORIC])
    }

    @Test fun `sparse slow non-danceable tilts atmospheric`() {
        val m = TrackMoodClassifier.classify(features(bpm = 60f, energyDb = -42f, danceability = 0.05f, arousal = 0.25f, valence = 0.5f, spectralCentroidHz = 1000f, loudnessRange = 10f))
        assertTrue("atmospheric in top-2: dominant=${m.dominant}",
            m[Mood.ATMOSPHERIC] >= m.weights.sortedDescending()[1])
    }

    @Test fun `no features yields low confidence`() {
        val m = TrackMoodClassifier.classify(features(bpm = null, keyConfidence = 0f))
        assertTrue("low confidence without bpm/key: ${m.confidence}", m.confidence < 0.7f)
    }

    // ---- session mood ----

    @Test fun `session inference follows completed tracks`() {
        val energetic = TrackMoodClassifier.classify(features(bpm = 170f, energyDb = -18f, danceability = 0.9f, arousal = 0.85f))
        val recent = listOf(
            Triple(energetic, 1f, 5 * 60_000L),
            Triple(energetic, 0.9f, 10 * 60_000L),
        )
        val s = SessionMoodInference.infer(recent, DayPart.NIGHT)
        assertTrue("energetic dominates despite night prior: ${s.dominant}",
            s[Mood.ENERGETIC] > s[Mood.ATMOSPHERIC])
    }

    @Test fun `skipped tracks contribute nothing`() {
        val energetic = TrackMoodClassifier.classify(features(bpm = 170f, energyDb = -18f, danceability = 0.9f, arousal = 0.85f))
        // completion ratio 0.2 — skipped away
        val s = SessionMoodInference.infer(listOf(Triple(energetic, 0.2f, 60_000L)), DayPart.NIGHT)
        assertEquals("no evidence — night prior dominates", Mood.ATMOSPHERIC, s.dominant)
    }

    @Test fun `time-of-day prior applies with no evidence`() {
        assertEquals(Mood.ENERGETIC, SessionMoodInference.infer(emptyList(), DayPart.MORNING).dominant)
        assertEquals(Mood.ATMOSPHERIC, SessionMoodInference.infer(emptyList(), DayPart.NIGHT).dominant)
    }

    @Test fun `recency weighs recent tracks over older`() {
        val energetic = TrackMoodClassifier.classify(features(bpm = 170f, energyDb = -18f, danceability = 0.9f, arousal = 0.85f))
        val relaxed = TrackMoodClassifier.classify(features(bpm = 70f, energyDb = -45f, arousal = 0.2f, danceability = 0.2f))
        val s = SessionMoodInference.infer(listOf(
            Triple(relaxed, 1f, 90 * 60_000L),  // 90 min ago — weak
            Triple(energetic, 1f, 2 * 60_000L), // 2 min ago — strong
        ), DayPart.DAY)
        assertTrue("recent energetic wins: e=${s[Mood.ENERGETIC]} r=${s[Mood.RELAXED]}",
            s[Mood.ENERGETIC] > s[Mood.RELAXED])
    }

    @Test fun `manual override and reset to auto`() {
        var s = SessionMood()
        assertEquals(MoodMode.AUTO, s.mode)
        val manual = MoodVector.of(Mood.FOCUSED to 1f, confidence = 1f)
        s = s.overrideWith(manual, 1000)
        assertEquals(MoodMode.MANUAL, s.mode)
        assertEquals(Mood.FOCUSED, s.vector.dominant)
        val inferred = MoodVector.of(Mood.RELAXED to 1f, confidence = 0.5f)
        s = s.resetToAuto(inferred, 2000)
        assertEquals(MoodMode.AUTO, s.mode)
        assertEquals(Mood.RELAXED, s.vector.dominant)
    }

    @Test fun `moodMatch ranks similar over dissimilar`() {
        val energetic = TrackMoodClassifier.classify(features(bpm = 170f, energyDb = -18f, danceability = 0.9f, arousal = 0.85f))
        val relaxed = TrackMoodClassifier.classify(features(bpm = 70f, energyDb = -45f, arousal = 0.2f, danceability = 0.2f))
        val session = MoodVector.of(Mood.ENERGETIC to 0.8f, Mood.EUPHORIC to 0.2f, confidence = 0.7f)
        assertTrue(moodMatch(energetic, session) > moodMatch(relaxed, session))
        assertTrue("floor keeps mood a tilt not a gate", moodMatch(relaxed, session) > 0f)
    }
}
