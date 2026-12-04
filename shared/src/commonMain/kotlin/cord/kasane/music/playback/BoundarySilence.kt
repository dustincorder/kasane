package cord.kasane.music.playback

/**
 * Leading-silence analysis at track boundaries, shared by both engines: the desktop taps mpv's
 * `silencedetect` filter metadata, Android taps decoded PCM through `TeeAudioProcessor`. The
 * detected intro is applied as a lyrics-timeline offset (music videos open with muted intros);
 * playback itself is never trimmed.
 */
object BoundarySilence {
    const val WINDOW_MS = 50L
    const val FLOOR_DB = -45.0
    const val MIN_INTRO_MS = 800L
    const val MAX_INTRO_MS = 120_000L
    /** Windows analyzed before giving up — a longer scan would never land before the first line. */
    const val SCAN_MS = 150_000L

    /** dBFS of an RMS amplitude against a full-scale 16-bit sample. */
    fun dbfs(rms: Double): Double = 20.0 * kotlin.math.log10(rms / 32768.0)

    /**
     * Leading-silence duration (ms) from per-window levels in dBFS, or null when there is no
     * confident silent intro: the silent prefix must be at least [minIntroMs], end before
     * [maxIntroMs], and be followed by sustained content above the floor — a lone blip inside a
     * silent stretch is not the start of the music.
     */
    fun introMs(windowDb: List<Double>, windowMs: Long = WINDOW_MS, floorDb: Double = FLOOR_DB,
        minIntroMs: Long = MIN_INTRO_MS, maxIntroMs: Long = MAX_INTRO_MS): Long? {
        val first = windowDb.indexOfFirst { it > floorDb }
        if (first <= 0) return null
        val ms = first * windowMs
        if (ms < minIntroMs || ms > maxIntroMs) return null
        val tail = windowDb.drop(first).take((1_000 / windowMs).toInt().coerceAtLeast(1))
        if (tail.isEmpty() || tail.count { it > floorDb } * 2 < tail.size) return null
        return ms
    }

    /**
     * Leading-silence duration from a reported silence interval (ffmpeg `silencedetect`
     * semantics): it counts as an intro only when it starts at ~0 — mid-track silences never
     * produce a lyrics offset.
     */
    fun introFromStartSilence(silenceStartSec: Double, silenceEndSec: Double,
        minIntroMs: Long = MIN_INTRO_MS, maxIntroMs: Long = MAX_INTRO_MS): Long? {
        if (silenceStartSec > 0.25) return null
        val ms = ((silenceEndSec - silenceStartSec.coerceAtLeast(0.0)) * 1000).toLong()
        return ms.takeIf { it in minIntroMs..maxIntroMs }
    }
}
