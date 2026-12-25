package cord.kasane.music.playback

import cord.kasane.music.automix.TransitionPoints
import kotlin.test.*

class MusicTimelineTest {
    @Test fun `scene intervals merge and skip in original media coordinates`() {
        val scene = listOf(SkipInterval(0.0, 10.0), SkipInterval(9.0, 15.0), SkipInterval(90.0, 100.0))
        assertEquals(15.0, MusicTimeline.skipTarget(0.0, 100.0, scene))
        assertEquals(100.0, MusicTimeline.skipTarget(95.0, 100.0, scene))
        assertNull(MusicTimeline.skipTarget(20.0, 100.0, scene))
        assertNull(MusicTimeline.skipTarget(0.0, 100.0, listOf(SkipInterval(0.0, 100.0))))
        assertTrue(MusicTimeline.normalized(listOf(SkipInterval(Double.NaN, 10.0)), 100.0).isEmpty())
    }
    @Test fun `overlap avoids both video outro and incoming spoken intro`() {
        val p = TransitionPoints(92.0, 0.0, 8.0, false, "test")
        val safe = assertNotNull(MusicTimeline.constrain(p, 100.0, 100.0,
            listOf(SkipInterval(85.0, 100.0)), listOf(SkipInterval(0.0, 12.0))))
        assertTrue(safe.outroStartSec + safe.fadeSec < 85.0)
        assertEquals(12.0, safe.introStartSec)
        assertNull(MusicTimeline.constrain(p, 10.0, 10.0,
            listOf(SkipInterval(2.0, 9.0)), emptyList()))
    }
    @Test fun `absolute silence detector protects low level music and leaves edges`() {
        val detector = SilenceIntervals(1000)
        repeat(1500) { detector.sample(0f) }
        repeat(2000) { detector.sample(0.004f) } // -48dB is quiet music, not silence
        repeat(2000) { detector.sample(0f) }
        repeat(1000) { detector.sample(0.1f) }
        repeat(1000) { detector.sample(0f) }
        val intervals = detector.result()
        assertEquals(3, intervals.size)
        assertEquals(0.0, intervals[0].startSec)
        assertEquals(1.4, intervals[0].endSec, 0.02)
        assertTrue(intervals[1].startSec >= 3.5)
        assertEquals(intervals, detector.result(), "reading results is idempotent")
    }

    @Test fun `video margins keep cues out of clip intro and end card`() {
        val margins = MusicTimeline.videoMargins(240.0)
        assertEquals(listOf(SkipInterval(0.0, 8.0), SkipInterval(232.0, 240.0)), margins)
        // too short for margins to leave a usable middle — no synthetic skipping at all
        assertTrue(MusicTimeline.videoMargins(20.0).isEmpty())
        // margin integration: outro fade must end before the end card, intro must start past the skit
        val p = TransitionPoints(230.0, 2.0, 6.0, false, "test")
        val safe = assertNotNull(MusicTimeline.constrain(p, 240.0, 240.0, margins, margins))
        assertTrue(safe.outroStartSec + safe.fadeSec <= 232.0 + 0.01, "outro fade inside music: ${safe.outroStartSec}")
        assertTrue(safe.introStartSec >= 8.0 - 0.01, "intro past the skit: ${safe.introStartSec}")
    }

    @Test fun `auto skip guard suppresses repeated triggers when post seek position undershoots`() {
        val guard = AutoSkipGuard()
        val intervals = listOf(SkipInterval(43.598, 44.03))
        assertEquals(44.03, guard.target("HfpR4tAmI7E", 43.65, 213.0, intervals))
        // Simulate Bluetooth A2DP latency reporting time-pos slightly below endSec after seek(44.03).
        assertNull(guard.target("HfpR4tAmI7E", 43.78, 213.0, intervals))
        assertNull(guard.target("HfpR4tAmI7E", 43.82, 213.0, intervals))
        assertNull(guard.target("HfpR4tAmI7E", 43.90, 213.0, intervals))
        // Scrubbing intentionally into the skipped interval must not re-arm it.
        guard.onUserSeek(43.70)
        assertNull(guard.target("HfpR4tAmI7E", 43.75, 213.0, intervals))
        // Rewinding well before the interval re-arms it for one more pass.
        guard.onUserSeek(10.0)
        assertEquals(44.03, guard.target("HfpR4tAmI7E", 43.65, 213.0, intervals))
        // Switching tracks resets the guard cleanly.
        assertEquals(44.03, guard.target("other-track", 43.65, 213.0, intervals))
    }
}
