package cord.kasane.music.automix

import cord.kasane.music.analysis.TrackAnalysis
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Transition tool selection and execution math — pure shared, no platform types.
 * Combines Kasane's local-tempo / vocal-section analysis with a Sona-inspired DJ toolkit:
 *
 *  - BASS_SWAP: matched-tempo club blend with sub-bass isolator swap + gentle LPF sweep
 *  - CROSSFADE: smooth equal-power blend for chill, rubato, or unanalyzed tracks
 *  - VOCAL_HANDOFF: holds the outgoing vocal until a pause while an instrumental intro leads
 *  - ECHO_OUT: outgoing vocal ducks early and rings out through a beat-synced dub echo tail
 *  - BEAT_CUT: fast 1–2 beat cut when grooves cannot sync
 *  - FILTER_SWEEP: high-pass tension riser on energy lifts or resonant LPF echo wash on drops
 *  - VINYL_BRAKE: turntable deceleration + LPF sweep on sharp high-to-low energy & tempo drops
 */
object AutomixTools {

    private fun fmt1(v: Double): String {
        val t = (v * 10.0).roundToLong()
        val sign = if (t < 0) "-" else ""
        val a = abs(t)
        return "$sign${a / 10}.${a % 10}"
    }

    private fun fmt2(v: Double): String {
        val h = (v * 100.0).roundToLong()
        val sign = if (h < 0) "-" else ""
        val a = abs(h)
        val frac = (a % 100).toString().padStart(2, '0')
        return "$sign${a / 100}.$frac"
    }

    fun measuredMatchPercent(from: TrackAnalysis?, to: TrackAnalysis?, score: Double): Int? =
        if (from == null || to == null || !score.isFinite() ||
            from.durationSec <= 0f || to.durationSec <= 0f ||
            from.energyDb <= -65f || to.energyDb <= -65f) null
        else kotlin.math.round(score * 100).toInt().coerceIn(0, 100)

    enum class TransitionTool {
        BASS_SWAP,
        CROSSFADE,
        VOCAL_HANDOFF,
        ECHO_OUT,
        BEAT_CUT,
        FILTER_SWEEP,
        VINYL_BRAKE;

        companion object {
            fun fromNameOrNull(raw: String?): TransitionTool? =
                raw?.let { entries.firstOrNull { e -> e.name == it } }
        }
    }

    enum class KeyRelation { SAME_KEY, COMPATIBLE_KEY, CONTRASTING_KEY }
    enum class EnergyRelation { STEADY, BUILDING, COOLING }

    private val PITCH_NAMES = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")

    fun formatKeyName(tonic: Int, minor: Boolean): String? =
        if (tonic in 0..11) "${PITCH_NAMES[tonic]} ${if (minor) "minor" else "major"}" else null

    /** Heuristic prediction inspired by nx-d1frnt/Sona's TransitionQualityEvaluator.
     *  Confidence reflects local analysis coverage (rhythm, vocals, key), not a listening rating. */
    data class TransitionQuality(val scorePercent: Int, val confidencePercent: Int)

    /**
     * Queue-row transition explainability snapshot (P2-10 + #336): carried per queued item so both
     * Android and Compose Desktop render honest, jargon-free BPM, % Match, transition-tool badges,
     * and a plain-language tap-to-explain disclosure without duplicating logic.
     */
    data class QueueTransitionInfo(
        val tool: TransitionTool? = null,
        val matchPercent: Int? = null,
        val bpm: Int? = null,
        val autoAdded: Boolean = false,
        val outgoingBpm: Int? = null,
        val keyRelation: KeyRelation? = null,
        val outgoingKey: String? = null,
        val incomingKey: String? = null,
        val energyRelation: EnergyRelation? = null,
        val vibeTitle: String? = null,
        val fadeSeconds: Int? = null,
        val tempoSynced: Boolean = false,
        val analysisPending: Boolean = false,
        val noMixReason: String? = null,
        val predictedTransitionPercent: Int? = null,
        val confidencePercent: Int? = null,
    ) {
        val hasAnySignal: Boolean
            get() = autoAdded || analysisPending || tool != null || noMixReason != null ||
                (matchPercent != null && matchPercent > 0) || (bpm != null && bpm > 0)
    }

    /** Evaluates predicted transition quality & analysis confidence across 12 samples of the overlap. */
    fun evaluateTransitionQuality(
        from: TrackAnalysis,
        to: TrackAnalysis,
        plan: ExecutionPlan,
        outStartSec: Double? = null,
        inStartSec: Double? = null,
    ): TransitionQuality {
        val effFade = plan.effectiveFadeSec.coerceAtLeast(0.0)
        if (effFade <= 0.0 || from.durationSec <= 0f || to.durationSec <= 0f ||
            !plan.outgoingSpeed.isFinite() || plan.outgoingSpeed <= 0f ||
            !plan.incomingSpeed.isFinite() || plan.incomingSpeed <= 0f
        ) return TransitionQuality(0, 0)

        val mixOut = (outStartSec ?: (from.durationSec - effFade).coerceAtLeast(0.0)).coerceIn(0.0, from.durationSec.toDouble())
        val cueIn = (inStartSec ?: 0.0).coerceIn(0.0, to.durationSec.toDouble())
        val outBpm = (from.localBpm(mixOut.toFloat()) ?: from.bpm)?.times(plan.outgoingSpeed)
        val inBpm = (to.localBpm(cueIn.toFloat()) ?: to.bpm)?.times(plan.incomingSpeed)
        val validTempo = outBpm != null && inBpm != null && outBpm.isFinite() && inBpm.isFinite() && outBpm > 0f && inBpm > 0f
        val gap = if (validTempo) {
            minOf(abs(outBpm!! - inBpm!!), abs(outBpm - inBpm * 2f), abs(outBpm - inBpm * 0.5f)) / outBpm
        } else 1f
        val tempoTolerance = when (plan.tool) {
            TransitionTool.BEAT_CUT, TransitionTool.ECHO_OUT, TransitionTool.VINYL_BRAKE -> 0.40f
            else -> 0.12f
        }
        val tempo = if (validTempo) (1f - gap / tempoTolerance).coerceIn(0f, 1f) else 0.3f

        var conflict = 0f
        var knownVocals = 0
        val samples = 12
        for (i in 0 until samples) {
            val progress = i.toFloat() / samples
            val elapsed = effFade * progress
            val window = (effFade / samples).coerceAtLeast(0.05)
            val o0 = (mixOut + elapsed * plan.outgoingSpeed).toFloat()
            val i0 = (cueIn + elapsed * plan.incomingSpeed).toFloat()
            val outVoice = from.vocalRisk(o0, o0 + (window * plan.outgoingSpeed).toFloat())
            val inVoice = to.vocalRisk(i0, i0 + (window * plan.incomingSpeed).toFloat())
            if (outVoice != null && inVoice != null) knownVocals++
            var gOut = gainOut(plan.tool, elapsed, effFade, plan.handoffFraction).toFloat()
            val gIn = gainIn(plan.tool, elapsed, effFade, plan.handoffFraction).toFloat()
            if (plan.tool == TransitionTool.ECHO_OUT) {
                val dry = (1f - progress / 0.40f).coerceIn(0f, 1f)
                val echo = when {
                    progress < 0.20f -> progress / 0.20f * 0.60f
                    progress < 0.55f -> 0.60f
                    else -> 0.60f * ((1f - progress) / 0.45f).coerceIn(0f, 1f).let { it * it }
                }
                gOut *= (dry + echo).coerceAtMost(1f)
            }
            var sampleConflict = (outVoice ?: 0.5f) * (inVoice ?: 0.5f) * minOf(gOut, gIn)
            if (plan.vocalDucking && plan.tool != TransitionTool.ECHO_OUT) sampleConflict *= 0.85f
            conflict += sampleConflict
        }
        val vocalSafety = (1f - 2f * conflict / samples).coerceIn(0f, 1f)

        val harmony = if (from.keyConfidence >= 0.25f && to.keyConfidence >= 0.25f) {
            AutomixEngine.keyCompatibility(from.keyTonic, from.keyMinor, to.keyTonic, to.keyMinor).toFloat()
        } else 0.5f
        val isShortBridge = plan.tool in setOf(TransitionTool.BEAT_CUT, TransitionTool.ECHO_OUT, TransitionTool.VINYL_BRAKE)
        val effectiveHarmony = if (isShortBridge && harmony < 0.45f) harmony + (1f - harmony) * 0.55f else harmony

        val energyOk = from.energyDb > -65f && to.energyDb > -65f
        val energy = if (energyOk) (1f - abs(to.energyDb - from.energyDb) / 14f).coerceIn(0f, 1f) else 0.5f

        val availOut = (from.durationSec - mixOut) / plan.outgoingSpeed
        val availIn = (to.durationSec - cueIn) / plan.incomingSpeed
        val coverage = (minOf(availOut, availIn) / effFade).toFloat().coerceIn(0f, 1f)

        val score = ((tempo * 0.35f + vocalSafety * 0.35f + energy * 0.15f + effectiveHarmony * 0.15f) * coverage)
            .coerceIn(0f, 1f)
        val outGridConf = from.beatSectionAt(mixOut.toFloat())?.confidence ?: 0f
        val inGridConf = to.beatSectionAt(cueIn.toFloat())?.confidence ?: 0f
        val rhythmConf = minOf(outGridConf, inGridConf).coerceIn(0f, 1f)
        val keyConf = if (from.keyConfidence >= 0.25f && to.keyConfidence >= 0.25f) minOf(from.keyConfidence, to.keyConfidence).coerceIn(0f, 1f) else 0f
        val confidence = (rhythmConf * 0.45f + (knownVocals.toFloat() / samples) * 0.40f + keyConf * 0.15f)
            .coerceIn(0f, 1f)
        return TransitionQuality((score * 100f).roundToInt().coerceIn(0, 100), (confidence * 100f).roundToInt().coerceIn(0, 100))
    }

    /** Assembles a complete, honest [QueueTransitionInfo] from the pair analyses and execution plan. */
    fun buildQueueTransitionInfo(
        outA: TrackAnalysis?,
        inA: TrackAnalysis?,
        plan: ExecutionPlan?,
        matchPercent: Int?,
        autoAdded: Boolean,
        mode: MixMode,
        vibe: SmartMixVibe = SmartMixVibe.AUTO,
        fadeSec: Double = 6.0,
        points: TransitionPoints? = null,
    ): QueueTransitionInfo {
        val outBpm = outA?.bpm?.takeIf { it > 0f }?.let { kotlin.math.round(it).toInt() }
        val inBpm = inA?.bpm?.takeIf { it > 0f }?.let { kotlin.math.round(it).toInt() }
        val outKey = outA?.takeIf { it.keyConfidence >= 0.35f }?.let { formatKeyName(it.keyTonic, it.keyMinor) }
        val inKey = inA?.takeIf { it.keyConfidence >= 0.35f }?.let { formatKeyName(it.keyTonic, it.keyMinor) }
        val keyRel = if (outKey != null && inKey != null && outA != null && inA != null) {
            val kScore = AutomixEngine.keyCompatibility(outA.keyTonic, outA.keyMinor, inA.keyTonic, inA.keyMinor)
            when {
                outA.keyTonic == inA.keyTonic && outA.keyMinor == inA.keyMinor -> KeyRelation.SAME_KEY
                kScore >= 0.70 -> KeyRelation.COMPATIBLE_KEY
                else -> KeyRelation.CONTRASTING_KEY
            }
        } else null
        val energyRel = if (outA != null && inA != null && outA.energyDb > -65f && inA.energyDb > -65f) {
            val diff = inA.energyDb - outA.energyDb
            when {
                abs(diff) <= 3.5f -> EnergyRelation.STEADY
                diff > 3.5f -> EnergyRelation.BUILDING
                else -> EnergyRelation.COOLING
            }
        } else null
        val vibeLabel = if (mode == MixMode.SMART_MIX && vibe != SmartMixVibe.AUTO) {
            when (vibe) {
                SmartMixVibe.AUTO -> null
                SmartMixVibe.HIGH_ENERGY -> "High energy"
                SmartMixVibe.CHILL -> "Chill"
                SmartMixVibe.INSTRUMENTAL -> "Instrumental"
                SmartMixVibe.NIGHT_DRIVE -> "Night drive"
                SmartMixVibe.ENERGY_ARC -> "Energy arc"
                SmartMixVibe.WORKOUT -> "Workout"
            }
        } else null
        val needsAnalysis = mode == MixMode.AUTOMIX || mode == MixMode.SMART_MIX
        val pending = needsAnalysis && (outA == null || inA == null)
        val effFade = plan?.effectiveFadeSec?.takeIf { it > 0.0 } ?: fadeSec
        val quality = if (outA != null && inA != null && plan != null) {
            evaluateTransitionQuality(outA, inA, plan, points?.outroStartSec, points?.introStartSec)
        } else null
        return QueueTransitionInfo(
            tool = plan?.tool,
            matchPercent = matchPercent,
            bpm = inBpm,
            autoAdded = autoAdded,
            outgoingBpm = outBpm,
            keyRelation = keyRel,
            outgoingKey = outKey,
            incomingKey = inKey,
            energyRelation = energyRel,
            vibeTitle = vibeLabel,
            fadeSeconds = kotlin.math.round(effFade).toInt().coerceAtLeast(1),
            tempoSynced = plan?.tempoSynced == true,
            analysisPending = pending,
            predictedTransitionPercent = quality?.scorePercent,
            confidencePercent = quality?.confidencePercent,
        )
    }

    data class EchoPlan(
        val delayMs: Int,
        val feedback: Float,
        val mix: Float,
        val damping: Float,
    )

    data class ExecutionPlan(
        val tool: TransitionTool,
        val reason: String,
        val incomingSpeed: Float,
        val tempoSynced: Boolean,
        val incomingGain: Float,
        val tempoGapRel: Double,
        val vocalConflict: Float,
        val echo: EchoPlan?,
        val vocalDucking: Boolean = false,
        val handoffFraction: Float = 0.5f,
        val effectiveFadeSec: Double = 0.0,
        val outgoingSpeed: Float = 1.0f,
        val energyLift: Boolean = false,
    )

    /** Octave-folded relative tempo gap: |a−b| minimized over b, 2b, b/2. */
    fun foldedTempoGap(bpmA: Double, bpmB: Double): Double {
        if (bpmA <= 0 || bpmB <= 0) return 1.0
        val raw = abs(bpmA - bpmB) / bpmA
        val dbl = abs(bpmA - bpmB * 2) / bpmA
        val half = abs(bpmA - bpmB * 0.5) / bpmA
        return minOf(raw, dbl, half)
    }

    /**
     * Pitch-preserving speed for the incoming deck: stretch toward the outgoing tempo,
     * clamped to ±6%, applied ONLY when the post-stretch residual is within 1%.
     */
    fun tempoSyncRatio(bpmA: Double, bpmB: Double): Pair<Float, Boolean> {
        if (bpmA <= 0 || bpmB <= 0) return 1.0f to false
        val folded = listOf(bpmB, bpmB * 2, bpmB / 2).minBy { abs(it - bpmA) }
        val needed = (bpmA / folded).coerceIn(0.94, 1.06)
        val residual = abs(folded * needed - bpmA) / bpmA
        return if (residual <= 0.01) needed.toFloat() to true else 1.0f to false
    }

    /**
     * Bidirectional tempo sync (Sona `computeTempoSyncRatios`): splits the gap geometrically
     * across both decks (`target = sqrt(bpmA * foldedB)`), each clamped to ±[maxShift],
     * doubling the lockable range to ~±12% with half the stretch artifact.
     */
    fun tempoSyncPair(bpmA: Double, bpmB: Double, maxShift: Double = 0.06): Triple<Float, Float, Boolean> {
        if (bpmA <= 0 || bpmB <= 0 || maxShift <= 0.0) return Triple(1.0f, 1.0f, false)
        val folded = listOf(bpmB, bpmB * 2, bpmB / 2).minBy { abs(it - bpmA) }
        val target = kotlin.math.sqrt(bpmA * folded)
        val minR = 1.0 - maxShift
        val maxR = 1.0 + maxShift
        val outR = (target / bpmA).coerceIn(minR, maxR)
        val inR = (target / folded).coerceIn(minR, maxR)
        val residual = abs(bpmA * outR - folded * inR) / (bpmA * outR)
        return if (residual <= 0.01) Triple(outR.toFloat(), inR.toFloat(), true) else Triple(1.0f, 1.0f, false)
    }

    /** Loudness normalization per transition toward outgoing track's integrated loudness, clamped ±6 dB. */
    fun loudnessIncomingGain(lufsOut: Float, lufsIn: Float): Float {
        if (lufsOut <= -69f || lufsIn <= -69f) return 1.0f
        val db = (lufsOut - lufsIn).coerceIn(-6f, 6f)
        return 10.0.pow(db / 20.0).toFloat()
    }

    private fun quantizeToEvenBars(targetSec: Double, bpm: Double, minSec: Double, maxSec: Double): Double {
        if (!bpm.isFinite() || bpm <= 0.0 || maxSec < minSec) return targetSec
        val twoBarsSec = (60.0 / bpm) * 8.0
        val pairs = (targetSec / twoBarsSec).roundToInt().coerceAtLeast(1)
        return (pairs * twoBarsSec).coerceIn(minSec, maxSec)
    }

    /**
     * Selects the DJ transition tool and execution parameters for [from] → [to] at [points].
     * Uses calibrated 0.45f rhythm confidence for tool selection, 0.65f for tempo-sync,
     * and never gates vocal/echo exits behind an incoming beat grid.
     */
    fun planExecution(
        from: TrackAnalysis?,
        to: TrackAnalysis?,
        points: TransitionPoints,
        previousTool: TransitionTool? = null,
    ): ExecutionPlan {
        val bpmA = from?.let { it.localBpm(points.outroStartSec.toFloat()) ?: it.bpm }
        val bpmB = to?.let { it.localBpm(points.introStartSec.toFloat()) ?: it.bpm }
        val gap = if (bpmA != null && bpmB != null)
            foldedTempoGap(bpmA.toDouble(), bpmB.toDouble()) else 0.0
        val outVoice = from?.vocalRisk(points.outroStartSec.toFloat(),
            (points.outroStartSec + 3.0).toFloat())
        val inVoice = to?.vocalRisk(points.introStartSec.toFloat(),
            (points.introStartSec + 3.0).toFloat())
        val conflict = if (outVoice != null && inVoice != null) outVoice * inVoice else 0f
        val gridConf = from?.beatSectionAt(points.outroStartSec.toFloat())?.confidence ?: 0f
        val incomingGridConf = to?.beatSectionAt(points.introStartSec.toFloat())?.confidence ?: 0f

        val (outSpeed, inSpeed, synced) = if (bpmA != null && bpmB != null && gridConf >= 0.65f && incomingGridConf >= 0.65f)
            tempoSyncPair(bpmA.toDouble(), bpmB.toDouble()) else Triple(1.0f, 1.0f, false)
        val inGain = if (from != null && to != null)
            loudnessIncomingGain(from.lufsI, to.lufsI) else 1.0f

        val outEnergy = from?.let { AutomixEngine.normalizeEnergy(it.energyDb) } ?: 0.5
        val inEnergy = to?.let { AutomixEngine.normalizeEnergy(it.energyDb) } ?: 0.5
        val energyDeltaDb = if (from != null && to != null) to.energyDb - from.energyDb else 0f
        val harshKeyClash = from != null && to != null &&
            from.keyTonic >= 0 && to.keyTonic >= 0 &&
            minOf(from.keyConfidence, to.keyConfidence) >= 0.55f &&
            AutomixEngine.keyCompatibility(from.keyTonic, from.keyMinor, to.keyTonic, to.keyMinor) <= 0.35

        val beatCutEligible = points.structureBased &&
            bpmA != null && bpmB != null && bpmA >= 115f && bpmB >= 115f &&
            outEnergy >= 0.70 && inEnergy >= 0.70 &&
            minOf(gridConf, incomingGridConf) >= 0.75f &&
            (outVoice ?: 0f) < 0.35f && (inVoice ?: 0f) < 0.35f

        var tool: TransitionTool
        var why: String
        var handoff = 0.5f

        when {
            from == null || to == null -> {
                tool = TransitionTool.CROSSFADE
                why = "${if (to == null) "incoming" else "outgoing"} track not analyzed yet — plain blend"
            }
            minOf(gridConf, incomingGridConf) < 0.55f -> {
                tool = TransitionTool.CROSSFADE
                why = "no confident grid — smooth blend"
            }
            // 1. Vocal Handoff: preserve outgoing vocal until a vocal pause while instrumental intro enters.
            (outVoice ?: 0f) >= 0.35f && (inVoice ?: 1f) < 0.25f && gap <= 0.12 &&
                run {
                    val pauseSec = (1..10).map { points.outroStartSec + it * 0.5 }.firstOrNull { pos ->
                        (from.vocalRisk(pos.toFloat(), (pos + 1.0).toFloat()) ?: 1f) < 0.20f
                    }
                    if (pauseSec != null && points.fadeSec > 0.5) {
                        handoff = ((pauseSec - points.outroStartSec) / points.fadeSec).toFloat().coerceIn(0.20f, 0.70f)
                        true
                    } else false
                } -> {
                tool = TransitionTool.VOCAL_HANDOFF
                why = "outgoing vocal clears into instrumental intro"
            }
            // 2. Vinyl Brake: sharp drop from high energy to chill across a wide tempo gap.
            outEnergy >= 0.65 && inEnergy <= 0.48 && gap > 0.15 -> {
                tool = TransitionTool.VINYL_BRAKE
                why = "high-to-chill tempo drop (${fmt1(gap * 100)}%) — turntable brake"
            }
            // 3. Echo Out: two active vocals fighting, or harsh key clash.
            (outVoice ?: 0f) >= 0.35f && (inVoice ?: 0f) >= 0.35f -> {
                tool = TransitionTool.ECHO_OUT
                why = "vocal conflict ${fmt2(conflict.toDouble())} — voice clears early"
            }
            gap > (if (synced) 0.11 else 0.08) && beatCutEligible -> {
                tool = TransitionTool.BEAT_CUT
                why = "tempo gap ${fmt1(gap * 100)}% beyond sync range"
            }
            gap > (if (synced) 0.11 else 0.08) && outEnergy < 0.56 && inEnergy < 0.56 &&
                (outVoice ?: 0f) < 0.35f && (inVoice ?: 0f) < 0.35f -> {
                tool = TransitionTool.CROSSFADE
                why = "calm tempo shift (${fmt1(gap * 100)}%) — silky blend"
            }
            gap > (if (synced) 0.11 else 0.08) || harshKeyClash -> {
                tool = TransitionTool.ECHO_OUT
                why = if (harshKeyClash) "contrasting keys — echo bridge"
                else "tempo gap ${fmt1(gap * 100)}% — echo out"
            }
            abs(energyDeltaDb) >= 3.5f -> {
                tool = TransitionTool.FILTER_SWEEP
                why = if (energyDeltaDb > 0f) "energy lift (+${fmt1(energyDeltaDb.toDouble())} dB) — riser sweep"
                else "energy cool (${fmt1(energyDeltaDb.toDouble())} dB) — filter wash"
            }
            outEnergy < 0.48 && inEnergy < 0.52 -> {
                tool = TransitionTool.CROSSFADE
                why = "chill compatible grooves — silky blend"
            }
            else -> {
                tool = TransitionTool.BASS_SWAP
                why = "matched grooves — bass swap"
            }
        }

        // Variety: avoid repeating the exact same bridge tool back-to-back when another fits cleanly.
        if (previousTool != null && tool == previousTool && from != null && to != null) {
            when (tool) {
                TransitionTool.BASS_SWAP -> {
                    tool = TransitionTool.FILTER_SWEEP
                    why = "varied matched blend — filter sweep"
                }
                TransitionTool.ECHO_OUT -> if (beatCutEligible) {
                    tool = TransitionTool.BEAT_CUT
                    why = "varied tempo bridge — beat cut"
                }
                else -> Unit
            }
        }

        // Sona choosePlan quality guard: when a long blend scores poorly due to vocal overlap,
        // swap cleanly to ECHO_OUT instead of muddying two active lead vocals.
        if (from != null && to != null && tool in setOf(TransitionTool.BASS_SWAP, TransitionTool.FILTER_SWEEP) &&
            (outVoice ?: 0f) >= 0.28f && (inVoice ?: 0f) >= 0.28f &&
            AutomixEngine.transitionQuality(from, to, points).score < 0.42
        ) {
            tool = TransitionTool.ECHO_OUT
            why = "vocal overlap — echo out for clarity"
        }

        val beatSec = if (bpmA != null && bpmA > 0) 60.0 / bpmA else 0.5
        val baseFade = points.fadeSec.coerceIn(1.0, 12.0)
        val effFade = when (tool) {
            TransitionTool.BEAT_CUT -> (beatSec * 2.0).coerceIn(1.0, 2.0)
            TransitionTool.ECHO_OUT -> (beatSec * 8.0).coerceIn(3.5, 5.5)
            TransitionTool.VINYL_BRAKE -> (beatSec * 6.0).coerceIn(3.5, 4.5)
            else -> if (bpmA != null && minOf(gridConf, incomingGridConf) >= 0.55f)
                quantizeToEvenBars(baseFade, bpmA.toDouble() * 1.0, 2.5, 12.0) else baseFade
        }

        val noStretch = tool in setOf(TransitionTool.ECHO_OUT, TransitionTool.BEAT_CUT, TransitionTool.VINYL_BRAKE)
        val finalOutSpeed = if (noStretch) 1.0f else outSpeed
        val finalInSpeed = if (noStretch) 1.0f else inSpeed
        val finalSynced = !noStretch && synced

        val overlapOutVoice = from?.vocalRisk(points.outroStartSec.toFloat(), (points.outroStartSec + effFade).toFloat())
        val overlapInVoice = to?.vocalRisk(points.introStartSec.toFloat(), (points.introStartSec + effFade).toFloat())
        val vocalDucking = (overlapOutVoice ?: 0f) >= 0.28f && (overlapInVoice ?: 0f) >= 0.28f &&
            tool !in setOf(TransitionTool.ECHO_OUT, TransitionTool.BEAT_CUT)

        val echo = if (tool == TransitionTool.ECHO_OUT || tool == TransitionTool.FILTER_SWEEP) {
            val delayMs = (beatSec * 1000.0).toInt().coerceIn(150, 1200)
            EchoPlan(
                delayMs = delayMs,
                feedback = if (tool == TransitionTool.ECHO_OUT) 0.48f else 0.34f,
                mix = if (tool == TransitionTool.ECHO_OUT) 0.52f else 0.28f,
                damping = 0.55f,
            )
        } else null

        return ExecutionPlan(
            tool = tool,
            reason = why,
            incomingSpeed = finalInSpeed,
            tempoSynced = finalSynced,
            incomingGain = inGain,
            tempoGapRel = gap,
            vocalConflict = conflict,
            echo = echo,
            vocalDucking = vocalDucking,
            handoffFraction = handoff,
            effectiveFadeSec = effFade,
            outgoingSpeed = finalOutSpeed,
            energyLift = energyDeltaDb >= 0f,
        )
    }

    // ---------------------------------------------------------------
    // Gain envelopes in SECONDS — shapes per tool, pure functions
    // ---------------------------------------------------------------

    /** Outgoing direct gain at [elapsedSec] into the fade. */
    fun gainOut(tool: TransitionTool, elapsedSec: Double, fadeSec: Double, handoffFraction: Float = 0.5f): Double {
        val safeFade = fadeSec.coerceAtLeast(0.1)
        val t = (elapsedSec / safeFade).coerceIn(0.0, 1.0)
        return when (tool) {
            TransitionTool.CROSSFADE -> cos(t * PI / 2.0)
            TransitionTool.BASS_SWAP -> if (t < 0.45) 1.0 - t / 0.45 * 0.12
                else (0.88 * cos(((t - 0.45) / 0.55).coerceIn(0.0, 1.0) * PI / 2.0)).coerceAtLeast(0.0)
            TransitionTool.FILTER_SWEEP -> if (t < 0.48) 1.0 - t / 0.48 * 0.15
                else (0.85 * (1.0 - ((t - 0.48) / 0.52).coerceIn(0.0, 1.0)).pow(2.0)).coerceAtLeast(0.0)
            TransitionTool.VOCAL_HANDOFF -> {
                val boundary = handoffFraction.toDouble().coerceIn(0.15, 0.70)
                val exit = ((t - boundary) / 0.22).coerceIn(0.0, 1.0)
                cos(exit * PI / 2.0).coerceAtLeast(0.0)
            }
            TransitionTool.VINYL_BRAKE -> if (t < 0.62) 1.0 - (t / 0.62) * 0.12
                else (0.88 * (1.0 - ((t - 0.62) / 0.38).coerceIn(0.0, 1.0)).pow(2.0)).coerceAtLeast(0.0)
            TransitionTool.BEAT_CUT -> when {
                elapsedSec < 0.03 -> 1.0
                elapsedSec >= 0.25 -> 0.0
                else -> 1.0 - (elapsedSec - 0.03) / 0.22
            }
            TransitionTool.ECHO_OUT -> {
                val duckDur = (safeFade * 0.30).coerceIn(1.5, 2.4)
                val duck = if (elapsedSec >= duckDur) 0.35
                    else 1.0 - 0.65 * (1.0 - cos(elapsedSec / duckDur * PI)) / 2.0
                duck * cos(t * PI / 2.0)
            }
        }
    }

    /** Incoming gain at [elapsedSec] into the fade (before the loudness scalar). */
    fun gainIn(tool: TransitionTool, elapsedSec: Double, fadeSec: Double, handoffFraction: Float = 0.5f): Double {
        val safeFade = fadeSec.coerceAtLeast(0.1)
        val t = (elapsedSec / safeFade).coerceIn(0.0, 1.0)
        return when (tool) {
            TransitionTool.BEAT_CUT -> (elapsedSec / 0.08).coerceIn(0.0, 1.0)
            TransitionTool.BASS_SWAP -> when {
                t < 0.44 -> sin(t / 0.44 * PI / 2.0) * 0.84
                t < 0.54 -> 0.84 + (t - 0.44) / 0.10 * 0.16
                else -> 1.0
            }
            TransitionTool.FILTER_SWEEP -> when {
                t < 0.45 -> (t / 0.45) * 0.72
                t < 0.52 -> 0.72 + (t - 0.45) / 0.07 * 0.28
                else -> 1.0
            }
            TransitionTool.VOCAL_HANDOFF -> {
                val boundary = handoffFraction.toDouble().coerceIn(0.15, 0.70)
                if (t < boundary) 0.12 * (t / boundary)
                else 0.12 + 0.88 * sin(((t - boundary) / (1.0 - boundary)) * PI / 2.0)
            }
            TransitionTool.VINYL_BRAKE -> if (t < 0.60) (t / 0.60) * 0.45
                else 0.45 + ((t - 0.60) / 0.40) * 0.55
            TransitionTool.ECHO_OUT -> {
                val out = gainOut(tool, elapsedSec, safeFade, handoffFraction)
                kotlin.math.sqrt((1.0 - out * out).coerceAtLeast(0.0))
            }
            else -> sin(t * PI / 2.0)
        }
    }
}
