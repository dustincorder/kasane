package cord.kasane.music.neural

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FireRedVadTest {

    @Test fun extractFbankProduces80DimFiniteFramesAndSeparatesToneFromSilence() {
        val sr = 16_000
        val tone = FloatArray(sr) { i -> 0.4f * sin(2.0 * PI * 440.0 * i / sr).toFloat() }
        val silence = FloatArray(sr)

        val toneFbank = FireRedVad.extractFbank(tone)
        val silFbank = FireRedVad.extractFbank(silence)

        assertTrue(toneFbank.isNotEmpty())
        assertEquals(80, toneFbank[0].size)
        assertTrue(toneFbank.all { row -> row.all { it.isFinite() } })
        assertTrue(silFbank.all { row -> row.all { it.isFinite() } })

        val toneMean = toneFbank[toneFbank.size / 2].average()
        val silMean = silFbank[silFbank.size / 2].average()
        assertTrue(toneMean > silMean + 5.0, "tone log-mel ($toneMean) should exceed silence ($silMean)")
    }

    @Test fun probsToVocalSectionsAppliesHysteresisMergesShortGapsAndDropsBlips() {
        // 300 frames = 3.0s @ 10ms hop
        val probs = FloatArray(300) { 0.1f }
        // 1) Short 100ms blip (frames 10..19) -> dropped (< 250ms)
        for (i in 10..19) probs[i] = 0.85f
        // 2) Segment A: frames 50..99 (0.50s..1.00s)
        for (i in 50..99) probs[i] = 0.80f
        // 3) Hysteresis hold: frames 100..114 at 0.42 (>= 0.35), then short 200ms gap (115..134) < 400ms
        for (i in 100..114) probs[i] = 0.42f
        // 4) Segment B: frames 135..199 -> should merge with Segment A into 0.50s..2.00s
        for (i in 135..199) probs[i] = 0.90f

        val sections = FireRedVad.probsToVocalSections(probs, frameShiftSec = 0.01f, offsetSec = 10f)
        assertEquals(1, sections.size, "short blip dropped and short gap merged: $sections")
        assertEquals(10.50f, sections[0].startSec, 0.02f)
        assertEquals(12.00f, sections[0].endSec, 0.02f)
        assertTrue(sections[0].score > 0.7f)
    }
}
