package cord.kasane.music.automix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Transition scheduling math for stage-2 platform players — pure functions, no player types.
 * The Android/Media3 integration derives all timing decisions from these so the geometry is
 * unit-testable without a player.
 *
 * Model: the outgoing track plays in the main player; the incoming track is primed on a
 * standby player. At the fade start both play — the main player is faded down equal-power,
 * the standby up. After the fade the outgoing is inaudible but keeps silent-muting along
 * until its natural EOF: the main player's own advance then enters the incoming item and the
 * handoff seeks it onto the standby's live position. No timeline mutation anywhere.
 */
object AutomixTiming {

    /** Seconds before the fade start when the standby player should begin preparing —
     *  stream resolution for online tracks is a network round-trip and must not be on the
     *  critical path of the fade start. */
    const val PRIME_LEAD_SEC = 6.0

    /** Ramp tick — 50ms gives 20 volume steps per second of fade, inaudible granularity. */
    const val RAMP_TICK_MS = 50L

    data class Schedule(
        /** Seconds into the outgoing track where the fade (and incoming playback) starts. */
        val fadeStartSec: Double,
        /** Seconds into the outgoing track when priming should begin. Never negative. */
        val primeAtSec: Double,
        /** Seconds into the incoming track where standby playback starts. */
        val introStartSec: Double,
        val fadeSec: Double,
        val structureBased: Boolean,
    )

    /**
     * Compute the schedule for a boundary. [outroStartSec]/[introStartSec] come from
     * [AutomixEngine.transitionPoints] (structure-aware or fallback); [outgoingDurationSec]
     * is the player-reported duration. Returns null when the transition is impossible:
     * the outgoing track is too short to fade in, or the computed start already passed.
     */
    fun schedule(outroStartSec: Double, introStartSec: Double, fadeSec: Double,
        outgoingDurationSec: Double): Schedule? {
        if (fadeSec <= 0.0 || outgoingDurationSec <= 0.0) return null
        // A fade longer than the track is meaningless; clamp honestly to half the track.
        val fade = fadeSec.coerceAtMost(outgoingDurationSec / 2.0)
        val start = outroStartSec.coerceIn(0.0, (outgoingDurationSec - 0.5).coerceAtLeast(0.0))
        // A tail shorter than a second has nothing meaningful to fade — the overlap machinery
        // would cost more than the half-second of music it saves.
        if (start >= outgoingDurationSec - 1.0) return null
        return Schedule(
            fadeStartSec = start,
            primeAtSec = (start - PRIME_LEAD_SEC).coerceAtLeast(0.0),
            introStartSec = introStartSec.coerceAtLeast(0.0),
            fadeSec = fade,
            structureBased = true,
        )
    }

    /**
     * Whether the fade window is already consumed at [positionSec] — the classic case being a
     * user scrub into the last seconds. Starting the machinery now would produce a compressed
     * instant-duck that reads as a hard skip, not a mix; the honest degradation is the plain
     * natural end. The 0.8s slack is the smallest remainder that still sounds like a blend
     * rather than a cut. Inside the window the media-clock-driven ramp copes fine.
     */
    fun fadeWindowPassed(positionSec: Double, schedule: Schedule): Boolean =
        positionSec > schedule.fadeStartSec + schedule.fadeSec - 0.8

    /**
     * Equal-power ramp factors at progress t (0..1): outgoing cos, incoming sin — the sum of
     * powers stays constant so the overlap doesn't dip or swell in loudness.
     */
    fun rampFactors(t: Double): Pair<Double, Double> {
        val x = (t.coerceIn(0.0, 1.0)) * (PI / 2.0)
        return cos(x) to sin(x)
    }

    /**
     * The handoff correction: where the main player should seek inside the incoming item when
     * its own EOF advance fires. [standbyPositionMs] is read live at the transition instant —
     * media-clock truth, no wall-clock estimation. A small positive margin covers the seek
     * execution latency so the incoming never replays already-heard audio backwards.
     */
    fun handoffPositionMs(standbyPositionMs: Long, marginMs: Long = 120L): Long =
        (standbyPositionMs + marginMs).coerceAtLeast(0L)

    /**
     * Whether the automix handoff applies to a transition. Only the automatic EOF advance
     * (reason AUTO) during a completed-or-in-progress overlap is a handoff; user-initiated
     * seeks/skips are cancels — the incoming track must start from its true beginning then.
     */
    fun isHandoffTransition(reasonAuto: Boolean, overlapActive: Boolean): Boolean =
        reasonAuto && overlapActive
}
