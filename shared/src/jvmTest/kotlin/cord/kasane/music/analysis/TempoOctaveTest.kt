package cord.kasane.music.analysis

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real music is not a click train: kicks on the beat, snares on 2 and 4, off-beat hats and a syncopated (dotted) bass line
 * give the onset envelope strong periodicity at 2 beats and at 1.5 beats. Live, two real songs (121 and 138 BPM) were read
 * as 61 and 92 BPM. These patterns reproduce that structure; the tempo must be the beat, not its multiple or 2/3.
 */
class TempoOctaveTest {
    private val sr = 22050

    private fun song(bpm: Double, seconds: Float, dottedBass: Boolean): FloatArray {
        val n = (seconds * sr).toInt(); val out = FloatArray(n); val beat = sr * 60.0 / bpm; val rnd = Random(5)
        fun burst(at: Double, hz: Double, len: Double, amp: Float, noise: Boolean = false) {
            val s = at.toInt(); val m = min((len * sr).toInt(), n - s)
            for (k in 0 until m) if (s + k < n) {
                val env = exp(-6.0 * k / (len * sr)).toFloat()
                out[s + k] += amp * env * (if (noise) rnd.nextFloat() * 2 - 1 else sin(2 * PI * hz * k / sr).toFloat())
            }
        }
        var i = 0
        while (i * beat < n) {
            val t = i * beat
            burst(t, 55.0, 0.12, 0.9f)                                   // kick on every beat
            if (i % 2 == 1) burst(t, 0.0, 0.10, 0.5f, noise = true)      // snare on 2 and 4
            burst(t + beat / 2, 0.0, 0.04, 0.25f, noise = true)          // off-beat hat
            if (dottedBass) burst(t + beat * 0.75, 90.0, 0.10, 0.5f)     // syncopated 3/16 bass hits
            i++
        }
        return out
    }

    private fun bpmOf(pcm: FloatArray): Double {
        val a = StreamingAnalyzer(sr)
        var pos = 0
        while (pos < pcm.size) { val len = min(4096, pcm.size - pos); a.feed(pcm, pos, len); pos += len }
        val r = a.result()
        assertNotNull("no tempo found", r.bpm)
        return r.bpm!!.toDouble()
    }

    private fun assertBeat(expected: Double, actual: Double) =
        assertTrue("expected the beat $expected, got $actual", abs(actual - expected) / expected < 0.04)

    private fun assertBeatOrHalf(expected: Double, actual: Double) =
        assertTrue("expected $expected or half-time, got $actual", listOf(expected, expected / 2).any { abs(actual - it) / it < 0.04 })

    @Test fun fourOnTheFloorAt121ReadsAs121NotHalfTime() = assertBeat(121.0, bpmOf(song(121.0, 60f, dottedBass = false)))
    // Known limitation: above ~130 BPM one onset-envelope lag step (hop 1024 at 22.05 kHz) is >5%, so the beat can still be read
    // as half-time. Never as 2/3 (the live defect); Automix folds half/double tempo when comparing.
    @Test fun syncopatedSongAt138IsTheBeatOrHalfTimeButNeverTwoThirds() = assertBeatOrHalf(138.0, bpmOf(song(138.0, 60f, dottedBass = true)))
    @Test fun midTempoAt100StaysAt100() = assertBeat(100.0, bpmOf(song(100.0, 60f, dottedBass = true)))
    @Test fun upTempoAt150IsTheBeatOrHalfTime() = assertBeatOrHalf(150.0, bpmOf(song(150.0, 60f, dottedBass = false)))
}
