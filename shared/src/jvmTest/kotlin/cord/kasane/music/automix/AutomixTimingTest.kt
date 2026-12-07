package cord.kasane.music.automix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.math.sqrt

class AutomixTimingTest {

    @Test fun `schedule primes ahead of the fade and never negative`() {
        val s = AutomixTiming.schedule(outroStartSec = 100.0, introStartSec = 2.0, fadeSec = 8.0, outgoingDurationSec = 200.0)!!
        assertEquals(100.0, s.fadeStartSec)
        assertEquals(94.0, s.primeAtSec)
        assertEquals(2.0, s.introStartSec)
        val early = AutomixTiming.schedule(3.0, 0.0, 8.0, 200.0)!!
        assertEquals(0.0, early.primeAtSec, "prime never negative even when the fade is near the top")
    }

    @Test fun `schedule rejects degenerate geometry honestly`() {
        assertNull(AutomixTiming.schedule(0.0, 0.0, 0.0, 200.0), "zero fade")
        assertNull(AutomixTiming.schedule(0.0, 0.0, 8.0, 0.0), "zero duration")
        assertNull(AutomixTiming.schedule(199.9, 0.0, 8.0, 200.0), "no audible tail left")
    }

    @Test fun `schedule clamps overlong fades to half the track`() {
        val s = AutomixTiming.schedule(10.0, 0.0, 30.0, 20.0)!!
        assertEquals(10.0, s.fadeSec, "fade clamped to half of a 20s track")
    }

    @Test fun `ramp is equal-power and endpoints exact`() {
        val (o0, i0) = AutomixTiming.rampFactors(0.0)
        assertEquals(1.0, o0, 1e-9); assertEquals(0.0, i0, 1e-9)
        val (o1, i1) = AutomixTiming.rampFactors(1.0)
        assertEquals(0.0, o1, 1e-9); assertEquals(1.0, i1, 1e-9)
        val (om, im) = AutomixTiming.rampFactors(0.5)
        assertEquals(sqrt(0.5), om, 1e-6); assertEquals(sqrt(0.5), im, 1e-6)
        // constant power across the sweep
        for (k in 1..9) {
            val (o, i) = AutomixTiming.rampFactors(k / 10.0)
            assertEquals(1.0, o * o + i * i, 1e-9, "power constant at t=${k / 10.0}")
        }
    }

    @Test fun `handoff position is live standby clock plus margin`() {
        assertEquals(12120L, AutomixTiming.handoffPositionMs(12000L))
        assertEquals(120L, AutomixTiming.handoffPositionMs(0L))
    }

    @Test fun `only automatic EOF advances during overlap are handoffs`() {
        assertTrue(AutomixTiming.isHandoffTransition(reasonAuto = true, overlapActive = true))
        assertFalse(AutomixTiming.isHandoffTransition(reasonAuto = false, overlapActive = true), "manual skip cancels")
        assertFalse(AutomixTiming.isHandoffTransition(reasonAuto = true, overlapActive = false), "no overlap, plain advance")
    }

    @Test fun `fade window passed only near its end`() {
        val schedule = AutomixTiming.schedule(outroStartSec = 100.0, introStartSec = 0.0,
            fadeSec = 6.0, outgoingDurationSec = 120.0)!!
        // Well before the window: planning is meaningful.
        assertFalse(AutomixTiming.fadeWindowPassed(50.0, schedule))
        // Inside the window but with blend time left: the media-clock ramp copes.
        assertFalse(AutomixTiming.fadeWindowPassed(103.0, schedule))
        // The last 0.8s of the window: a compressed duck reads as a hard skip — plain end.
        assertTrue(AutomixTiming.fadeWindowPassed(105.5, schedule))
        assertTrue(AutomixTiming.fadeWindowPassed(110.0, schedule))
    }
}
