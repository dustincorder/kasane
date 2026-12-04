package cord.kasane.music.analysis

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioAnalyzerTest {
    private val sr = 44100

    private fun clicks(bpm: Double, seconds: Int): FloatArray {
        val out = FloatArray(sr * seconds)
        val interval = (60.0 / bpm * sr).toInt()
        var at = 0
        while (at < out.size - 100) {
            for (j in 0 until 100) out[at + j] = (1f - j / 100f) * if (j % 2 == 0) 0.9f else -0.9f
            at += interval
        }
        return out
    }

    @Test fun `click train at 120 bpm reads as 120`() {
        val bpm = AudioAnalyzer.estimateBpm(clicks(120.0, 20), sr)
        assertTrue(bpm != null && abs(bpm - 120.0) < 4.0, "got $bpm")
    }

    @Test fun `click train at 90 bpm reads near 90`() {
        val bpm = AudioAnalyzer.estimateBpm(clicks(90.0, 20), sr)
        assertTrue(bpm != null && abs(bpm - 90.0) < 4.0, "got $bpm")
    }

    @Test fun `steady sine has no rhythm`() {
        val sine = FloatArray(sr * 10) { (sin(2.0 * PI * 440.0 * it / sr) * 0.5).toFloat() }
        assertNull(AudioAnalyzer.estimateBpm(sine, sr), "a constant tone is not a beat")
    }

    @Test fun `silence reports nothing`() {
        assertNull(AudioAnalyzer.estimateBpm(FloatArray(sr * 5), sr))
        assertEquals(AudioFeatures(), AudioAnalyzer.analyze(FloatArray(0), sr))
    }

    @Test fun `energy and peak are honest`() {
        val half = AudioAnalyzer.analyze(FloatArray(sr) { 0.5f }, sr)
        val quarter = AudioAnalyzer.analyze(FloatArray(sr) { 0.25f }, sr)
        assertTrue(half.energyDb > quarter.energyDb, "louder signal scores higher dB")
        assertEquals(-6.02, half.peakDb, 0.1)
        assertTrue(half.energyDb < 0.0)
    }
}
