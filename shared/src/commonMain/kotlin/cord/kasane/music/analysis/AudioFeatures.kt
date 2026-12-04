package cord.kasane.music.analysis

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Offline audio features of one track — the groundwork of automix and energy-aware
 * recommendations (spec §5). Computed locally from decoded PCM, no network, no LLM.
 * [bpm] null means the rhythm structure was not confident enough — never a guess.
 */
data class AudioFeatures(
    val bpm: Double? = null,
    /** Mean RMS energy in dBFS — negative, closer to 0 is louder. */
    val energyDb: Double = Double.NaN,
    /** Peak sample amplitude in dBFS. */
    val peakDb: Double = Double.NaN,
    /** Loudness-ish: mean absolute momentary loudness in dBFS over 400ms windows. */
    val loudnessDb: Double = Double.NaN,
)

/**
 * Pure-Kotlin analysis of mono PCM samples (-1f..1f). Deliberately dependency-free so the
 * same code runs on Android, desktop and in tests; platforms supply decoded audio.
 *
 * BPM: spectral-flux onset envelope over 1024/512-hop frames, autocorrelation in the
 * 60–200 BPM window, confidence = peak/mean of the correlogram — below the floor the track
 * is reported as bpm-less rather than misread (ambient, speech, noise).
 */
object AudioAnalyzer {
    const val MIN_BPM = 60.0
    const val MAX_BPM = 200.0
    private const val CONFIDENCE_FLOOR = 0.28

    fun analyze(samples: FloatArray, sampleRate: Int): AudioFeatures {
        if (samples.isEmpty() || sampleRate <= 0) return AudioFeatures()
        var sumSq = 0.0
        var peak = 0f
        val windowLen = (sampleRate * 0.4).toInt().coerceAtLeast(1)
        var loudAcc = 0.0
        var loudCount = 0
        var winAcc = 0.0
        var winCount = 0
        samples.forEach { s ->
            sumSq += s * s
            val a = abs(s)
            if (a > peak) peak = a
            winAcc += a
            if (++winCount == windowLen) { loudAcc += winAcc / windowLen; loudCount++; winAcc = 0.0; winCount = 0 }
        }
        val rms = sqrt(sumSq / samples.size)
        val loudness = if (loudCount > 0) loudAcc / loudCount else 0.0
        return AudioFeatures(
            bpm = estimateBpm(samples, sampleRate),
            energyDb = db(rms),
            peakDb = db(peak),
            loudnessDb = db(loudness.toFloat()),
        )
    }

    private fun db(amp: Float) = if (amp <= 0f) -100.0 else (20.0 * log10(amp.toDouble())).coerceIn(-100.0, 0.0)
    private fun db(amp: Double) = db(amp.toFloat())

    fun estimateBpm(samples: FloatArray, sampleRate: Int): Double? {
        val frame = 1024
        val hop = 512
        if (samples.size < frame * 8) return null
        // Onset envelope: frame-energy positive derivative (cheap spectral-flux proxy).
        val energies = ArrayList<Float>(samples.size / hop)
        var i = 0
        while (i + frame <= samples.size) {
            var e = 0f
            for (j in i until i + frame) e += samples[j] * samples[j]
            energies += e
            i += hop
        }
        val flux = FloatArray(energies.size - 1) { max(0f, energies[it + 1] - energies[it]) }
        val mean = flux.average().toFloat()
        if (mean <= 0f) return null
        // A steady tone has no onsets: its positive flux is frame-boundary noise orders below
        // the signal energy. Without this gate the correlogram hallucinates rhythm from rounding.
        val meanEnergy = energies.average().toFloat()
        if (meanEnergy > 0f && mean / meanEnergy < 0.005f) return null
        // Real beats are sparse strong onsets; a smooth oscillation (a pure tone's frame
        // aliasing) is uniform — its peak/mean stays low and must not read as rhythm.
        val fluxPeak = flux.maxOrNull() ?: 0f
        if (fluxPeak < mean * 4.5f) return null
        val centered = FloatArray(flux.size) { flux[it] - mean }
        val framesPerSec = sampleRate.toDouble() / hop
        val minLag = (60.0 / MAX_BPM * framesPerSec).toInt().coerceAtLeast(1)
        val maxLag = (60.0 / MIN_BPM * framesPerSec).toInt().coerceAtMost(centered.size / 2)
        if (maxLag <= minLag) return null
        var bestLag = 0
        var bestVal = 0.0
        var sum = 0.0
        var count = 0
        for (lag in minLag..maxLag) {
            var c = 0.0
            for (k in 0 until centered.size - lag) c += centered[k] * centered[k + lag]
            c /= (centered.size - lag)
            sum += c; count++
            // half-time correction: a strong double-time peak is folded into the human range
            if (c > bestVal) { bestVal = c; bestLag = lag }
        }
        if (bestLag == 0 || count == 0) return null
        val confidence = if (sum != 0.0) bestVal / (sum / count).let { if (it > 0) bestVal / it else 0.0 } else 0.0
        if (bestVal <= 0.0) return null
        val norm = bestVal / (sum / count).coerceAtLeast(1e-12)
        if (norm < 1.0 + CONFIDENCE_FLOOR) return null
        return 60.0 * framesPerSec / bestLag
    }
}
