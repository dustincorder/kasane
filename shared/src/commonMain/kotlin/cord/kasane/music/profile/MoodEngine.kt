package cord.kasane.music.profile

import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.neural.NeuralFeatures
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/** The 7 spec categories. Order is stable — serialization stores weights as a list. */
@Serializable
enum class Mood { ENERGETIC, RELAXED, MELANCHOLIC, EUPHORIC, AGGRESSIVE, ATMOSPHERIC, FOCUSED }

/**
 * Mixed-state mood vector: weights over the 7 categories, normalized to sum 1.
 * A track is never one label — [dominant] is a display convenience only.
 */
@Serializable
data class MoodVector(
    val weights: List<Float>,
    /** 0..1 — how much the input features supported any classification at all.
     *  Low confidence means "we don't know", not "everything is equal". */
    val confidence: Float,
) {
    init { require(weights.size == Mood.entries.size) }

    val dominant: Mood get() = Mood.entries[weights.indices.maxByOrNull { weights[it] } ?: 0]

    operator fun get(mood: Mood): Float = weights[mood.ordinal]

    /** Cosine-ish affinity between two vectors — for mood-aware candidate filtering.
     *  Simple dot product of normalized weight vectors, 0..1. */
    infix fun affinityTo(other: MoodVector): Float {
        var dot = 0f; var na = 0f; var nb = 0f
        for (i in weights.indices) {
            dot += weights[i] * other.weights[i]
            na += weights[i] * weights[i]; nb += other.weights[i] * other.weights[i]
        }
        if (na <= 0f || nb <= 0f) return 0f
        return dot / (kotlin.math.sqrt(na) * kotlin.math.sqrt(nb))
    }

    companion object {
        fun uniform(confidence: Float = 0f) =
            MoodVector(List(Mood.entries.size) { 1f / Mood.entries.size }, confidence)

        fun of(vararg pairs: Pair<Mood, Float>, confidence: Float): MoodVector {
            val w = MutableList(Mood.entries.size) { 0f }
            pairs.forEach { (m, v) -> w[m.ordinal] = v }
            val sum = w.sum()
            return MoodVector(if (sum > 0) w.map { it / sum } else uniform().weights, confidence)
        }
    }
}

/**
 * Mood Engine — track side: classifies the musical mood of a TRACK from stage-(a) audio
 * features. Pure heuristics over BPM/energy/valence/arousal/key-mode/structure — honestly
 * documented limits:
 *
 *  - valence/arousal in TrackAnalysis are themselves rough spectral proxies (confidence 0.3
 *    by design); mood inherits that uncertainty — never trust a single-signal classification
 *  - minor mode pushes melancholic, major pushes euphoric — a gross simplification of harmony,
 *    but consistent with the valence literature and weighted LOW (0.15-0.25 of the mix)
 *  - aggressive has no direct spectral signature in our feature set (no distortion/noisiness
 *    measure yet); high energy + high BPM + low valence is the proxy — it misfires on intense
 *    but positive dance music, hence the valence subtraction term
 *  - atmospheric relies on low danceability + low energy variance — without a proper texture
 *    analysis it also fires on sparse acoustic music; acceptable at MVP confidence
 *  - focused ≈ mid-tempo, mid-energy, low valence extremes — instrumental concentration music;
 *    the weakest category, kept low-confidence until embeddings exist
 */
object TrackMoodClassifier {
    const val MOOD_ALGO_VERSION = 3

    fun classify(a: TrackAnalysis): MoodVector = classify(a, null)

    fun classify(a: TrackAnalysis, neural: NeuralFeatures?): MoodVector {
        val bpm = a.bpm?.toDouble()
        // normalized feature helpers, all 0..1 — calibrated to mastered-music -35..-5 dBFS span
        val energy = ((a.energyDb + 35f) / 30f).coerceIn(0f, 1f)
        // NB: newline-leading dots bind to the literal, not the division — keep one expression
        val tempoNorm = (((bpm?.toFloat() ?: 100f) - 60f) / 140f).coerceIn(0f, 1f) // 60..200 BPM span
        // DEAM uses a 1..9 scale. Blend meaningfully when valid neural scores exist.
        fun blend(dsp: Float, deam: Float?, weight: Float = 0.45f): Float {
            val base = dsp.coerceIn(0f, 1f)
            return if (deam != null && deam in 1f..9f) (1f - weight) * base + weight * ((deam - 1f) / 8f) else base
        }
        val arousal = blend(a.arousal, neural?.arousal)
        val valence = blend(a.valence, neural?.valence)
        val dance = a.danceability.coerceIn(0f, 1f)
        val keyRel = (a.keyConfidence / 0.5f).coerceIn(0f, 1f)
        val minor = if (a.keyTonic >= 0 && a.keyMinor) keyRel else 0f
        val major = if (a.keyTonic >= 0 && !a.keyMinor) keyRel else 0f
        val vocal = if (a.durationSec > 1f) a.vocalRisk(0f, a.durationSec) else null
        val instrumental = 1f - (vocal ?: 0.5f)

        fun gauss(x: Float, center: Float, width: Float) =
            exp(-((x - center) * (x - center)) / (2 * width * width))

        val brightness = (a.spectralCentroidHz / 3500f).coerceIn(0f, 1f)
        val darkness = 1f - brightness
        val lraNorm = (a.loudnessRange / 15f).coerceIn(0f, 1f)

        val atmosphericBase = 0.35f * darkness + 0.22f * lraNorm + 0.18f * (1f - arousal) + 0.15f * (1f - dance) + 0.10f * (1f - tempoNorm)
        val atmospheric = if (vocal != null) 0.90f * atmosphericBase + 0.10f * instrumental else atmosphericBase
        val focusedBase = 0.28f * gauss(tempoNorm, 0.45f, 0.22f) + 0.22f * gauss(energy, 0.5f, 0.25f) + 0.20f * gauss(abs(valence - 0.5f), 0f, 0.3f) + 0.15f * (1f - dance) + 0.15f * instrumental

        val raw = mutableMapOf(
            Mood.ENERGETIC to (0.30f * tempoNorm + 0.30f * arousal + 0.25f * dance + 0.15f * brightness),
            Mood.RELAXED to (0.25f * (1f - tempoNorm) + 0.35f * (1f - arousal) + 0.20f * (1f - dance) + 0.20f * lraNorm),
            Mood.MELANCHOLIC to (0.30f * minor + 0.30f * (1f - valence) + 0.20f * (1f - arousal) + 0.20f * darkness),
            Mood.EUPHORIC to (0.30f * major + 0.30f * valence + 0.20f * arousal + 0.20f * brightness),
            Mood.AGGRESSIVE to (0.30f * arousal + 0.25f * energy + 0.20f * brightness + 0.25f * (1f - valence)) * 0.85f,
            Mood.ATMOSPHERIC to atmospheric,
            Mood.FOCUSED to focusedBase * 0.80f,
        )

        fun hint(mood: Mood, value: Float?, w: Float = 0.20f) {
            if (value != null && value in 0f..1f) raw[mood] = (1f - w) * raw.getValue(mood) + w * value
        }
        val hasFullMoods = neural != null &&
            (neural.energetic != null || neural.atmospheric != null || neural.focused != null)
        if (hasFullMoods && neural != null) {
            hint(Mood.ENERGETIC, neural.energetic, 0.45f)
            hint(Mood.RELAXED, neural.relaxed, 0.45f)
            hint(Mood.MELANCHOLIC, neural.sad, 0.45f)
            hint(Mood.EUPHORIC, neural.happy, 0.45f)
            hint(Mood.AGGRESSIVE, neural.aggressive, 0.45f)
            hint(Mood.ATMOSPHERIC, neural.atmospheric, 0.45f)
            hint(Mood.FOCUSED, neural.focused, 0.45f)
        } else {
            hint(Mood.EUPHORIC, neural?.happy, 0.22f)
            hint(Mood.AGGRESSIVE, neural?.aggressive, 0.15f)
            // Saturated heads are positive evidence only, never a veto.
            hint(Mood.RELAXED, neural?.relaxed?.takeIf { it > .65f }, 0.22f)
            hint(Mood.MELANCHOLIC, neural?.sad?.takeIf { it > .65f }, 0.22f)
        }

        // confidence: feature presence drives it — no BPM/null key lowers certainty
        var confidence = 0.55f
        if (bpm != null) confidence += 0.15f
        if (a.keyTonic >= 0) confidence += 0.1f * a.keyConfidence
        if (a.durationSec >= 60f) confidence += 0.1f
        if (hasFullMoods) {
            confidence += 0.12f
        } else if (neural?.valence?.takeIf { it in 1f..9f } != null || neural?.arousal?.takeIf { it in 1f..9f } != null) {
            confidence += 0.05f
        }
        confidence *= (0.70f + 0.30f * a.moodConfidence.coerceIn(0f, 1f))
        confidence = confidence.coerceIn(0f, if (hasFullMoods) 0.92f else 0.85f) // heuristics never claim certainty

        // Temperature-scaled softmax sharpens mood separation so cosine affinity discriminates.
        val maxRaw = raw.values.max()
        val temp = 0.16f
        val expScores = Mood.entries.map { exp((raw.getValue(it) - maxRaw) / temp) }
        val total = expScores.sum().coerceAtLeast(1e-6f)
        val weights = expScores.map { it / total }
        return MoodVector(weights, confidence)
    }
}

// ---------------------------------------------------------------------------
// Session / user mood state
// ---------------------------------------------------------------------------

@Serializable
enum class MoodMode { AUTO, MANUAL }

/**
 * Session mood state — the user's current musical mood direction, inferred or overridden.
 * Manual selection is always available regardless of automation (spec §3); AUTO inference
 * never blocks a manual pick, and a manual pick survives until resetToAuto.
 */
@Serializable
data class SessionMood(
    val mode: MoodMode = MoodMode.AUTO,
    val vector: MoodVector = MoodVector.uniform(),
    /** The manual pick when mode == MANUAL (kept so resetToAuto restores cleanly). */
    val manualVector: MoodVector? = null,
    val updatedAtMs: Long = 0,
) {
    fun overrideWith(v: MoodVector, nowMs: Long) =
        copy(mode = MoodMode.MANUAL, vector = v, manualVector = v, updatedAtMs = nowMs)

    fun resetToAuto(inferred: MoodVector, nowMs: Long) =
        copy(mode = MoodMode.AUTO, vector = inferred, manualVector = null, updatedAtMs = nowMs)
}

/**
 * Infers the session mood from recent listening: recency-weighted mix of the mood vectors
 * of recently played tracks, tilted by time-of-day. Skipped tracks contribute nothing —
 * you are what you finish, not what you flee.
 *
 * Time-of-day prior (documented heuristic, weight capped at 0.25): mornings tilt energetic/
 * focused, evenings relaxed/atmospheric/melancholic, night atmospheric/relaxed, day focused/
 * energetic. It nudges ties, never decides — evidence from actual plays dominates.
 */
object SessionMoodInference {

    private fun dayPartPrior(part: DayPart): MoodVector = when (part) {
        DayPart.MORNING -> MoodVector.of(Mood.ENERGETIC to 0.4f, Mood.FOCUSED to 0.35f, Mood.EUPHORIC to 0.25f, confidence = 0.4f)
        DayPart.DAY -> MoodVector.of(Mood.FOCUSED to 0.45f, Mood.ENERGETIC to 0.3f, Mood.RELAXED to 0.25f, confidence = 0.4f)
        DayPart.EVENING -> MoodVector.of(Mood.RELAXED to 0.35f, Mood.ATMOSPHERIC to 0.25f, Mood.MELANCHOLIC to 0.2f, Mood.EUPHORIC to 0.2f, confidence = 0.4f)
        DayPart.NIGHT -> MoodVector.of(Mood.ATMOSPHERIC to 0.4f, Mood.RELAXED to 0.35f, Mood.MELANCHOLIC to 0.25f, confidence = 0.4f)
    }

    /**
     * @param recent (trackMood, completionRatio, ageMs) newest-last; trackMood null = unknown
     *   features — contributes nothing (unknown is not neutral, it's absent)
     * @param part current time-of-day bucket
     */
    fun infer(
        recent: List<Triple<MoodVector?, Float, Long>>,
        part: DayPart,
        priorWeight: Float = 0.25f,
    ): MoodVector {
        val evidence = recent.filter { it.first != null && it.second >= 0.45f }
        if (evidence.isEmpty()) return dayPartPrior(part)

        val acc = MutableList(Mood.entries.size) { 0.0 }
        var weightSum = 0.0
        evidence.forEachIndexed { idx, (mood, completion, ageMs) ->
            // recency: half-life 30 minutes within a session
            val recencyW = 0.5.pow(ageMs / (30.0 * 60_000.0))
            val w = recencyW * completion.toDouble().coerceIn(0.45, 1.0)
            mood!!.weights.forEachIndexed { i, v -> acc[i] += v * w }
            weightSum += w
        }
        // The prior nudges ties, never decides (documented contract): its weight decays with
        // the amount of real evidence — one completed track halves it, a session of plays
        // reduces it to a tiebreaker. Regression: ProfileMoodTest "session inference follows
        // completed tracks" — night prior must not override two energetic completions.
        val pw = priorWeight / (1.0 + evidence.size * 0.5)
        val prior = dayPartPrior(part)
        for (i in acc.indices) acc[i] = acc[i] / weightSum * (1 - pw) + prior.weights[i] * pw
        val sum = acc.sum()
        val confidence = (evidence.map { it.first!!.confidence }.average() *
            (1 - pw) + prior.confidence * pw).toFloat()
        return MoodVector(acc.map { (it / sum).toFloat() }, confidence.coerceIn(0f, 0.9f))
    }
}

/** API for the stage-(в) recommendation engine: how well a candidate track fits the current
 *  session mood. 0..1, scaled by the confidence of both vectors — uncertain moods match
 *  everything weakly rather than nothing. */
fun moodMatch(candidate: MoodVector, session: MoodVector): Float {
    val base = candidate affinityTo session
    val certainty = (candidate.confidence + session.confidence) / 2f
    return base * (0.4f + 0.6f * certainty) // floor 0.4 — mood is a tilt, not a gate
}
