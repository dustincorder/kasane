package cord.kasane.music.audio

import kotlin.test.*
import kotlin.math.*
import kotlinx.serialization.json.Json

class EqualizerTest {
    @Test fun `off and flat are transparent and channels independent`() {
        for (enabled in listOf(false, true)) {
            val f = EqualizerFilter(48000, 2)
            f.configure(EqualizerSettings(enabled))
            repeat(2000) { i ->
                val input = sin(i * 0.17) * 0.8
                assertEquals(input, f.sample(input, 0), 1e-12)
                assertEquals(0.0, f.sample(0.0, 1), 1e-12)
            }
        }
    }
    private fun response(frequency: Double, settings: EqualizerSettings): Double {
        val f = EqualizerFilter(48000, 1); f.configure(settings)
        var power = 0.0
        repeat(48000) { i ->
            val v = f.sample(sin(2 * PI * frequency * i / 48000) * 0.1, 0)
            if (i >= 24000) power += v * v
        }
        return sqrt(power / 24000)
    }
    @Test fun `bass preset changes measured spectrum without digital clipping`() {
        val eq = EqualizerSettings(true, EqualizerPreset.BASS.gains)
        val bass = response(60.0, eq) / response(60.0, EqualizerSettings())
        val middle = response(910.0, eq) / response(910.0, EqualizerSettings())
        assertTrue(bass > middle * 1.4, "$bass / $middle")
        assertTrue(bass < 1.0) // reserved gain headroom, not volume boost disguised as EQ
    }
    @Test fun `corrupt gains are bounded and settings round trip`() {
        val s = EqualizerSettings(true, listOf(Float.NaN, 90f, -90f), Float.POSITIVE_INFINITY).sanitized()
        assertEquals(listOf(0f, 12f, -12f, 0f, 0f), s.bandsDb)
        assertEquals(0f, s.preampDb)
        assertEquals(s, Json.decodeFromString<EqualizerSettings>(Json.encodeToString(EqualizerSettings.serializer(), s)))
    }
    @Test fun `changing settings and sample rates remains finite`() {
        for (rate in listOf(16000, 44100, 48000, 96000)) {
            val f = EqualizerFilter(rate, 2)
            repeat(3000) { i ->
                if (i % 100 == 0) f.configure(EqualizerSettings(i % 200 == 0, EqualizerPreset.BRIGHT.gains))
                assertTrue(f.sample(sin(i.toDouble()) * 0.5, 0).isFinite())
                assertEquals(0.0, f.sample(0.0, 1), 1e-12)
            }
        }
    }
}
