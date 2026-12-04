package cord.kasane.music.automix

import cord.kasane.music.analysis.Segment
import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.profile.MoodVector
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * The five playback modes of spec §4. Semantics:
 *  - [OFF] — plain track boundaries, whatever the platform does today
 *  - [GAPLESS] — no silence between tracks, no overlap
 *  - [CROSSFADE] — fixed-length equal-power fade between consecutive queue items, no analysis
 *  - [AUTOMIX] — analyzed transitions of the user's own queue: beat/structure-aware fade
 *    points, tempo locking where justified; never picks music
 *  - [SMART_MIX] — AUTOMIX plus the engine selects the next track itself once the user's
 *    manual queue runs out (spec: the manual queue is never modified without permission —
 *    smart picks are appended past its end, never inserted)
 */
enum class MixMode { OFF, GAPLESS, CROSSFADE, AUTOMIX, SMART_MIX }

/** How adventurous the Smart Mix selection is (spec: user-controlled aggressiveness). */
enum class MixAggression {
    /** Stay close: tight BPM/key/energy compatibility, mood coherence dominates. */
    SMOOTH,
    /** Compatible first, but contrast is not penalized. */
    BALANCED,
    /** Deliberate energy/key contrast is rewarded — DJ-style dynamic arcs. */
    EXPERIMENTAL,
}

/** How hard a MANUAL session mood steers Smart Mix selection (spec §3/§4: the manual pick
 *  must mean something, but a configurable out — otherwise Focused+Relaxed pins the library
 *  forever). AUTO inference always steers softly regardless of this knob. */
enum class MoodStrictness {
    /** Target affinity dominates the mood term and low-affinity candidates are gated down
     *  multiplicatively — mismatches provably sink (never hard-excluded: a tiny library
     *  must still mix rather than stop). */
    STRICT,
    /** Target affinity dominates the mood term, no extra gate. */
    BALANCED,
    /** Target affinity is half the mood term — a lean, not a rule. */
    LOOSE,
}

/** User-facing automix settings, persisted per platform; the semantics are shared. */
data class AutomixSettings(
    val mode: MixMode = MixMode.OFF,
    /** Crossfade length in seconds for CROSSFADE mode and the default fade elsewhere. */
    val crossfadeSec: Double = 8.0,
    val aggression: MixAggression = MixAggression.BALANCED,
    /** false = offline library only (spec: automix must work fully offline). */
    val onlineCandidates: Boolean = true,
    val moodStrictness: MoodStrictness = MoodStrictness.BALANCED,
)

/** What the engine needs to know about a candidate or the currently playing track. */
data class MixTrack(
    val id: String,
    val artist: String = "",
    /** Null when the track was never analyzed — scored honestly worse, never guessed. */
    val analysis: TrackAnalysis? = null,
    /** Mood vector when available (the classifier runs on analysis anyway; cached upstream). */
    val mood: MoodVector? = null,
    /** Online candidates (radio/similar) vs offline library — for the source gate. */
    val online: Boolean = false,
)

/** One scored candidate with the breakdown — the spec requires explainability. */
data class ScoredCandidate(
    val track: MixTrack,
    /** 0..1 total score after all penalties. */
    val score: Double,
    val bpmScore: Double,
    val keyScore: Double,
    val energyScore: Double,
    val moodScore: Double,
    /** 1.0 = no penalty; <1 penalizes recent plays / artist repetition. */
    val diversityFactor: Double,
    val explanation: String,
)

/** Where a transition happens — the stage-(а) API for platform players. */
data class TransitionPoints(
    /** Second in the outgoing track where its fade-out begins. */
    val outroStartSec: Double,
    /** Second in the incoming track where playback starts for the mix. */
    val introStartSec: Double,
    val fadeSec: Double,
    /** True when the points were derived from analyzed structure, false = time-based fallback. */
    val structureBased: Boolean,
    val reason: String,
)

/**
 * Smart Mix selection + transition geometry. Pure functions, no platform code: platforms feed
 * candidates (offline library + radio/similar results through the existing mechanisms) and
 * apply the returned points to their players.
 */
object AutomixEngine {

    // ---------------------------------------------------------------
    // Feature compatibilities — all 0..1, all honest about nulls
    // ---------------------------------------------------------------

    /**
     * BPM compatibility with DJ half-time/double-time equivalence: the effective ratio is
     * folded into the nearest of {1, 2, 0.5} octaves before measuring distance. Full score
     * inside ±4% (the time-stretch budget of the transition planner), decaying to zero at
     * ±10% (SMOOTH) / ±15% (BALANCED) / ±25% (EXPERIMENTAL) — beyond that the tempo shift is
     * audible even stretched, or the tracks simply don't groove together.
     */
    fun bpmCompatibility(a: Double, b: Double, aggression: MixAggression): Double {
        if (a <= 0 || b <= 0) return 0.0
        var ratio = b / a
        // fold into the nearest tempo octave: x2 and /2 are mixable equivalents
        while (ratio > 1.42) ratio /= 2.0
        while (ratio < 0.71) ratio *= 2.0
        val dist = abs(ratio - 1.0)
        val zero = when (aggression) {
            MixAggression.SMOOTH -> 0.10
            MixAggression.BALANCED -> 0.15
            MixAggression.EXPERIMENTAL -> 0.25
        }
        if (dist >= zero) return 0.0
        if (dist <= 0.04) return 1.0
        return 1.0 - (dist - 0.04) / (zero - 0.04)
    }

    /**
     * Harmonic compatibility on the Camelot wheel, reduced to pitch classes:
     *  - identical key (tonic+mode) → 1.0
     *  - relative major/minor (same tonic signature: ±3 semitones with mode flip) → 0.95
     *  - perfect fifth/fourth (±7 semitones, same mode — Camelot neighbours) → 0.85
     *  - fifth/fourth across relative mode → 0.7
     *  - whole-step up (the classic energy lift, +2 semitones same mode) → 0.5
     *  - everything else decays with interval distance, floor 0.1 — never zero: harmonic
     *    mixing is a taste, not a law, and EXPERIMENTAL mode may want the clash
     */
    fun keyCompatibility(tonicA: Int, minorA: Boolean, tonicB: Int, minorB: Boolean): Double {
        if (tonicA < 0 || tonicB < 0) return 0.5 // unknown key — neutral, never a guess either way
        val d = (tonicB - tonicA + 12) % 12
        if (tonicA == tonicB && minorA == minorB) return 1.0
        // relative major/minor: minor is 3 semitones below its relative major
        if (minorA != minorB) {
            val rel = if (minorA) (tonicA + 3) % 12 == tonicB else (tonicB + 3) % 12 == tonicA
            if (rel) return 0.95
        }
        val same = minorA == minorB
        return when {
            same && (d == 7 || d == 5) -> 0.85   // fifth up / fourth down
            !same && (d == 7 || d == 5) -> 0.7
            same && d == 2 -> 0.5                // energy lift
            same && d == 10 -> 0.45
            else -> {
                val interval = minOf(d, 12 - d)
                (0.45 - interval * 0.05).coerceIn(0.1, 0.45)
            }
        }
    }

    /**
     * Energy transition compatibility. SMOOTH wants small deltas (gaussian around 0),
     * BALANCED tolerates, EXPERIMENTAL rewards moderate contrast — a DJ arc breathes.
     * Inputs are 0..1 normalized energies (see [normalizeEnergy]).
     */
    fun energyCompatibility(from: Double, to: Double, aggression: MixAggression): Double {
        val delta = abs(to - from)
        return when (aggression) {
            MixAggression.SMOOTH -> exp(-(delta * delta) / (2 * 0.15 * 0.15))
            MixAggression.BALANCED -> exp(-(delta * delta) / (2 * 0.30 * 0.30))
            MixAggression.EXPERIMENTAL -> 0.4 + 0.6 * exp(-((delta - 0.35).pow(2)) / (2 * 0.25 * 0.25))
        }.coerceIn(0.0, 1.0)
    }

    /** energyDb (dBFS RMS) → 0..1 over the −35…−5 span — the recalibrated mastered-music range
     *  (KI-79 calibration): loudness-war pop clusters −11…−5, acoustic/ambient reaches −35.
     *  The wider −60…−15 span would saturate the whole corpus at 0.9+ and kill discrimination. */
    fun normalizeEnergy(energyDb: Float): Double = ((energyDb + 35.0) / 30.0).coerceIn(0.0, 1.0)

    // ---------------------------------------------------------------
    // Diversity / anti-loop
    // ---------------------------------------------------------------

    /**
     * Multiplicative penalty in (0, 1]: exact repeats of the track decay with a 6-hour
     * half-life; same-artist picks decay with a 90-minute half-life and stack mildly.
     * The engine never hard-excludes — a tiny library should still mix.
     */
    fun diversityFactor(id: String, artist: String, recent: List<Triple<String, String, Long>>): Double {
        var factor = 1.0
        for ((rid, rartist, ageMs) in recent) {
            if (rid == id)
                // exact repeat: 0.05 when just played, recovering with a 6-hour half-life
                factor *= 1.0 - 0.95 * 0.5.pow(ageMs / (6.0 * 3600_000.0))
            if (artist.isNotBlank() && rartist.equals(artist, ignoreCase = true) && rid != id)
                // same artist, different track: milder penalty, 90-minute half-life
                factor *= 1.0 - 0.4 * 0.5.pow(ageMs / (90.0 * 60_000.0))
        }
        return factor.coerceIn(0.0, 1.0)
    }

    // ---------------------------------------------------------------
    // Scoring
    // ---------------------------------------------------------------

    /**
     * Scores one candidate against the currently playing track. Feature presence is weighted
     * honestly: an unanalyzed candidate scores on what little is known (never zero — it may be
     * the perfect mix, we just don't know) but always loses to a well-scored analyzed one.
     */
    fun score(current: MixTrack, candidate: MixTrack, settings: AutomixSettings,
        recent: List<Triple<String, String, Long>> = emptyList(),
        targetMood: MoodVector? = null, targetManual: Boolean = false): ScoredCandidate {
        val ca = current.analysis; val na = candidate.analysis
        val diversity = diversityFactor(candidate.id, candidate.artist, recent)

        val bpmScore = if (ca?.bpm != null && na?.bpm != null)
            bpmCompatibility(ca.bpm.toDouble(), na.bpm.toDouble(), settings.aggression) else 0.5
        val keyScore = if (ca != null && na != null)
            keyCompatibility(ca.keyTonic, ca.keyMinor, na.keyTonic, na.keyMinor) else 0.5
        val energyScore = if (ca != null && na != null)
            energyCompatibility(normalizeEnergy(ca.energyDb), normalizeEnergy(na.energyDb), settings.aggression) else 0.5

        // Mood has two honest jobs and they must not be confused:
        //  - transition smoothness: affinity to what is PLAYING (a mix breathes continuously)
        //  - direction: affinity to the session mood target — where the user wants to go.
        // Without a target only smoothness exists (the pre-fix behavior — which is exactly why
        // a manual Focused+Relaxed override changed nothing). With a MANUAL target the direction
        // dominates per the strictness knob; AUTO inference steers softly.
        val compatMood = if (current.mood != null && candidate.mood != null)
            (current.mood affinityTo candidate.mood).toDouble().coerceIn(0.0, 1.0) else 0.5
        val targetAff = if (targetMood != null && candidate.mood != null)
            (targetMood affinityTo candidate.mood).toDouble().coerceIn(0.0, 1.0) else 0.5
        val moodScore = when {
            targetMood == null -> compatMood
            targetManual -> {
                val share = when (settings.moodStrictness) {
                    MoodStrictness.STRICT -> 0.85
                    MoodStrictness.BALANCED -> 0.70
                    MoodStrictness.LOOSE -> 0.50
                }
                compatMood * (1 - share) + targetAff * share
            }
            else -> compatMood * 0.65 + targetAff * 0.35  // AUTO — a lean, never a rule
        }

        // confidence weighting: missing analysis tilts toward the neutral 0.5 rather than zero
        val confidence = if (na != null) 1.0 else 0.45
        // A manual target promotes mood in the mix — the user asked for a direction, so it
        // must outweigh feature noise; the feature weights compress proportionally.
        val moodWeight = if (targetMood != null && targetManual) 0.35 else 0.20
        val featureScale = (1.0 - moodWeight) / 0.80
        val raw = 0.30 * featureScale * bpmScore + 0.25 * featureScale * keyScore +
            0.25 * featureScale * energyScore + moodWeight * moodScore
        var score = (raw * confidence + 0.5 * (1 - confidence)) * diversity
        // STRICT manual gate: low target affinity sinks multiplicatively — provable demotion,
        // never an exclusion (a two-track library must still play something).
        if (targetMood != null && targetManual && settings.moodStrictness == MoodStrictness.STRICT)
            score *= 0.3 + 0.7 * targetAff

        val explanation = buildString {
            if (ca?.bpm != null && na?.bpm != null)
                append("%.0f→%.0f BPM".format(ca.bpm, na.bpm))
            if (ca != null && na != null && ca.keyTonic >= 0 && na.keyTonic >= 0)
                append(", ${ca.keyName}→${na.keyName}")
            if (targetMood != null) append(", mood target aff=%.2f".format(targetAff))
            if (na == null) append("not analyzed — neutral score")
            if (diversity < 0.9) append(", recently played")
        }
        return ScoredCandidate(candidate, score.coerceIn(0.0, 1.0), bpmScore, keyScore, energyScore,
            moodScore, diversity, explanation.trimStart(',', ' '))
    }

    /**
     * Picks the next track for Smart Mix. [candidates] are everything the platform could
     * collect: the offline library plus, when [AutomixSettings.onlineCandidates], online
     * radio/similar results. Returns null only when there is nothing to pick at all.
     */
    fun pickNext(current: MixTrack, candidates: List<MixTrack>, settings: AutomixSettings,
        recent: List<Triple<String, String, Long>> = emptyList(),
        targetMood: MoodVector? = null, targetManual: Boolean = false): ScoredCandidate? =
        candidates
            .asSequence()
            .filter { it.id != current.id }
            .filter { settings.onlineCandidates || !it.online }
            .map { score(current, it, settings, recent, targetMood, targetManual) }
            .maxByOrNull { it.score }

    // ---------------------------------------------------------------
    // Transition geometry — stage (а) API
    // ---------------------------------------------------------------

    /**
     * Fade points for a pair of tracks from the analyzed structure (spec: individual per
     * pair). Preference: the outgoing track's OUTRO segment start (music is already decaying
     * there) and the incoming track's first BODY start (skip a quiet intro build, or use it
     * exactly as the fade bed). Fallback when structure is absent/uncertain: fade anchored at
     * duration−fade on the outgoing, 0 on the incoming — plain crossfade geometry, honestly
     * marked as fallback, never silent.
     */
    fun transitionPoints(outgoing: TrackAnalysis?, incoming: TrackAnalysis?, fadeSec: Double,
        outgoingDurationHintSec: Double = 0.0): TransitionPoints {
        // A structural segment is only musically meaningful when it is a PART of the track:
        // an "outro" spanning most of the runtime is a degenerate segmentation (live-caught:
        // one 0.0–146s "outro" for a 151s song put the fade at the track's very start).
        // Half the runtime is a lenient bar — real outros close in the final stretch — and
        // the fallback is honest, so rejecting generously costs nothing.
        val durationForGuards = when {
            outgoing != null && outgoing.durationSec > 1.0f -> outgoing.durationSec.toDouble()
            else -> outgoingDurationHintSec
        }
        val outro = outgoing?.structure?.firstOrNull {
            it.label == Segment.LBL_OUTRO && it.endSec - it.startSec >= fadeSec * 0.5 &&
                (durationForGuards <= 0.0 || it.startSec >= durationForGuards * 0.5) }
        // Honest fallback is the tail of the track — never the start: an unanalyzed outgoing
        // fading in its first seconds is a skip disguised as a mix (live-caught: a 151s song
        // faded at 0.0 because its poisoned analysis covered a 38s partial decode). The player
        // knows the real duration even when analysis is absent or garbage — hence the hint.
        val durationSec = when {
            outgoing != null && outgoing.durationSec > 1.0f -> outgoing.durationSec.toDouble()
            else -> outgoingDurationHintSec
        }
        val outroStart = when {
            outro != null -> (outro.startSec.toDouble()).coerceAtLeast(0.0)
            durationSec > fadeSec * 2 -> durationSec - fadeSec - 0.25
            else -> 0.0
        }
        val intro = incoming?.structure?.firstOrNull { it.label == Segment.LBL_INTRO &&
            it.endSec - it.startSec <= ((incoming.durationSec.toDouble()).takeIf { d -> d > 1.0 } ?: Double.MAX_VALUE) * 0.5 }
        val introStart = when {
            intro != null && intro.endSec - intro.startSec >= fadeSec * 0.75 ->
                intro.startSec.toDouble()  // build-up intro IS the fade bed — start at its top
            incoming?.structure?.isNotEmpty() == true ->
                incoming.structure.first().startSec.toDouble().coerceAtLeast(0.0)
            else -> 0.0
        }
        val structureBased = outro != null || intro != null
        val reason = when {
            outro != null && intro != null -> "structure: outro→intro segments"
            outro != null -> "structure: outro segment, linear start"
            intro != null -> "structure: intro bed, duration fallback outro"
            else -> "no confident structure — duration-based fallback"
        }
        return TransitionPoints(outroStart, introStart, fadeSec, structureBased, reason)
    }
}
