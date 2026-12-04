package cord.kasane.music.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BoundarySilenceTest {
    private fun windows(vararg parts: Pair<Double, Int>): List<Double> =
        parts.flatMap { (db, n) -> List(n) { db } }

    @Test fun silentIntroBeforeLoudMusicIsDetected() {
        // 2 s below the floor, then a loud track.
        val w = windows(-60.0 to 40, -10.0 to 200)
        assertEquals(2000L, BoundarySilence.introMs(w))
    }

    @Test fun musicFromTheFirstWindowReportsNothing() {
        assertNull(BoundarySilence.introMs(windows(-10.0 to 100)))
        assertNull(BoundarySilence.introMs(emptyList()))
    }

    @Test fun aShortQuietLeadInIsNotAnIntro() {
        // 300 ms of quiet air — below the minimum and must not shift lyrics.
        assertNull(BoundarySilence.introMs(windows(-60.0 to 6, -10.0 to 200)))
    }

    @Test fun aLoneBlipInsideSilenceIsNotTheIntroEnd() {
        // One loud window then silence again: not sustained content.
        assertNull(BoundarySilence.introMs(windows(-60.0 to 40, -10.0 to 1, -60.0 to 60, -10.0 to 100)))
    }

    @Test fun anIntroLongerThanTheCapIsRejected() {
        assertNull(BoundarySilence.introMs(windows(-60.0 to 2401, -10.0 to 200)))
    }

    @Test fun fullySilentTrackReportsNothing() {
        assertNull(BoundarySilence.introMs(windows(-60.0 to 500)))
    }

    @Test fun quietAmbientIntroStillCountsWhenItEndsAtLoudContent() {
        // -50 dB ambient bed under the -45 dB floor: still a silent intro for lyrics.
        assertEquals(1500L, BoundarySilence.introMs(windows(-50.0 to 30, -12.0 to 200)))
    }

    @Test fun startSilenceIntervalOnlyCountsWhenItStartsAtZero() {
        assertEquals(2400L, BoundarySilence.introFromStartSilence(0.0, 2.4))
        assertNull(BoundarySilence.introFromStartSilence(1.0, 3.0))
        assertNull(BoundarySilence.introFromStartSilence(0.0, 0.3))
        assertNull(BoundarySilence.introFromStartSilence(0.0, 200.0))
    }

    @Test fun dbfsMappingIsSanityChecked() {
        assertEquals(0.0, BoundarySilence.dbfs(32768.0), 0.01)
        assertEquals(-20.0, BoundarySilence.dbfs(3276.8), 0.1)
    }
}
