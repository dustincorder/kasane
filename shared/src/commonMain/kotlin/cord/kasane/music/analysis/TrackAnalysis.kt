package cord.kasane.music.analysis

import kotlinx.serialization.Serializable

/** One labelled energy segment of the composition structure. */
@Serializable
data class Segment(
    val startSec: Float,
    val endSec: Float,
    /** SILENCE/LOW/MID/HIGH energy class. */
    val kind: Int,
    /** LBL_INTRO/LBL_BODY/LBL_OUTRO/LBL_SILENCE — positional role. */
    val label: Int,
) {
    companion object {
        const val SILENCE = 0
        const val LOW = 1
        const val MID = 2
        const val HIGH = 3
        const val LBL_INTRO = 0
        const val LBL_BODY = 1
        const val LBL_OUTRO = 2
        const val LBL_SILENCE = 3
    }
}

/**
 * Compact per-track analysis snapshot — target ≤10KB serialized (typically far less:
 * a handful of scalars plus a few dozen structure segments). [version] is the algorithm
 * version: cache entries keyed with it, a bump invalidates everything older.
 */
@Serializable
data class TrackAnalysis(
    val version: Int,
    val durationSec: Float = 0f,
    /** Null when no confident rhythm — never a guess. */
    val bpm: Float? = null,
    /** Offset of the first confident beat in seconds; -1 when no grid. */
    val beatPhaseSec: Float = -1f,
    /** Pitch class 0..11 (C..B) or -1 when chroma too weak. */
    val keyTonic: Int = -1,
    val keyMinor: Boolean = false,
    /** 0..1 — margin between best and runner-up Krumhansl correlation. */
    val keyConfidence: Float = 0f,
    /** Simplified BS.1770 integrated loudness (no K-weighting — constant documented bias). */
    val lufsI: Float = -70f,
    /** Loudness range, p95−p10 of gated block loudness. */
    val loudnessRange: Float = 0f,
    val energyDb: Float = -100f,
    /** Mean spectral centroid Hz — the brightness measure; low values are dark/veiled texture. */
    val spectralCentroidHz: Float = 0f,
    /** 0..1 beat-strength × tempo regularity. */
    val danceability: Float = 0f,
    /** 0..1 rough spectral/mode proxy — low confidence by design. */
    val valence: Float = 0f,
    val arousal: Float = 0f,
    val moodConfidence: Float = 0f,
    val structure: List<Segment> = emptyList(),
    val peakDb: Float = -100f,
) {
    val keyName: String get() = if (keyTonic < 0) "" else
        listOf("C","C#","D","D#","E","F","F#","G","G#","A","A#","B")[keyTonic] + if (keyMinor) " minor" else " major"

    companion object {
        /** Bump on any algorithm change — cache invalidates by key prefix. */
        const val ALGO_VERSION = 2
    }
}
