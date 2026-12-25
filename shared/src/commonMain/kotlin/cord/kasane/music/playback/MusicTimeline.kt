package cord.kasane.music.playback

import cord.kasane.music.automix.TransitionPoints
import kotlinx.serialization.Serializable

@Serializable
data class SkipInterval(val startSec: Double, val endSec: Double)

/** Original-media coordinates throughout: lyrics, seek and Automix share the same clock. */
object MusicTimeline {
    fun normalized(intervals: List<SkipInterval>, duration: Double): List<SkipInterval> {
        if (!duration.isFinite() || duration <= 0) return emptyList()
        val out = mutableListOf<SkipInterval>()
        for (s in intervals.filter { it.startSec.isFinite() && it.endSec.isFinite() && it.startSec >= 0 && it.endSec > it.startSec }
            .map { SkipInterval(it.startSec.coerceAtMost(duration), it.endSec.coerceAtMost(duration)) }
            .filter { it.endSec - it.startSec >= 0.3 }.sortedBy { it.startSec }) {
            val prev = out.lastOrNull()
            if (prev != null && s.startSec <= prev.endSec + 0.1) out[out.lastIndex] = prev.copy(endSec = maxOf(prev.endSec, s.endSec))
            else out += s
        }
        // Never automatically skip an entire file based on broken/community data.
        return out.takeUnless { it.sumOf { s -> s.endSec - s.startSec } >= duration - 0.5 }.orEmpty()
    }

    /** Returns the normalized interval containing [position] (excluding the final 80 ms tail), or null. */
    fun activeInterval(position: Double, duration: Double, intervals: List<SkipInterval>): SkipInterval? =
        normalized(intervals, duration).firstOrNull { position >= it.startSec && position < it.endSec - 0.08 }

    fun skipTarget(position: Double, duration: Double, intervals: List<SkipInterval>): Double? =
        activeInterval(position, duration, intervals)?.endSec

    /** Boundary margin for video-content tracks: music videos routinely open with non-musical
     *  skits/logos and close with end cards — regions a mix must never land in. 8s covers the
     *  common intro/outro cases; measured music structure (SponsorBlock, silence, energy) still
     *  refines within the remainder. Heuristic, documented in KNOWN_ISSUES. */
    const val VIDEO_MARGIN_SEC = 8.0

    /** Synthetic skip intervals pushing Automix cues out of a video track's first and last seconds.
     *  Empty when the track is too short for margins to leave a usable middle. */
    fun videoMargins(duration: Double, marginSec: Double = VIDEO_MARGIN_SEC): List<SkipInterval> {
        if (!duration.isFinite() || duration <= marginSec * 2 + 12.0) return emptyList()
        return listOf(SkipInterval(0.0, marginSec), SkipInterval(duration - marginSec, duration))
    }

    /** Keep the ENTIRE overlap inside a contiguous musical region on both sides. */
    fun constrain(points: TransitionPoints, outDuration: Double, inDuration: Double,
        outgoing: List<SkipInterval>, incoming: List<SkipInterval>): TransitionPoints? {
        fun regions(duration: Double, skip: List<SkipInterval>): List<SkipInterval> {
            var at = 0.0
            val result = mutableListOf<SkipInterval>()
            for (s in normalized(skip, duration)) { if (s.startSec > at) result += SkipInterval(at, s.startSec); at = s.endSec }
            if (at < duration) result += SkipInterval(at, duration)
            return result
        }
        if (outDuration <= 0) return points
        val out = regions(outDuration, outgoing).lastOrNull { it.endSec - it.startSec >= points.fadeSec + 0.2 } ?: return null
        if (inDuration <= 0) return points.copy(outroStartSec = points.outroStartSec.coerceIn(out.startSec, out.endSec - points.fadeSec - 0.1))
        val incomingSpan = points.fadeSec * 1.06 // maximum supported tempo-sync speed
        val inc = regions(inDuration, incoming).firstOrNull { it.endSec - it.startSec >= incomingSpan + 0.2 } ?: return null
        return points.copy(outroStartSec = points.outroStartSec.coerceIn(out.startSec, out.endSec - points.fadeSec - 0.1),
            introStartSec = points.introStartSec.coerceIn(inc.startSec, inc.endSec - incomingSpan - 0.1))
    }
}

/** Conservative near-digital-silence detector, independent of relative structure/voice hints. */
class SilenceIntervals(private val sampleRate: Int) {
    private val windows = mutableListOf<SkipInterval>()
    private var samples = 0L
    private var count = 0
    private var peak = 0f
    private var start: Double? = null
    private val window = (sampleRate / 100).coerceAtLeast(1) // 10ms, max amplitude protects quiet transients
    fun sample(value: Float) {
        peak = maxOf(peak, kotlin.math.abs(value))
        samples++; count++
        if (count < window) return
        val end = samples.toDouble() / sampleRate
        if (peak <= 0.001f) { if (start == null) start = (samples - count).toDouble() / sampleRate }
        else { finish(end - count.toDouble() / sampleRate); start = null }
        peak = 0f; count = 0
    }
    private fun finish(end: Double) {
        val from = start ?: return
        if (end - from >= 0.8) windows += SkipInterval(if (from <= 0.01) 0.0 else from + 0.1, (end - 0.1).coerceAtLeast(from))
    }
    fun result(): List<SkipInterval> {
        val copy = windows.toMutableList()
        val from = start
        val end = samples.toDouble() / sampleRate
        if (from != null && end - from >= 0.8) copy += SkipInterval(if (from <= 0.01) 0.0 else from + 0.1, end)
        return copy
    }
}

/**
 * Per-track guard ensuring an auto-skip interval triggers at most once per pass.
 * Without this, audio output latency (e.g. Bluetooth A2DP 150–300 ms) or keyframe seek
 * rounding can report a post-seek position slightly below `endSec`, re-entering the same
 * short interval and causing a tight infinite seek loop.
 */
class AutoSkipGuard {
    private var trackId: String? = null
    private val skipped = mutableSetOf<SkipInterval>()

    fun reset(trackId: String? = null) {
        this.trackId = trackId
        skipped.clear()
    }

    /** Manual user seek: re-arm intervals strictly ahead of the seek destination, while keeping
     *  any interval the user intentionally scrubbed into suppressed so playback does not fight them. */
    fun onUserSeek(positionSec: Double) {
        skipped.removeAll { it.startSec > positionSec + 1.0 }
    }

    fun target(
        trackId: String,
        positionSec: Double,
        durationSec: Double,
        intervals: List<SkipInterval>,
    ): Double? {
        if (trackId != this.trackId) reset(trackId)
        val interval = MusicTimeline.activeInterval(positionSec, durationSec, intervals) ?: return null
        if (!skipped.add(interval)) return null
        return interval.endSec
    }
}
