package cord.kasane.music.automix

import cord.kasane.music.analysis.TrackAnalysis
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Transition tool selection and execution math — pure shared, no platform types.
 * Kasane executes a small honest toolkit rather than a catalog: three tools cover the
 * realistic cases (concept informed by the Sona reference study — implementation ours):
 *
 *  - CROSSFADE: the default sustained blend, equal-power — right when grooves are compatible
 *  - BEAT_CUT: a fast cut on the beat — right when tempos cannot be synced: blending two
 *    unsyncable grooves for eight seconds is the worst audible outcome, a clean cut is honest
 *  - ECHO_OUT: the outgoing vocal ducks early and rings out through a beat-synced feedback
 *    echo — right when two lead vocals would otherwise fight through the whole overlap
 *
 * Selection rules use LOCAL tempo at the mix positions and the measured vocal sections,
 * never whole-track averages; anything unmeasurable degrades toward the plain crossfade,
 * which needs no grid and no tempo knowledge at all.
 */
object AutomixTools {

    fun measuredMatchPercent(from: TrackAnalysis?, to: TrackAnalysis?, score: Double): Int? =
        if (from == null || to == null || !score.isFinite() ||
            from.durationSec <= 0f || to.durationSec <= 0f ||
            from.energyDb <= -65f || to.energyDb <= -65f) null
        else kotlin.math.round(score * 100).toInt().coerceIn(0, 100)

    enum class TransitionTool {
        CROSSFADE,
        BEAT_CUT,
        ECHO_OUT;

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

    /**
     * Queue-row transition explainability snapshot (P2-10 + #336): carried per queued item so both
     * Android and Compose Desktop render honest, jargon-free BPM, % Match, transition-tool badges,
     * and a plain-language tap-to-explain disclosure without duplicating logic.
     */
    data class QueueTransitionInfo(
        val tool: TransitionTool? = null,
        /** Pair compatibility percentage (0..100), or null when unmeasured. */
        val matchPercent: Int? = null,
        /** Measured incoming tempo in whole BPM; null when unanalyzed (never guessed). */
        val bpm: Int? = null,
        /** True when Smart Mix picked and appended this track automatically. */
        val autoAdded: Boolean = false,
        /** Measured outgoing tempo in whole BPM when known. */
        val outgoingBpm: Int? = null,
        /** Harmonic relationship when both keys were confidently detected. */
        val keyRelation: KeyRelation? = null,
        val outgoingKey: String? = null,
        val incomingKey: String? = null,
        /** Relative loudness/energy direction when both tracks were analyzed. */
        val energyRelation: EnergyRelation? = null,
        /** Active Smart Mix vibe title (e.g. "Night drive") when non-AUTO. */
        val vibeTitle: String? = null,
        /** Target transition duration in whole seconds (e.g. 6). */
        val fadeSeconds: Int? = null,
        /** True when subtle ±6% tempo-lock is active across the overlap. */
        val tempoSynced: Boolean = false,
        /** True when Automix/Smart Mix is active on this boundary but analysis is not ready yet. */
        val analysisPending: Boolean = false,
        /** Human-honest reason this boundary will NOT mix (window seeked past, geometry
         *  impossible, constraints empty, offline with no candidates). Null means the boundary
         *  is either mixable or not yet decided. When set, the badge shows the plain truth
         *  instead of pretending a transition is coming. */
        val noMixReason: String? = null,
    ) {
        val hasAnySignal: Boolean
            get() = autoAdded || analysisPending || tool != null || noMixReason != null ||
                (matchPercent != null && matchPercent > 0) || (bpm != null && bpm > 0)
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
            }
        } else null
        val needsAnalysis = mode == MixMode.AUTOMIX || mode == MixMode.SMART_MIX
        val pending = needsAnalysis && (outA == null || inA == null)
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
            fadeSeconds = kotlin.math.round(fadeSec).toInt().coerceAtLeast(1),
            tempoSynced = plan?.tempoSynced == true,
            analysisPending = pending,
        )
    }

    data class EchoPlan(
        /** Beat-synced delay time — one beat of the outgoing grid at the mix point. */
        val delayMs: Int,
        val feedback: Float,
        val mix: Float,
        /** One-pole lowpass coefficient inside the feedback loop — tails darken as they decay. */
        val damping: Float,
    )

    data class ExecutionPlan(
        val tool: TransitionTool,
        val reason: String,
        /** Speed for the incoming deck — pitch-preserving time-stretch, 1.0f = honest none. */
        val incomingSpeed: Float,
        val tempoSynced: Boolean,
        /** Loudness normalization linear scalar for the incoming deck, ramped over the fade. */
        val incomingGain: Float,
        /** Octave-folded relative tempo gap at the mix positions — observability evidence. */
        val tempoGapRel: Double,
        /** Voice×voice product over the first overlap seconds — observability evidence. */
        val vocalConflict: Float,
        val echo: EchoPlan?,
    )

    /** Octave-folded relative tempo gap: |a−b| minimized over b, 2b, b/2 — a half/double-time
     *  pair grooves together without any stretch. */
    fun foldedTempoGap(bpmA: Double, bpmB: Double): Double {
        if (bpmA <= 0 || bpmB <= 0) return 1.0
        val raw = abs(bpmA - bpmB) / bpmA
        val dbl = abs(bpmA - bpmB * 2) / bpmA
        val half = abs(bpmA - bpmB * 0.5) / bpmA
        return minOf(raw, dbl, half)
    }

    /**
     * Pitch-preserving speed for the incoming deck by the reference rule: stretch toward the
     * outgoing tempo, clamped to ±6%, applied ONLY when the post-stretch relative difference
     * is within 1% — a partial correction that leaves a bigger residual is worse than none
     * (it drifts instead of locking), so it honestly reports 1.0.
     */
    fun tempoSyncRatio(bpmA: Double, bpmB: Double): Pair<Float, Boolean> {
        if (bpmA <= 0 || bpmB <= 0) return 1.0f to false
        val folded = listOf(bpmB, bpmB * 2, bpmB / 2).minBy { abs(it - bpmA) }
        val needed = (bpmA / folded).coerceIn(0.94, 1.06)
        val residual = abs(folded * needed - bpmA) / bpmA
        return if (residual <= 0.01) needed.toFloat() to true else 1.0f to false
    }

    /**
     * Loudness normalization per transition: the incoming deck is gained toward the outgoing
     * track's integrated loudness, clamped ±6dB — the overlap must not jump in level, but the
     * listener's chosen listening level stays anchored on what they were already hearing.
     * Honest limit: loudness is whole-track integrated (BS.1770-ish) — per-section loudness
     * at the mix points does not exist in the analysis model.
     */
    fun loudnessIncomingGain(lufsOut: Float, lufsIn: Float): Float {
        if (lufsOut <= -69f || lufsIn <= -69f) return 1.0f
        val db = (lufsOut - lufsIn).coerceIn(-6f, 6f)
        return 10.0.pow(db / 20.0).toFloat()
    }

    /**
     * Select the tool for one pair at these points. Rules, first match wins:
     *  - no confident outgoing grid → CROSSFADE: a beat-accurate cut needs a grid, and the
     *    echo's tempo sync needs one too — the plain blend is the honest fallback
     *  - octave-folded tempo gap > 6% → BEAT_CUT: beyond the sync range the grooves can
     *    never lock; cutting on the phrase beat is what a DJ does instead of a trainwreck blend
     *  - voice×voice conflict across the overlap start ≥ 0.25×0.25 → ECHO_OUT: the outgoing
     *    voice leaves the stage early and rings out instead of fighting the incoming lead
     *  - otherwise → CROSSFADE
     */
    fun planExecution(from: TrackAnalysis?, to: TrackAnalysis?, points: TransitionPoints): ExecutionPlan {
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
        // A plausible whole-track BPM is not evidence of beat-lock at the cue points.
        val (speed, synced) = if (bpmA != null && bpmB != null && gridConf >= 0.45f && incomingGridConf >= 0.45f)
            tempoSyncRatio(bpmA.toDouble(), bpmB.toDouble()) else 1.0f to false
        val inGain = if (from != null && to != null)
            loudnessIncomingGain(from.lufsI, to.lufsI) else 1.0f

        val tool: TransitionTool
        val why: String
        when {
            // vocal conflict first: the duck needs no grid at all — the echo delay falls back
            // to a fixed musically-safe time on gridless material, so the tool stays reachable
            conflict >= 0.06f && (outVoice ?: 0f) >= 0.25f && (inVoice ?: 0f) >= 0.25f -> {
                tool = TransitionTool.ECHO_OUT; why = "vocal conflict %.2f — voice clears early".format(conflict) }
            from == null || to == null -> { tool = TransitionTool.CROSSFADE; why = "${if (to == null) "incoming" else "outgoing"} track not analyzed yet — plain blend" }
            gridConf < 0.45f -> { tool = TransitionTool.CROSSFADE; why = "no confident grid — plain blend" }
            gap > 0.06 -> { tool = TransitionTool.BEAT_CUT; why = "tempo gap %.1f%% beyond sync range".format(gap * 100) }
            else -> { tool = TransitionTool.CROSSFADE; why = "compatible grooves — sustained blend" }
        }
        val echo = if (tool == TransitionTool.ECHO_OUT) {
            val beatSec = if (bpmA != null && bpmA > 0) 60.0 / bpmA else 0.375
            EchoPlan(delayMs = (beatSec * 1000).toInt().coerceIn(150, 1200),
                feedback = 0.45f, mix = 0.5f, damping = 0.55f)
        } else null
        return ExecutionPlan(tool, why, speed, synced, inGain, gap, conflict, echo)
    }

    // ---------------------------------------------------------------
    // Gain envelopes in SECONDS — shapes per tool, pure functions
    // ---------------------------------------------------------------

    /** Outgoing direct gain at [elapsedSec] into the fade. */
    fun gainOut(tool: TransitionTool, elapsedSec: Double, fadeSec: Double): Double {
        val t = (elapsedSec / fadeSec).coerceIn(0.0, 1.0)
        return when (tool) {
            TransitionTool.CROSSFADE -> cos(t * PI / 2.0)
            // punchy cut: full for a few dozen ms (the beat lands), then out inside 0.25s —
            // long enough to avoid a click, short enough to read as a cut not a blend
            TransitionTool.BEAT_CUT -> when {
                elapsedSec < 0.03 -> 1.0
                elapsedSec >= 0.25 -> 0.0
                else -> 1.0 - (elapsedSec - 0.03) / 0.22
            }
            // the voice leaves early: duck to a quarter over the first 1.2s — the echo tail
            // (DSP, not this curve) carries the musical remainder of the outgoing groove
            TransitionTool.ECHO_OUT -> {
                val duck = if (elapsedSec >= 1.2) 0.25
                    else 1.0 - 0.75 * (1.0 - cos(elapsedSec / 1.2 * PI)) / 2.0
                duck * cos(t * PI / 2.0)
            }
        }
    }

    /** Incoming gain at [elapsedSec] into the fade (before the loudness scalar). */
    fun gainIn(tool: TransitionTool, elapsedSec: Double, fadeSec: Double): Double {
        val t = (elapsedSec / fadeSec).coerceIn(0.0, 1.0)
        return when (tool) {
            TransitionTool.BEAT_CUT -> (elapsedSec / 0.08).coerceIn(0.0, 1.0)
            else -> sin(t * PI / 2.0)
        }
    }
}
