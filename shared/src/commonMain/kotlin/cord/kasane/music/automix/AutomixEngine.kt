package cord.kasane.music.automix

import cord.kasane.music.analysis.Segment
import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.profile.Mood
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
 *    points, tempo locking where justified; may reorder forthcoming entries
 *  - [SMART_MIX] — AUTOMIX plus the engine selects the next track itself once the user's
 *    manual queue runs out. Owner-approved upcoming-queue ranking applies in both automatic modes;
 *    the current item and listening history remain fixed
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

/**
 * Vibe presets for Smart Mix (P2-11): a compositional mood target + soft acoustic envelope
 * (tempo, energy, vocal presence, spectral brightness) layered on top of [MoodVector].
 * [AUTO] adds no extra constraint and follows the active [cord.kasane.music.profile.SessionMood].
 * Non-[AUTO] vibes strongly demote mismatched analyzed candidates while never hard-excluding
 * them so a small offline library never stalls.
 */
enum class SmartMixVibe {
    AUTO,
    HIGH_ENERGY,
    CHILL,
    INSTRUMENTAL,
    NIGHT_DRIVE,
    ENERGY_ARC,
    WORKOUT;

    /** Target [MoodVector] representing this vibe's emotional direction, or null for [AUTO]. */
    fun targetMoodVector(): MoodVector? = when (this) {
        AUTO -> null
        HIGH_ENERGY -> MoodVector.of(
            Mood.ENERGETIC to 0.55f,
            Mood.EUPHORIC to 0.30f,
            Mood.AGGRESSIVE to 0.15f,
            confidence = 0.85f,
        )
        CHILL -> MoodVector.of(
            Mood.RELAXED to 0.55f,
            Mood.ATMOSPHERIC to 0.30f,
            Mood.MELANCHOLIC to 0.15f,
            confidence = 0.85f,
        )
        INSTRUMENTAL -> MoodVector.of(
            Mood.FOCUSED to 0.50f,
            Mood.ATMOSPHERIC to 0.35f,
            Mood.RELAXED to 0.15f,
            confidence = 0.85f,
        )
        NIGHT_DRIVE -> MoodVector.of(
            Mood.ATMOSPHERIC to 0.45f,
            Mood.MELANCHOLIC to 0.30f,
            Mood.ENERGETIC to 0.25f,
            confidence = 0.85f,
        )
        ENERGY_ARC -> MoodVector.of(
            Mood.EUPHORIC to 0.40f,
            Mood.ENERGETIC to 0.35f,
            Mood.ATMOSPHERIC to 0.25f,
            confidence = 0.80f,
        )
        WORKOUT -> MoodVector.of(
            Mood.ENERGETIC to 0.65f,
            Mood.AGGRESSIVE to 0.20f,
            Mood.EUPHORIC to 0.15f,
            confidence = 0.85f,
        )
    }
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
    /** Vibe preset steering Smart Mix selection (AUTO delegates to SessionMood). */
    val vibe: SmartMixVibe = SmartMixVibe.AUTO,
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
    val embedding: FloatArray? = null,
    val preference: Double = 0.0,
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
    private val featuredSuffix = Regex("\\s+(?:feat\\.?|ft\\.?|featuring|with|x)\\s+.*|\\s*[,&;].*")
    private val versionSuffix = Regex("\\s*[\\(\\[].*?[\\)\\]]")

    fun normalizeArtist(artist: String?): String {
        val cleaned = artist?.trim()?.lowercase()?.replace(featuredSuffix, "")?.trim().orEmpty()
        return if (cleaned in setOf("<unknown>", "unknown artist", "various artists")) "" else cleaned
    }

    fun recordingKey(title: String?, artist: String?): String? {
        val a = normalizeArtist(artist).takeIf { it.isNotEmpty() } ?: return null
        val t = title?.lowercase()?.replace(versionSuffix, "")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "$a\u0000$t"
    }

    fun diversityFactor(id: String, artist: String, recent: List<Triple<String, String, Long>>): Double {
        val normArtist = normalizeArtist(artist)
        var factor = 1.0
        for ((rid, rartist, ageMs) in recent) {
            if (rid == id)
                // exact repeat: 0.05 when just played, recovering with a 6-hour half-life
                factor *= 1.0 - 0.95 * 0.5.pow(ageMs / (6.0 * 3600_000.0))
            val normRecent = normalizeArtist(rartist)
            if (normArtist.isNotEmpty() && normRecent == normArtist && rid != id)
                // same artist, different track: milder penalty, 90-minute half-life
                factor *= 1.0 - 0.4 * 0.5.pow(ageMs / (90.0 * 60_000.0))
        }
        return factor.coerceIn(0.0, 1.0)
    }

    // ---------------------------------------------------------------
    // Scoring
    // ---------------------------------------------------------------

    /**
     * Soft acoustic frame multiplier for [SmartMixVibe] (0.28..1.10). Unanalyzed tracks get a
     * mild neutral factor (0.72) rather than 1.0 or 0.0: analyzed matches win decisively, yet
     * an unanalyzed library still plays.
     */
    fun vibeAcousticFit(vibe: SmartMixVibe, analysis: TrackAnalysis?): Double {
        if (vibe == SmartMixVibe.AUTO) return 1.0
        if (analysis == null) return 0.72
        val energy = normalizeEnergy(analysis.energyDb)
        val bpm = analysis.bpm?.toDouble()
        val vocal = if (analysis.durationSec > 1f) analysis.vocalRisk(0f, analysis.durationSec) else null
        return when (vibe) {
            SmartMixVibe.AUTO -> 1.0
            SmartMixVibe.HIGH_ENERGY -> {
                val eFit = (0.35 + 0.75 * energy).coerceIn(0.35, 1.10)
                val bFit = when {
                    bpm == null -> 0.85
                    bpm >= 116.0 || (bpm in 65.0..92.0 && energy >= 0.62) -> 1.05 // includes half-time bangers
                    bpm >= 100.0 -> 0.78
                    else -> 0.48
                }
                (eFit * bFit).coerceIn(0.28, 1.10)
            }
            SmartMixVibe.CHILL -> {
                val eFit = (1.12 - 0.72 * energy).coerceIn(0.34, 1.08)
                val bFit = when {
                    bpm == null -> 0.90
                    bpm in 55.0..114.0 -> 1.04
                    bpm <= 126.0 -> 0.78
                    else -> 0.46
                }
                (eFit * bFit).coerceIn(0.28, 1.10)
            }
            SmartMixVibe.INSTRUMENTAL -> {
                val vFit = when {
                    vocal == null -> 0.82
                    vocal <= 0.12f -> 1.08
                    vocal <= 0.28f -> 0.80
                    else -> (1.0 - 0.72 * vocal).coerceIn(0.28, 0.75)
                }
                vFit
            }
            SmartMixVibe.NIGHT_DRIVE -> {
                val bFit = when {
                    bpm == null -> 0.85
                    bpm in 90.0..138.0 -> 1.05
                    bpm in 75.0..150.0 -> 0.82
                    else -> 0.52
                }
                val darkFit = if (analysis.spectralCentroidHz in 1f..2300f) 1.05
                else if (analysis.spectralCentroidHz > 3200f) 0.74 else 0.92
                val modeFit = if (analysis.keyTonic >= 0 && analysis.keyMinor) 1.04 else 0.94
                (bFit * darkFit * modeFit).coerceIn(0.30, 1.10)
            }
            SmartMixVibe.ENERGY_ARC -> if (energy in 0.15..0.98) 1.02 else 0.75
            SmartMixVibe.WORKOUT -> {
                val eFit = (0.35 + 0.75 * energy).coerceIn(0.35, 1.10)
                val bFit = when {
                    bpm == null -> 0.82
                    bpm in 122.0..152.0 || (bpm in 62.0..76.0 && energy >= 0.60) -> 1.08
                    bpm in 110.0..165.0 -> 0.82
                    else -> 0.48
                }
                (eFit * bFit).coerceIn(0.28, 1.10)
            }
        }
    }

    /** Composes [SmartMixVibe]'s mood vector with the session [targetMood] when both are present. */
    private fun effectiveMoodTarget(
        vibe: SmartMixVibe,
        targetMood: MoodVector?,
        targetManual: Boolean,
    ): Pair<MoodVector?, Boolean> {
        val vibeVec = vibe.targetMoodVector() ?: return targetMood to targetManual
        if (targetMood == null || !targetManual) return vibeVec to true
        // Manual override dominates the blend: it is the explicit, current will of the user,
        // while the vibe is an older standing preference. The inverse ratio (vibe 0.70) let a
        // settings-page choice silently overpower what the user just asked for (ПРИЁМКА-6).
        val blended = Mood.entries.indices.map { i ->
            vibeVec.weights[i] * 0.30f + targetMood.weights[i] * 0.70f
        }
        val sum = blended.sum().takeIf { it > 0f } ?: 1f
        return MoodVector(blended.map { it / sum }, maxOf(vibeVec.confidence, targetMood.confidence)) to true
    }

    /** The fade must end this many seconds before the nominal stream end: container metadata
     *  routinely overstates the real stream length on YouTube (KI-93 live evidence), and an EOF
     *  firing mid-fade kills the outgoing deck instantly — the harsh "hole" in the middle of
     *  the transition. 1.2s covers the common trimming; deeper truncations are caught by the
     *  smooth handoff restore. */
    const val EOF_SAFETY_MARGIN_SEC = 1.2

    /**
     * Scores one candidate against the currently playing track. Feature presence is weighted
     * honestly: an unanalyzed candidate scores on what little is known (never zero — it may be
     * the perfect mix, we just don't know) but always loses to a well-scored analyzed one.
     */
    fun score(current: MixTrack, candidate: MixTrack, settings: AutomixSettings,
        recent: List<Triple<String, String, Long>> = emptyList(),
        targetMood: MoodVector? = null, targetManual: Boolean = false): ScoredCandidate {
        val (effTargetMood, effTargetManual) = effectiveMoodTarget(settings.vibe, targetMood, targetManual)
        val ca = current.analysis; val na = candidate.analysis
        val diversity = diversityFactor(candidate.id, candidate.artist, recent)

        // Tempo is compared WHERE THE MIX ACTUALLY HAPPENS, not as whole-track averages:
        // the outgoing groove at its exit point against the incoming groove across its entry,
        // blended with global tempo so a brief intro beat-tracker glitch cannot masquerade as a match.
        val targetFade = if (settings.mode == MixMode.SMART_MIX) autoFadeSec(ca, na) else settings.crossfadeSec
        val points = if (ca != null && na != null)
            transitionPoints(ca, na, targetFade) else null
        val outPos = points?.outroStartSec?.toFloat() ?: ca?.let { it.durationSec * 0.8f } ?: 0f
        val inStartPos = points?.introStartSec?.toFloat() ?: 0f
        val inMidPos = ((points?.introStartSec ?: 0.0) + (points?.fadeSec ?: targetFade) * 0.5).toFloat()
        val bpmA = if (ca != null) ca.localBpm(outPos) ?: ca.bpm else null
        val bpmB = if (na != null) na.localBpm(inMidPos) ?: na.localBpm(inStartPos) ?: na.bpm else null
        val bpmScore = if (bpmA != null && bpmB != null) {
            val localBpmScore = bpmCompatibility(bpmA.toDouble(), bpmB.toDouble(), settings.aggression)
            val globalA = ca?.bpm
            val globalB = na?.bpm
            if (globalA != null && globalB != null) {
                val globalBpmScore = bpmCompatibility(globalA.toDouble(), globalB.toDouble(), settings.aggression)
                0.65 * localBpmScore + 0.35 * globalBpmScore
            } else {
                localBpmScore
            }
        } else 0.5
        val keyScore = if (ca != null && na != null) {
            // Confidence-weighted: the chromagram key detector is honest about its uncertainty,
            // and the live corpus proves it must be heeded — median keyConfidence is ~0.2, and at
            // that level the measured tonic is noise. Voting noise at the full 25% feature weight
            // scrambles the ranking (the "picks feel random" defect); scaling toward neutral by
            // reliability keeps strong keys (0.5+, empirically the clean corps) decisive while
            // weak measurements honestly abstain. Data-backed calibration, 2026-12-07 cache audit.
            val rawKey = keyCompatibility(ca.keyTonic, ca.keyMinor, na.keyTonic, na.keyMinor)
            val reliability = (minOf(ca.keyConfidence, na.keyConfidence) / 0.5f).toDouble().coerceIn(0.0, 1.0)
            0.5 + (rawKey - 0.5) * reliability
        } else 0.5
        val energyScore = if (ca != null && na != null) {
            val outE = ca.localEnergyNorm(outPos) ?: normalizeEnergy(ca.energyDb)
            val inE = na.localEnergyNorm(inStartPos) ?: normalizeEnergy(na.energyDb)
            energyCompatibility(outE, inE, settings.aggression)
        } else 0.5

        val compatMood = if (current.mood != null && candidate.mood != null)
            (current.mood affinityTo candidate.mood).toDouble().coerceIn(0.0, 1.0) else 0.5
        val targetAff = if (effTargetMood != null && candidate.mood != null)
            (effTargetMood affinityTo candidate.mood).toDouble().coerceIn(0.0, 1.0) else 0.5
        val moodScore = when {
            effTargetMood == null -> compatMood
            effTargetManual -> {
                // The manual target must dominate the mood factor: affinity to the currently
                // playing track is a groove-continuity hint at best, and at the old shares it
                // actively fought the override — an energetic current track kept rewarding
                // energetic candidates against an explicit Relaxed+Focused will (ПРИЁМКА-6).
                val share = when (settings.moodStrictness) {
                    MoodStrictness.STRICT -> 0.92
                    MoodStrictness.BALANCED -> 0.80
                    MoodStrictness.LOOSE -> 0.62
                }
                compatMood * (1 - share) + targetAff * share
            }
            else -> compatMood * 0.65 + targetAff * 0.35  // AUTO — a lean, never a rule
        }

        val confidence = if (na != null) 1.0 else 0.45
        val moodWeight = if (effTargetMood != null && effTargetManual) 0.45 else 0.20
        val featureScale = (1.0 - moodWeight) / 0.80
        val raw = 0.30 * featureScale * bpmScore + 0.25 * featureScale * keyScore +
            0.25 * featureScale * energyScore + moodWeight * moodScore
        var score = (raw * confidence + 0.5 * (1 - confidence)) * diversity
        val acoustic = if (settings.mode == MixMode.SMART_MIX)
            cord.kasane.music.recommend.acousticSimilarity(current.embedding, candidate.embedding) else null
        if (settings.mode == MixMode.SMART_MIX) {
            val steer = if (effTargetManual) .5 else 1.0
            score *= 1.0 + steer * (.15 * candidate.preference + .32 * ((acoustic ?: .5f) - .5))
        }
        if (effTargetMood != null && effTargetManual && settings.moodStrictness == MoodStrictness.STRICT)
            score *= 0.3 + 0.7 * targetAff
        if (settings.vibe != SmartMixVibe.AUTO) {
            score *= vibeAcousticFit(settings.vibe, na)
        }
        val quality = if (ca != null && na != null && points != null)
            transitionQuality(ca, na, points) else null
        if (quality != null) {
            // Musical join quality must affect selection, not merely decorate a similarity score.
            val evidence = quality.confidence.coerceIn(0.0, 1.0)
            score *= 0.50 + 0.50 * (quality.score * evidence + 0.5 * (1.0 - evidence))
        }

        val explanation = buildString {
            if (acoustic != null) append("acoustic=${(acoustic * 100).toInt() / 100.0}")
            if (ca?.bpm != null && na?.bpm != null) {
                if (isNotEmpty()) append(", ")
                append("${kotlin.math.round(ca.bpm).toInt()}→${kotlin.math.round(na.bpm).toInt()} BPM")
            }
            if (ca != null && na != null && ca.keyTonic >= 0 && na.keyTonic >= 0)
                append(", ${ca.keyName}→${na.keyName}")
            if (settings.vibe != SmartMixVibe.AUTO) append(", vibe=${settings.vibe.name}")
            if (effTargetMood != null) append(", mood target aff=${(targetAff * 100).toInt() / 100.0}")
            if (quality != null) append(", mix quality ${(quality.score * 100).toInt() / 100.0}")
            if (na == null) append(", not analyzed — neutral score")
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
    /**
     * Picks the next track for Smart Mix. [candidates] are everything the platform could
     * collect: the offline library plus, when [AutomixSettings.onlineCandidates], online
     * radio/similar results. Returns null only when there is nothing to pick at all.
     *
     * Anti-loop (P2-12/13): a strict argmax grooves a rut — the same "universally compatible"
     * track wins every similar junction (live-observed on the verification stand). Instead:
     *  - every score carries a small deterministic daily jitter (±0.03, seeded by candidate
     *    id × dayEpoch) — the mix varies day to day but is reproducible within one
     *  - the winner is drawn deterministically from the top pool within 0.045 of the best
     *    jittered score, seeded by the current track id × dayEpoch — near-ties rotate
     *    instead of pinning one winner, without ever becoming random noise
     * Pass dayEpoch = 0 to disable rotation (tests, previews that must stay frozen).
     */
    fun pickNext(current: MixTrack, candidates: List<MixTrack>, settings: AutomixSettings,
        recent: List<Triple<String, String, Long>> = emptyList(),
        targetMood: MoodVector? = null, targetManual: Boolean = false,
        dayEpoch: Long = 0): ScoredCandidate? {
        val eligible = candidates
            .asSequence()
            .filter { it.id != current.id }
            .filter { settings.onlineCandidates || !it.online }
            .toList()
        // Only restrict to analyzed candidates when we have a meaningful analyzed pool (>= 5 or >= half);
        // a single analyzed track in a 25-track radio batch must never wipe out all other candidates.
        val measured = eligible.filter { it.analysis != null }
        val poolForScoring = if (measured.size >= 5 || measured.size * 2 >= eligible.size) measured else eligible
        val scored = poolForScoring.map { score(current, it, settings, recent, targetMood, targetManual) }
        if (scored.isEmpty()) return null
        if (dayEpoch == 0L) return scored.maxByOrNull { it.score }
        fun jitter(id: String): Double {
            val h = (id.hashCode().toLong() * 31 + dayEpoch * 2654435761L)
            val u = ((h xor (h ushr 33)) and 0xFFFF).toDouble() / 0xFFFF
            return (u - 0.5) * 0.06
        }
        val base = scored.maxOf { it.score }
        val jitterScale = base * 0.025
        val windowScale = base * 0.035
        val jittered = scored.map {
            it to (it.score + jitter(it.track.id) * (jitterScale / 0.06)).coerceIn(0.0, 1.0)
        }
        val best = jittered.maxOf { it.second }
        val pool = jittered.filter { it.second >= best - windowScale }
        if (pool.size == 1) return pool.first().first
        val seed = (current.id.hashCode().toLong() * 31 + dayEpoch * 17)
        val rawIdx = ((seed xor (seed ushr 33)) % pool.size).toInt()
        val idx = if (rawIdx < 0) rawIdx + pool.size else rawIdx
        return pool.sortedBy { it.first.track.id }[idx].first
    }

    // ---------------------------------------------------------------
    // Transition geometry — stage (а) API
    // ---------------------------------------------------------------

    /**
     * Automatically selects transition duration (in seconds) for a Smart Mix pair based on
     * tempo/bar length, beat-grid confidence, outro/intro bed length, vocal clash, and energy.
     */
    fun autoFadeSec(
        outgoing: TrackAnalysis?,
        incoming: TrackAnalysis?,
        outgoingDurationHintSec: Double = 0.0,
    ): Double {
        val outDur = outgoing?.durationSec?.toDouble()?.takeIf { it > 1.0 } ?: outgoingDurationHintSec
        val inDur = incoming?.durationSec?.toDouble()?.takeIf { it > 1.0 } ?: 0.0
        val maxForDur = listOf(outDur, inDur).filter { it > 1.0 }.minOrNull()
            ?.let { (it * 0.15).coerceIn(2.5, 10.5) } ?: 10.0
        if (outgoing == null || incoming == null) return 5.5.coerceIn(2.5, maxForDur)
        val outProbePos = (outDur * 0.85).toFloat()
        val bpmA = outgoing.localBpm(outProbePos) ?: outgoing.bpm
        val bpmB = incoming.localBpm(4f) ?: incoming.bpm
        val gridA = outgoing.beatSectionAt(outProbePos)?.confidence ?: 0f
        val gridB = incoming.beatSectionAt(4f)?.confidence ?: 0f
        if (bpmA != null && bpmA > 0f && minOf(gridA, gridB) >= 0.55f) {
            val twoBars = (60.0 / bpmA) * 8.0
            val fourBars = (60.0 / bpmA) * 16.0
            val gap = if (bpmB != null && bpmB > 0f) AutomixTools.foldedTempoGap(bpmA.toDouble(), bpmB.toDouble()) else 1.0
            val outroSeg = outgoing.structure.firstOrNull {
                it.label == Segment.LBL_OUTRO && (outDur <= 1.0 || it.startSec >= outDur * 0.65)
            }
            val introSeg = incoming.structure.firstOrNull {
                it.label == Segment.LBL_INTRO && (inDur <= 1.0 || it.endSec <= inDur * 0.5)
            }
            val outroLen = outroSeg?.let { (it.endSec - it.startSec).toDouble() }
            val introLen = introSeg?.let { (it.endSec - it.startSec).toDouble() }
            val outProbe = outroSeg?.startSec ?: (outDur - twoBars - EOF_SAFETY_MARGIN_SEC).coerceAtLeast(0.0).toFloat()
            val vocalHot = (outgoing.vocalRisk(outProbe, outProbe + 4f) ?: 0f) >= 0.30f &&
                (incoming.vocalRisk(0f, 4f) ?: 0f) >= 0.30f
            val spacious = (outroLen == null || outroLen >= fourBars * 0.70) &&
                (introLen == null || introLen >= fourBars * 0.70)
            return if (gap <= 0.07 && !vocalHot && spacious && fourBars <= maxForDur) {
                fourBars.coerceIn(2.5, maxForDur)
            } else {
                twoBars.coerceIn(2.5, maxForDur)
            }
        }
        val avgE = (outgoing.energyDb + incoming.energyDb) * 0.5f
        return (if (avgE < -16f) 7.5 else 5.0).coerceIn(2.5, maxForDur)
    }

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
                (durationForGuards <= 0.0 || it.startSec >= durationForGuards * 0.70) }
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
            durationSec > fadeSec * 2 -> durationSec - fadeSec - EOF_SAFETY_MARGIN_SEC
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
        // Sona deepCueInSec: when outgoing is energetic and incoming opens with a quiet/silent
        // intro before a confident beat grid or energetic body, skip straight onto that cue
        // (capped at min(24s, 12% of incoming duration, incomingDur - fadeSec - 1s)).
        var deepCueIntro = introStart
        if (outgoing != null && incoming != null && incoming.durationSec > fadeSec + 2.0 && incoming.beatSections.isNotEmpty()) {
            val outE = outgoing.localEnergyNorm(outroStart.toFloat()) ?: normalizeEnergy(outgoing.energyDb)
            val maxEntry = minOf(24.0, incoming.durationSec * 0.12, (incoming.durationSec - fadeSec - 1.0).coerceAtLeast(0.0))
            if (outE >= 0.55 && maxEntry >= 1.5) {
                val firstBeatGrid = incoming.beatSections
                    .filter { it.confidence >= 0.55f && it.startSec.toDouble() in 1.0..maxEntry }
                    .minByOrNull { it.startSec }?.startSec?.toDouble()
                val firstBody = incoming.structure
                    .firstOrNull { (it.kind == Segment.MID || it.kind == Segment.HIGH) && it.startSec.toDouble() in 1.0..maxEntry }
                    ?.startSec?.toDouble()
                val candidate = listOfNotNull(firstBeatGrid, firstBody).minOrNull()
                if (candidate != null) {
                    val openingQuiet = incoming.structure.any {
                        (it.kind == Segment.SILENCE || it.kind == Segment.LOW) && it.startSec < candidate && it.endSec > 0.5f
                    }
                    if (openingQuiet) deepCueIntro = candidate
                }
            }
        }
        // Vocal-aware exit adjustment (P0-4 + Sona MusicalCueSelector.choose): search beats,
        // downbeats and 0.5s grid near the structural base point to avoid voice-on-voice clash.
        var outAdjusted = outroStart
        var vocalAdjusted = false
        if (outgoing != null && incoming != null && durationSec > 0.0) {
            val inVoice = incoming.vocalRisk(deepCueIntro.toFloat(), (deepCueIntro + 3.0).toFloat())
            val hasVocals = (inVoice != null && inVoice >= 0.20f) || outgoing.vocalSections.isNotEmpty()
            if (hasVocals) {
                val effInVoice = (inVoice ?: 0.25f).toDouble()
                fun clashScore(outSec: Double): Double {
                    val ov = outgoing.vocalRisk(outSec.toFloat(), (outSec + 3.0).toFloat()) ?: return Double.MAX_VALUE
                    val distPenalty = kotlin.math.abs(outSec - outroStart) / 5.0 * 0.15
                    val beatBonus = outgoing.beatSectionAt(outSec.toFloat())?.let { sec ->
                        val near = sec.snapCandidates((outSec - 0.15).toFloat(), 0.30f)
                            .minByOrNull { kotlin.math.abs(it.first - outSec) }
                        if (near != null && kotlin.math.abs(near.first - outSec) <= 0.12) {
                            if (near.second <= 1) 0.14 else 0.10
                        } else 0.0
                    } ?: 0.0
                    return ov.toDouble() * effInVoice + distPenalty - beatBonus
                }
                val lower = maxOf(outroStart - 6.0, durationSec * 0.65)
                val upper = minOf(outroStart + 6.0, durationSec - fadeSec - EOF_SAFETY_MARGIN_SEC)
                if (upper > lower) {
                    val baseScore = clashScore(outroStart)
                    var best = outroStart; var bestScore = baseScore
                    val probePoints = mutableListOf<Double>()
                    var probe = lower
                    while (probe <= upper) { probePoints += probe; probe += 0.5 }
                    outgoing.beatSections.filter { it.confidence >= 0.55f }.forEach { sec ->
                        sec.snapCandidates(lower.toFloat(), (upper - lower).toFloat()).forEach { (t, _) ->
                            val td = t.toDouble()
                            if (td in lower..upper) probePoints += td
                        }
                    }
                    for (pt in probePoints) {
                        val c = clashScore(pt)
                        if (c < bestScore - 0.01) { bestScore = c; best = pt }
                    }
                    if (best != outroStart && bestScore < baseScore - 0.05) {
                        outAdjusted = best; vocalAdjusted = true
                    }
                }
            }
        }
        // Beat/phrase snapping (P0-5): fade boundaries land on the measured grid when one
        // covers the position — phrase boundaries (≈16 beats) win over downbeats, downbeats
        // over plain beats, inside a ±0.75s tolerance. Off-grid material (rubato, ambient)
        // has no confident sections and simply keeps its structural/fallback points.
        fun snap(analysis: TrackAnalysis, positionSec: Double): Pair<Double, Boolean> {
            val section = analysis.beatSectionAt(positionSec.toFloat()) ?: return positionSec to false
            val latest = if (analysis === outgoing && durationSec > fadeSec * 2)
                durationSec - fadeSec - EOF_SAFETY_MARGIN_SEC else Double.POSITIVE_INFINITY
            val cands = section.snapCandidates((positionSec - 0.75).toFloat(), 1.5f)
                .filter { it.first >= 0f && it.first <= latest }
            if (cands.isEmpty()) return positionSec to false
            val best = cands.minByOrNull { (t, prio) -> prio * 10_000 + (kotlin.math.abs(t - positionSec) * 1000).toInt() }
                ?: return positionSec to false
            return if (kotlin.math.abs(best.first - positionSec) <= 0.75) best.first.toDouble() to true
                else positionSec to false
        }
        var snapped = false
        var finalOut = outAdjusted
        var finalIn = deepCueIntro
        if (outgoing != null) { val s = snap(outgoing, outAdjusted); if (s.second) { finalOut = s.first; snapped = true } }
        if (incoming != null) { val s = snap(incoming, deepCueIntro); if (s.second) { finalIn = s.first; snapped = true } }

        if (durationSec > fadeSec * 2) {
            val latestStart = durationSec - fadeSec - EOF_SAFETY_MARGIN_SEC
            if (finalOut > latestStart) {
                val resnapped = outgoing?.let { snap(it, latestStart) }
                finalOut = if (resnapped != null && resnapped.second && resnapped.first <= latestStart) resnapped.first
                    else latestStart.coerceAtLeast(durationSec * 0.4)
            }
        }
        val structureBased = outro != null || intro != null
        val reason = buildString {
            append(when {
                outro != null && intro != null -> "structure: outro→intro segments"
                outro != null -> "structure: outro segment, linear start"
                intro != null -> "structure: intro bed, duration fallback outro"
                else -> "no confident structure — duration-based fallback"
            })
            if (vocalAdjusted) append(", vocal-aware exit")
            if (snapped) append(", beat-snapped")
        }
        return TransitionPoints(finalOut, finalIn, fadeSec, structureBased, reason)
    }

    // ---------------------------------------------------------------
    // Transition quality prediction (P2-9) — scoring the mix BEFORE it plays
    // ---------------------------------------------------------------

    /** Predicted quality of one planned transition, 0..1, plus confidence in the evidence. */
    data class TransitionQuality(val score: Double, val confidence: Double)

    /**
     * How well this exact pair mixes at these exact points — orthogonal to feature similarity:
     * two tracks can be perfectly alike and still collide (lead vocals fighting through the
     * whole overlap). Components, all honestly degraded when evidence is missing:
     *  - vocal safety (0.40): voice×voice conflict integrated over 12 overlap samples,
     *    weighted by the quieter deck's gain at each moment
     *  - tempo lock (0.40): octave-folded local-BPM gap AT the mix positions; sustained
     *    blends demand a tight lock, short cuts forgive — we only do sustained blends today
     *  - harmony (0.20): Camelot compatibility, neutral when either key unknown
     *  - coverage multiplier: material actually available vs the fade length
     * Confidence reports evidence quality (beat grid strength, vocal measurement presence,
     * key confidence) — consumers may weigh the prediction accordingly.
     */
    fun transitionQuality(from: TrackAnalysis, to: TrackAnalysis, points: TransitionPoints): TransitionQuality {
        if (points.fadeSec <= 0.0 || points.outroStartSec < 0.0 || points.introStartSec < 0.0)
            return TransitionQuality(0.0, 0.0)
        val samples = 12
        var conflict = 0.0
        var vocalMeasured = 0
        for (i in 0 until samples) {
            val t = i.toDouble() / samples
            val outPos = (points.outroStartSec + t * points.fadeSec).toFloat()
            val inPos = (points.introStartSec + t * points.fadeSec).toFloat()
            val win = (points.fadeSec / samples).coerceAtLeast(0.25).toFloat()
            val ov = from.vocalRisk(outPos, outPos + win)
            val iv = to.vocalRisk(inPos, inPos + win)
            if (ov != null && iv != null) vocalMeasured++
            // equal-power gains of the plain blend at this moment
            val gOut = kotlin.math.cos(t * kotlin.math.PI / 2)
            val gIn = kotlin.math.sin(t * kotlin.math.PI / 2)
            conflict += (ov?.toDouble() ?: 0.3) * (iv?.toDouble() ?: 0.3) * minOf(gOut, gIn)
        }
        val vocalSafety = (1.0 - 2.0 * conflict / samples).coerceIn(0.0, 1.0)
        val bpmA = from.localBpm((points.outroStartSec + points.fadeSec * 0.35).toFloat())
            ?: from.localBpm(points.outroStartSec.toFloat()) ?: from.bpm
        val bpmB = to.localBpm((points.introStartSec + points.fadeSec * 0.5).toFloat())
            ?: to.localBpm(points.introStartSec.toFloat()) ?: to.bpm
        val tempo = if (bpmA != null && bpmB != null && bpmA > 0 && bpmB > 0) {
            val a = bpmA.toDouble(); val b = bpmB.toDouble()
            val gap = minOf(kotlin.math.abs(a - b), kotlin.math.abs(a - b * 2), kotlin.math.abs(a - b * 0.5)) / a
            (1.0 - gap / 0.12).coerceIn(0.0, 1.0)
        } else 0.4
        val outE = from.localEnergyNorm(points.outroStartSec.toFloat()) ?: normalizeEnergy(from.energyDb)
        val inE = to.localEnergyNorm(points.introStartSec.toFloat()) ?: normalizeEnergy(to.energyDb)
        val energyFlow = (1.0 - kotlin.math.abs(outE - inE)).coerceIn(0.0, 1.0)
        val harmony = keyCompatibility(from.keyTonic, from.keyMinor, to.keyTonic, to.keyMinor)
        val availOut = (from.durationSec - points.outroStartSec).coerceAtLeast(0.0)
        val availIn = (to.durationSec - points.introStartSec).coerceAtLeast(0.0)
        val coverage = (minOf(availOut, availIn) / points.fadeSec).coerceIn(0.0, 1.0)
        val score = (tempo * 0.35 + vocalSafety * 0.35 + energyFlow * 0.15 + harmony * 0.15) * coverage
        val gridConf = minOf(
            from.beatSectionAt(points.outroStartSec.toFloat())?.confidence ?: 0f,
            to.beatSectionAt(points.introStartSec.toFloat())?.confidence ?: 0f).toDouble()
        val keyConf = if (from.keyTonic >= 0 && to.keyTonic >= 0)
            minOf(from.keyConfidence, to.keyConfidence).toDouble() else 0.0
        val confidence = (gridConf * 0.45 + (vocalMeasured.toDouble() / samples) * 0.40 + keyConf * 0.15)
            .coerceIn(0.0, 1.0)
        return TransitionQuality(score.coerceIn(0.0, 1.0), confidence)
    }
}
