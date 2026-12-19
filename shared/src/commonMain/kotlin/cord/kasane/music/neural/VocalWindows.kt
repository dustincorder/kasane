package cord.kasane.music.neural

import cord.kasane.music.analysis.VocalSection
import kotlin.math.max
import kotlin.math.min

/**
 * Bounded 16 kHz streaming collector for FireRedVAD AED during full-track decode.
 * Captures up to [INTRO_SEC] s from the start and the trailing [OUTRO_SEC] s in a ring buffer
 * (total <= ~3.8 MB) so Automix sees full-resolution vocal maps where transitions actually occur.
 */
class VocalWindows(private val inputRate: Int = 22050) {
    private val introCap = TARGET_RATE * INTRO_SEC
    private val outroCap = TARGET_RATE * OUTRO_SEC

    private val introBuf = FloatArray(introCap)
    private var introLen = 0

    private val outroRing = FloatArray(outroCap)
    private var outroWrite = 0
    private var outroFilled = 0
    private var totalOutSamples = 0L

    private val step = inputRate.toDouble() / TARGET_RATE
    private var phase = 0.0
    private var prevSample = 0f
    private var hasPrev = false

    fun feed(block: FloatArray) {
        if (block.isEmpty()) return
        if (inputRate == TARGET_RATE) {
            for (s in block) push16k(s)
            return
        }
        if (!hasPrev) {
            prevSample = block[0]
            hasPrev = true
            push16k(prevSample)
            phase += step
        }
        // Phase is indexed across the virtual stream starting at prevSample (index 0) and block[0..] (index 1..).
        // Step through block directly using fractional offset relative to current block start.
        var pos = phase - 1.0
        while (pos < block.size - 1) {
            val idx = pos.toInt()
            val frac = (pos - idx).toFloat()
            val s0 = if (idx < 0) prevSample else block[idx]
            val s1 = block[idx + 1]
            push16k(s0 + (s1 - s0) * frac)
            pos += step
        }
        phase = pos - (block.size - 1) + 1.0
        prevSample = block[block.size - 1]
    }

    private fun push16k(sample: Float) {
        if (introLen < introCap) {
            introBuf[introLen++] = sample
        }
        outroRing[outroWrite] = sample
        outroWrite = (outroWrite + 1) % outroCap
        if (outroFilled < outroCap) outroFilled++
        totalOutSamples++
    }

    fun intro16k(): FloatArray = introBuf.copyOf(introLen)

    /**
     * Returns `(offsetSec, pcm16k)` for the trailing portion not already covered by [intro16k],
     * or null if the track is shorter than or equal to [INTRO_SEC].
     */
    fun outro16k(totalDurationSec: Float): Pair<Float, FloatArray>? {
        val totalCapturedSec = totalOutSamples.toFloat() / TARGET_RATE
        val introDurSec = introLen.toFloat() / TARGET_RATE
        val actualDur = max(totalDurationSec, totalCapturedSec)
        if (actualDur <= introDurSec + 0.5f || outroFilled <= 0) return null

        val ordered = FloatArray(outroFilled)
        val startIdx = if (outroFilled < outroCap) 0 else outroWrite
        val firstPart = min(outroFilled, outroCap - startIdx)
        outroRing.copyInto(ordered, 0, startIdx, startIdx + firstPart)
        if (firstPart < outroFilled) {
            outroRing.copyInto(ordered, firstPart, 0, outroFilled - firstPart)
        }

        val ringStartSec = (actualDur - outroFilled.toFloat() / TARGET_RATE).coerceAtLeast(0f)
        if (ringStartSec >= introDurSec) {
            return ringStartSec to ordered
        }
        val trimSamples = ((introDurSec - ringStartSec) * TARGET_RATE).toInt().coerceIn(0, ordered.size)
        if (ordered.size - trimSamples < 400) return null
        return introDurSec to ordered.copyOfRange(trimSamples, ordered.size)
    }

    companion object {
        const val TARGET_RATE = 16_000
        const val INTRO_SEC = 24
        const val OUTRO_SEC = 36

        fun resampleTo16k(pcm: FloatArray, inputRate: Int): FloatArray {
            if (inputRate == TARGET_RATE || pcm.size < 2) return pcm
            val outLen = ((pcm.size.toLong() * TARGET_RATE) / inputRate).toInt().coerceAtLeast(1)
            val step = (pcm.size - 1).toDouble() / max(1, outLen - 1)
            return FloatArray(outLen) { i ->
                val pos = i * step
                val j = pos.toInt().coerceIn(0, pcm.size - 2)
                val frac = (pos - j).toFloat()
                pcm[j] + (pcm[j + 1] - pcm[j]) * frac
            }
        }

        /**
         * Replaces [existing] sections inside [measuredRanges] with [measured], preserving
         * any heuristic sections outside [measuredRanges] (e.g. mid-track on long songs).
         */
        fun mergeSections(
            existing: List<VocalSection>,
            measured: List<VocalSection>,
            measuredRanges: List<Pair<Float, Float>>,
        ): List<VocalSection> {
            if (measuredRanges.isEmpty()) return existing
            val kept = ArrayList<VocalSection>(existing.size + measured.size)
            for (sec in existing) {
                var fragments = listOf(sec)
                for ((mStart, mEnd) in measuredRanges) {
                    if (mEnd <= mStart) continue
                    val next = ArrayList<VocalSection>(fragments.size)
                    for (f in fragments) {
                        if (f.endSec <= mStart || f.startSec >= mEnd) {
                            next += f
                        } else {
                            if (f.startSec < mStart && mStart - f.startSec >= 0.25f) {
                                next += f.copy(endSec = mStart)
                            }
                            if (f.endSec > mEnd && f.endSec - mEnd >= 0.25f) {
                                next += f.copy(startSec = mEnd)
                            }
                        }
                    }
                    fragments = next
                }
                kept += fragments
            }
            kept += measured
            kept.sortBy { it.startSec }
            return kept
        }
    }
}
