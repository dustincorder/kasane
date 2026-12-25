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
 * A local beat grid over one steady-tempo region — never whole-track by default: tempo is
 * measured where it lives. Beats are arithmetic (phase + k*period), not stored one by one;
 * [downbeatPhase] marks which beat ordinal inside each 4-beat bar is the downbeat, so
 * phrase boundaries (4/8-bar) derive without storage. (Grid design informed by the Sona
 * reference study — docs/research notes; implementation ours.)
 */
@Serializable
data class BeatSection(
    val startSec: Float,
    val endSec: Float,
    val bpm: Float,
    /** Time of the first beat of the grid in seconds (absolute, not section-relative). */
    val phaseSec: Float,
    val confidence: Float,
    /** Beat ordinal within a 4-beat bar counted from phaseSec that is the downbeat, 0..3. */
    val downbeatPhase: Int = 0,
) {
    /** Nearest beat time at or after [positionSec], or null when outside the grid. */
    fun beatAtOrAfter(positionSec: Float): Float? {
        if (bpm <= 0f) return null
        val period = 60f / bpm
        if (positionSec > endSec + period) return null
        val k = kotlin.math.ceil(((positionSec - phaseSec) / period).toDouble()).toInt().coerceAtLeast(0)
        val t = phaseSec + k * period
        return if (t <= endSec + period * 0.5f) t else null
    }

    /** 4/8-bar phrase boundary times at or after [positionSec] within [windowSec]. */
    fun snapCandidates(positionSec: Float, windowSec: Float): List<Pair<Float, Int>> {
        if (bpm <= 0f) return emptyList()
        val period = 60f / bpm
        val out = mutableListOf<Pair<Float, Int>>() // (time, priority 0=phrase 1=downbeat 2=beat)
        var k = kotlin.math.floor(((positionSec - phaseSec) / period).toDouble()).toInt().coerceAtLeast(0)
        while (true) {
            val t = phaseSec + k * period
            if (t > positionSec + windowSec) break
            if (t >= positionSec - period * 0.5f && t <= endSec + period * 0.5f) {
                val barPos = ((k % 4) + 4) % 4
                val isDown = barPos == downbeatPhase % 4
                val isPhrase = isDown && (((k / 4) % 4) + 4) % 4 == 0 // every 4th bar ≈ 16 beats
                out += t to if (isPhrase) 0 else if (isDown) 1 else 2
            }
            k++
        }
        return out
    }
}

/**
 * Heuristic vocal-activity region — mid-band energy stability, NOT source separation.
 * [score] is a 0..1 hint strength; unsampled time is unknown, not silence. Low confidence
 * by design (documented): dense instrumental midrange can imitate voice.
 */
@Serializable
data class VocalSection(
    val startSec: Float,
    val endSec: Float,
    val score: Float,
)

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
    /** 0..1 — margin between best and runner-up Temperley correlation. */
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
    /** Local tempo grids — empty when no confident rhythm anywhere. */
    val beatSections: List<BeatSection> = emptyList(),
    /** Heuristic vocal-activity regions — empty when nothing voice-like measured. */
    val vocalSections: List<VocalSection> = emptyList(),
    /** Global tuning deviation in cents (−50..+50) folded into the chroma, 0 when on pitch
     *  or immeasurable. Key correlation is pre-compensated for it. */
    val tuningCents: Float = 0f,
    val silence: List<cord.kasane.music.playback.SkipInterval> = emptyList(),
) {
    /** Vocal-activity coverage of [startSec..endSec]: 0..1 mean hint strength, null when
     *  nothing measured in range — unknown is absent, not zero. */
    fun vocalRisk(startSec: Float, endSec: Float): Float? {
        if (endSec <= startSec) return null
        var acc = 0.0; var covered = 0.0
        for (vs in vocalSections) {
            val a = maxOf(startSec, vs.startSec); val b = minOf(endSec, vs.endSec)
            if (b > a) { acc += (b - a) * vs.score; covered += (b - a) }
        }
        if (vocalSections.isEmpty()) return null // never measured — unknown is absent, not silence
        val span = endSec - startSec
        // regions the heuristic scanned without finding voice are evidence of absence —
        // weak (hints, not separation), but honestly zero-ish rather than "unknown"
        return (acc / span).toFloat().coerceIn(0f, 1f)
    }

    /** Local tempo at [positionSec]: the confident grid containing it, else the nearest
     *  confident one within 15s, else the whole-track estimate. */
    fun localBpm(positionSec: Float): Float? {
        var inside: BeatSection? = null
        var near: BeatSection? = null; var nearDist = Float.MAX_VALUE
        for (s in beatSections) {
            if (s.confidence < 0.45f || !s.bpm.isFinite() || s.bpm <= 0f) continue
            if (positionSec in s.startSec..s.endSec) {
                if (inside == null || s.confidence > inside.confidence) inside = s
            } else {
                val d = minOf(kotlin.math.abs(positionSec - s.startSec), kotlin.math.abs(positionSec - s.endSec))
                if (d < nearDist && d <= 15f && s.confidence >= 0.6f) { nearDist = d; near = s }
            }
        }
        return inside?.bpm ?: near?.bpm ?: bpm
    }

    /** Best beat grid covering [positionSec] for snapping. */
    fun beatSectionAt(positionSec: Float): BeatSection? =
        beatSections.filter { it.confidence >= 0.45f && it.bpm.isFinite() && it.bpm > 0f &&
            positionSec >= it.startSec - 2f && positionSec <= it.endSec + 2f }
            .maxByOrNull { it.confidence }

    /**
     * Local normalized energy (0..1) around [positionSec], blending the structural segment
     * class (LOW/MID/HIGH/SILENCE) with whole-track loudness so outro→intro comparisons
     * distinguish quiet endings/intros from loud walls even when overall RMS matches.
     */
    fun localEnergyNorm(positionSec: Float): Double? {
        val globalNorm = if (energyDb > -65f) ((energyDb + 35.0) / 30.0).coerceIn(0.0, 1.0) else null
        val covering = structure.firstOrNull { positionSec >= it.startSec && positionSec < it.endSec }
            ?: structure.lastOrNull { positionSec in it.startSec..it.endSec }
        val seg = if (covering != null && covering.kind != Segment.SILENCE) {
            covering
        } else {
            structure.filter { it.kind != Segment.SILENCE }
                .minByOrNull { s ->
                    when {
                        positionSec < s.startSec -> s.startSec - positionSec
                        positionSec > s.endSec -> positionSec - s.endSec
                        else -> 0f
                    }
                }?.takeIf { s ->
                    val dist = if (positionSec < s.startSec) s.startSec - positionSec
                        else if (positionSec > s.endSec) positionSec - s.endSec else 0f
                    dist <= 6f
                } ?: covering
        }
        val segNorm = when (seg?.kind) {
            Segment.LOW -> 0.25
            Segment.MID -> 0.58
            Segment.HIGH -> 0.90
            Segment.SILENCE -> 0.10
            else -> null
        }
        return when {
            segNorm != null && globalNorm != null -> (0.55 * segNorm + 0.45 * globalNorm).coerceIn(0.0, 1.0)
            globalNorm != null -> globalNorm
            else -> null
        }
    }
    val keyName: String get() = if (keyTonic < 0) "" else
        listOf("C","C#","D","D#","E","F","F#","G","G#","A","A#","B")[keyTonic] + if (keyMinor) " minor" else " major"

    companion object {
        /** Bump on any algorithm change — cache invalidates by key prefix. */
        const val ALGO_VERSION = 6
    }
}
