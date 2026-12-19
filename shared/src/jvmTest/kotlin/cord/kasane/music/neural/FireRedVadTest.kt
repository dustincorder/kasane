package cord.kasane.music.neural

import cord.kasane.music.analysis.VocalSection
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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

    @Test fun parseKaldiCmvnArkDecodesBinaryDoubleMatrixStats() {
        val cols = 81
        val count = 100.0
        val sum0 = DoubleArray(cols) { i -> if (i == 80) count else (i + 1) * 2.0 * count }
        val sumSq = DoubleArray(cols) { i ->
            if (i == 80) 0.0 else {
                val mean = (i + 1) * 2.0
                (mean * mean + 4.0) * count // std = 2.0 -> invStd = 0.5
            }
        }
        val bytes = ByteArrayOutputStream().apply {
            write(byteArrayOf(0, 'B'.code.toByte(), 'D'.code.toByte(), 'M'.code.toByte(), ' '.code.toByte()))
            write(4)
            write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(2).array())
            write(4)
            write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(cols).array())
            val data = ByteBuffer.allocate(2 * cols * 8).order(ByteOrder.LITTLE_ENDIAN)
            sum0.forEach { data.putDouble(it) }
            sumSq.forEach { data.putDouble(it) }
            write(data.array())
        }.toByteArray()

        val stats = FireRedVad.parseKaldiCmvnArk(bytes)
        assertEquals(80, stats.means.size)
        assertEquals(80, stats.invStd.size)
        assertEquals(2.0f, stats.means[0], 1e-4f)
        assertEquals(160.0f, stats.means[79], 1e-4f)
        assertEquals(0.5f, stats.invStd[0], 1e-4f)
        assertEquals(0.5f, stats.invStd[79], 1e-4f)
    }

    @Test fun frameVocalScoreDetectsSingingAndIgnoresPureMusic() {
        assertEquals(0.91f, FireRedVad.frameVocalScore(speech = 0.05f, singing = 0.91f), 1e-5f)
        assertEquals(0.82f, FireRedVad.frameVocalScore(speech = 0.82f, singing = 0.12f), 1e-5f)
        assertEquals(0.03f, FireRedVad.frameVocalScore(speech = 0.02f, singing = 0.03f), 1e-5f)
    }

    @Test fun aggregateVocalSectionsZeroesSilenceAndMergesSimilarBins() {
        val sr = 16_000
        // 3.0s audio: first 1.0s silence, next 2.0s active tone
        val pcm = FloatArray(sr * 3) { i ->
            if (i < sr) 0f else 0.2f * sin(2.0 * PI * 440.0 * i / sr).toFloat()
        }
        // 300 frames @ 10ms: high scores everywhere, but first 1.0s is digital silence -> must be zeroed!
        val scores = FloatArray(300) { 0.85f }
        val smoothed = FireRedVad.smooth(scores, width = 5)
        val sections = FireRedVad.aggregateVocalSections(pcm, smoothed, offsetSec = 10f)

        assertEquals(1, sections.size, "active bins with equal score merge into 1 section: $sections")
        assertEquals(11.0f, sections[0].startSec, 0.05f)
        assertEquals(13.0f, sections[0].endSec, 0.05f)
        assertTrue(sections[0].score > 0.8f)
    }

    @Test fun vocalWindowsDownsamplesAndCapturesIntroOutroAndMergesWithoutWipingMiddle() {
        val win90 = VocalWindows(inputRate = 22_050)
        // Feed 90s at 22,050 Hz in 4096-sample blocks
        val totalSamples = 90 * 22_050
        var fed = 0
        while (fed < totalSamples) {
            val n = minOf(4096, totalSamples - fed)
            val block = FloatArray(n) { i ->
                val t = (fed + i).toDouble() / 22_050.0
                0.3f * sin(2.0 * PI * 300.0 * t).toFloat()
            }
            win90.feed(block)
            fed += n
        }
        val intro = win90.intro16k()
        assertEquals(24 * 16_000, intro.size)
        val outro = win90.outro16k(90f)
        assertNotNull(outro)
        assertEquals(54f, outro.first, 0.2f)
        assertEquals(36 * 16_000, outro.second.size)

        // Short 18s track is already fully covered by intro -> outro16k is null
        val win18 = VocalWindows(inputRate = 22_050)
        win18.feed(FloatArray(18 * 22_050) { 0.1f })
        assertTrue(abs(win18.intro16k().size - 18 * 16_000) < 32)
        assertNull(win18.outro16k(18f))

        // mergeSections preserves middle heuristic sections outside [0..24] and [54..90]
        val existing = listOf(
            VocalSection(5f, 12f, 0.5f),
            VocalSection(30f, 45f, 0.6f),
            VocalSection(60f, 70f, 0.4f),
        )
        val measured = listOf(VocalSection(2f, 8f, 0.9f), VocalSection(72f, 80f, 0.85f))
        val merged = VocalWindows.mergeSections(existing, measured, listOf(0f to 24f, 54f to 90f))
        assertEquals(3, merged.size)
        assertEquals(2f, merged[0].startSec, 0.01f)
        assertEquals(30f, merged[1].startSec, 0.01f)
        assertEquals(72f, merged[2].startSec, 0.01f)
    }
}
