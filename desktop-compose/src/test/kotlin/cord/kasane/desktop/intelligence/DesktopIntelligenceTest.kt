package cord.kasane.desktop.intelligence

import cord.kasane.music.analysis.AnalysisCache
import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.profile.ListenEventType
import cord.kasane.music.profile.ListeningEvent
import cord.kasane.music.profile.Mood
import cord.kasane.music.profile.MoodMode
import cord.kasane.music.profile.MoodVector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopIntelligenceTest {

    /** Tiny in-memory analysis cache — enough for mood tagging tests. */
    private class MemCache : AnalysisCache {
        val map = mutableMapOf<String, TrackAnalysis>()
        override fun get(trackId: String) = map[trackId]
        override fun put(trackId: String, analysis: TrackAnalysis, bytes: Long) { map[trackId] = analysis }
        override val sizeBytes: Long get() = map.size.toLong()
    }

    private fun make(dir: File, cache: MemCache, hour: Int = 20): DesktopIntelligence =
        DesktopIntelligence(dir, CoroutineScope(Dispatchers.IO), cache,
            now = { 1_000_000L }, hourOfDay = { hour })

    private fun ev(type: ListenEventType, id: String, artist: String = "A", pos: Long = 0, dur: Long = 180_000, at: Long = 1_000_000L) =
        ListeningEvent(type = type, trackId = id, artist = artist, positionMs = pos, durationMs = dur, timestampMs = at)

    @Test
    fun `play then completion aggregates into profile`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val intel = make(dir, MemCache())
        intel.recordEvent(ev(ListenEventType.PLAY, "t1", artist = "Artist1"))
        intel.recordEvent(ev(ListenEventType.COMPLETION, "t1", artist = "Artist1", pos = 180_000))
        val p = intel.profile.value
        assertTrue(p.trackAffinity("t1", 1_000_000L) > 0.5, "completion should build affinity")
        assertTrue(p.artistAffinity("Artist1", 1_000_000L) > 0.5, "artist affinity tracks the track")
        assertEquals(2, p.totalEvents.toInt())
        intel.close()
    }

    @Test
    fun `second play in session becomes a replay`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val intel = make(dir, MemCache())
        intel.recordEvent(ev(ListenEventType.PLAY, "t1"))
        intel.recordEvent(ev(ListenEventType.PLAY, "t1", at = 1_000_100L))
        val stat = intel.profile.value.tracks["t1"]!!
        assertEquals(1, stat.replays, "second play in the same session is a replay")
        intel.close()
    }

    @Test
    fun `early skip is a negative signal, late skip nearly neutral`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val intel = make(dir, MemCache())
        intel.recordEvent(ev(ListenEventType.PLAY, "bad"))
        intel.recordEvent(ev(ListenEventType.SKIP, "bad", pos = 10_000, dur = 200_000)) // 5% — early
        val bad = intel.profile.value.trackAffinity("bad", 1_000_000L)
        intel.recordEvent(ev(ListenEventType.PLAY, "meh"))
        intel.recordEvent(ev(ListenEventType.SKIP, "meh", pos = 170_000, dur = 200_000)) // 85% — late
        val meh = intel.profile.value.trackAffinity("meh", 1_000_000L)
        assertTrue(bad < 0, "early skip pushes affinity negative, got $bad")
        assertTrue(meh > bad, "late skip hurts much less than early skip")
        assertEquals(1.0, intel.profile.value.skipRate("bad"), 0.01)
        intel.close()
    }

    @Test
    fun `persistence round-trips through the file`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val cache = MemCache()
        val first = make(dir, cache)
        first.recordEvent(ev(ListenEventType.COMPLETION, "t9", artist = "Nine", pos = 100_000, dur = 100_000))
        first.persist()
        first.close()
        assertTrue(File(dir, "intelligence.json").isFile)
        val second = make(dir, cache)
        assertTrue(second.profile.value.trackAffinity("t9", 1_000_000L) > 0.0, "profile must survive restart")
        second.close()
    }

    @Test
    fun `mood tagging derives from the analysis cache and memoizes`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val cache = MemCache()
        val intel = make(dir, cache)
        assertNull(intel.moodFor("unknown"), "un-analyzed track has no mood — absent, not neutral")
        cache.map["dance"] = TrackAnalysis(version = 1, durationSec = 200f, bpm = 128f,
            energyDb = -12f, arousal = 0.8f, valence = 0.7f, danceability = 0.9f, keyTonic = 9, keyMinor = false,
            spectralCentroidHz = 3000f, loudnessRange = 6f)
        val mood = intel.moodFor("dance")
        assertNotNull(mood)
        assertTrue(mood[Mood.ENERGETIC] + mood[Mood.EUPHORIC] > 0.4f,
            "fast loud major dance track must read energetic/euphoric, got ${mood.weights}")
        intel.persist(); intel.close()
        val intel2 = make(dir, cache)
        assertNotNull(intel2.moodFor("dance"), "memoized mood must survive restart")
        intel2.close()
    }

    @Test
    fun `session mood follows completions and manual override wins until reset`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val cache = MemCache()
        cache.map["calm"] = TrackAnalysis(version = 1, durationSec = 200f, bpm = 70f,
            energyDb = -30f, arousal = 0.2f, valence = 0.5f, danceability = 0.1f, keyTonic = 0, keyMinor = false)
        val intel = make(dir, cache)
        intel.recordEvent(ev(ListenEventType.PLAY, "calm"))
        intel.recordEvent(ev(ListenEventType.COMPLETION, "calm", pos = 200_000, dur = 200_000))
        val auto = intel.sessionMood.value
        assertEquals(MoodMode.AUTO, auto.mode)
        assertTrue(auto.vector[Mood.RELAXED] + auto.vector[Mood.ATMOSPHERIC] > 0.3f,
            "completing a calm track should tilt the session relaxed/atmospheric, got ${auto.vector.weights}")
        val pick = MoodVector.of(Mood.ENERGETIC to 1f, confidence = 1f)
        intel.overrideMood(pick)
        assertEquals(MoodMode.MANUAL, intel.sessionMood.value.mode)
        intel.recordEvent(ev(ListenEventType.COMPLETION, "calm", pos = 200_000, dur = 200_000))
        assertEquals(MoodMode.MANUAL, intel.sessionMood.value.mode)
        assertEquals(1f, intel.sessionMood.value.vector[Mood.ENERGETIC])
        intel.resetMoodToAuto()
        assertEquals(MoodMode.AUTO, intel.sessionMood.value.mode)
        assertTrue(intel.sessionMood.value.vector[Mood.ENERGETIC] < 0.5f, "auto inference replaces the manual pick")
        intel.close()
    }

    @Test
    fun `skip contributes nothing to session mood`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val cache = MemCache()
        cache.map["x"] = TrackAnalysis(version = 1, durationSec = 200f, bpm = 140f, energyDb = -10f,
            arousal = 0.9f, valence = 0.9f, danceability = 0.9f)
        val intel = make(dir, cache)
        val before = intel.sessionMood.value.vector
        intel.recordEvent(ev(ListenEventType.PLAY, "x"))
        intel.recordEvent(ev(ListenEventType.SKIP, "x", pos = 5_000, dur = 200_000))
        val after = intel.sessionMood.value.vector
        assertEquals(before.weights, after.weights, "fled tracks must not shape the session mood")
        intel.close()
    }
}
