package cord.kasane.music.neural

import cord.kasane.music.analysis.Segment
import cord.kasane.music.analysis.TrackAnalysis
import kotlin.math.abs

/** A bounded, evenly spaced sample of a stream whose duration may not be known yet. */
class MusicExcerpts(private val rate: Int = 22050) {
    private val size = rate * 3
    private val slots = Array(12) { FloatArray(size) }
    private val starts = IntArray(slots.size)
    private var count = 0
    private var stride = 1
    private var window = 0
    private var offset = 0
    val durationSec: Float get() = window * 3f + offset.toFloat() / rate

    fun feed(block: FloatArray) {
        for (sample in block) push(sample)
    }

    fun push(sample: Float) {
        if (window % stride == 0) {
            if (count == slots.size) {
                // Recycle discarded arrays instead of copying PCM or allocating on playback.
                for (i in 1 until count / 2) {
                    val spare = slots[i]
                    slots[i] = slots[2 * i]
                    slots[2 * i] = spare
                    starts[i] = starts[2 * i]
                }
                count /= 2
                stride *= 2
            }
            slots[count][offset] = sample
        }
        if (++offset == size) {
            if (window % stride == 0) starts[count++] = window * 3
            window++
            offset = 0
        }
    }

    fun select(dsp: TrackAnalysis): FloatArray? {
        val duration = durationSec
        if (duration < 6) return null
        val scores = FloatArray(count) { i ->
            val start = starts[i].toFloat()
            val end = start + 3
            val mid = start + 1.5f
            val section = dsp.structure.firstOrNull { mid >= it.startSec && mid < it.endSec }
            if (section?.kind == Segment.SILENCE || section?.label == Segment.LBL_SILENCE ||
                dsp.silence.any { it.startSec < end && it.endSec > start } ||
                (duration >= 24 && (start < 6 || mid < duration * .12f || mid > duration * .9f))
            ) return@FloatArray -1f
            // Reject long pauses even when a single transient gives the patch high peak energy.
            val pcm = slots[i]
            var active = 0
            for (part in 0 until 12) {
                var power = 0.0
                for (j in part * size / 12 until (part + 1) * size / 12) power += pcm[j] * pcm[j]
                if (power > size / 12.0 * 1e-5) active++
            }
            if (active < 9) return@FloatArray -1f
            val beat = dsp.beatSections.firstOrNull { mid in it.startSec..it.endSec }?.confidence ?: 0f
            // A short track has no spare windows; vocal activity alone is not evidence of speech.
            val intro = duration >= 24 && (section?.label == Segment.LBL_INTRO || mid < duration * .25f)
            val speechRisk = if (intro && beat < .4f) dsp.vocalRisk(start, end) ?: 0f else 0f
            if (speechRisk > .65f) return@FloatArray -1f
            active / 12f + beat * .18f - speechRisk * .4f +
                when (section?.label) {
                    Segment.LBL_BODY -> .35f
                    Segment.LBL_INTRO, Segment.LBL_OUTRO -> -.4f
                    else -> 0f
                }
        }
        val chosen = mutableListOf<Int>()
        for (target in listOf(.5f, .25f, .75f)) {
            val best = scores.indices.filter { i ->
                scores[i] >= 0 && chosen.all { abs(starts[it] - starts[i]) >= duration * .14f }
            }.maxByOrNull { scores[it] - 2 * abs((starts[it] + 1.5f) / duration - target) }
            if (best != null) chosen.add(best)
        }
        if (chosen.size < 2) return null
        return FloatArray(size * chosen.size).also { out ->
            chosen.sorted().forEachIndexed { n, i -> slots[i].copyInto(out, n * size) }
        }
    }
}
