package cord.kasane.music.analysis

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SR = 22050

private fun clickTrain(bpm: Double, seconds: Float, sr: Int = SR): FloatArray {
    val n = (seconds * sr).toInt()
    val out = FloatArray(n)
    val interval = sr * 60.0 / bpm
    var next = 0.0
    while (next < n) {
        val start = next.toInt()
        for (k in 0 until min(0.015 * sr, (n - start).toDouble()).toInt()) {
            out[start + k] += (0.9f * sin(2.0 * PI * 180.0 * k / sr) * (1.0 - k / (0.015 * sr))).toFloat()
        }
        next += interval
    }
    for (i in 0 until n) out[i] += 0.05f * sin(2.0 * PI * 220.0 * i / sr).toFloat()
    return out
}

private fun chord(freqs: List<Double>, seconds: Float, amp: Float = 0.3f, sr: Int = SR,
    centsSharp: Double = 0.0): FloatArray {
    val mul = Math.pow(2.0, centsSharp / 1200.0)
    val n = (seconds * sr).toInt()
    return FloatArray(n) { i ->
        (freqs.sumOf { f -> sin(2.0 * PI * f * mul * i / sr) } / freqs.size * amp).toFloat()
    }
}

/** Voice-like signal: sustained harmonic series on a ~160Hz fundamental with vibrato and
 *  strong mid-band presence — continuous, not percussive. */
private fun voiceLike(seconds: Float, sr: Int = SR): FloatArray {
    val n = (seconds * sr).toInt()
    return FloatArray(n) { i ->
        val t = i.toDouble() / sr
        val f0 = 160.0 * (1.0 + 0.02 * sin(2.0 * PI * 5.5 * t)) // vibrato
        var s = 0.0
        for (h in 1..8) s += sin(2.0 * PI * f0 * h * t) / h // harmonic series, mids dominate
        // syllable-ish amplitude phrasing — sustained 60-90% level, never silent gaps
        val env = 0.75 + 0.25 * sin(2.0 * PI * 2.2 * t)
        (0.25 * s * env / 2.5).toFloat()
    }
}

/** Instrumental percussion-only material: clicks + low pad, no sustained mid content. */
private fun percussionOnly(seconds: Float, sr: Int = SR) = clickTrain(124.0, seconds, sr)

private fun concat(vararg parts: FloatArray): FloatArray {
    val out = FloatArray(parts.sumOf { it.size })
    var at = 0
    for (p in parts) { p.copyInto(out, at); at += p.size }
    return out
}

private fun analyze(pcm: FloatArray, sr: Int = SR, block: Int = 2048): TrackAnalysis {
    val a = StreamingAnalyzer(sr)
    var pos = 0
    while (pos < pcm.size) {
        val len = min(block, pcm.size - pos)
        a.feed(pcm, pos, len)
        pos += len
    }
    return a.result()
}

/**
 * Verification of the Sona-reference CORE wave: per-section tempo grids, beat snapping data,
 * heuristic vocal detection, Temperley key detection + tuning compensation.
 * Everything synthetic — honest obvious-case discrimination only, no pretend precision.
 */
class SonaWaveCoreTest {

    // ---- P0-1: per-section tempo ----

    @Test fun `two-tempo track yields sections with correct local bpm`() {
        val pcm = concat(clickTrain(120.0, 30f), clickTrain(100.0, 30f))
        val r = analyze(pcm)
        assertTrue("sections: ${r.beatSections.size}", r.beatSections.size >= 2)
        val first = r.beatSections.first()
        val last = r.beatSections.last()
        assertTrue("first section ${first.bpm} ≈ 120", abs(first.bpm - 120f) < 5f)
        assertTrue("last section ${last.bpm} ≈ 100", abs(last.bpm - 100f) < 5f)
        // local tempo at positions
        val early = r.localBpm(10f)
        val late = r.localBpm(50f)
        assertNotNull(early); assertNotNull(late)
        assertTrue("local at 10s $early ≈ 120", abs(early!! - 120f) < 6f)
        assertTrue("local at 50s $late ≈ 100", abs(late!! - 100f) < 6f)
    }

    @Test fun `steady click train yields one confident continuous grid`() {
        val r = analyze(clickTrain(128.0, 45f))
        assertTrue("sections ${r.beatSections.size}", r.beatSections.isNotEmpty())
        val s = r.beatSections.maxByOrNull { it.confidence }!!
        assertTrue("bpm ${s.bpm}", abs(s.bpm - 128f) < 4f)
        assertTrue("confidence ${s.confidence}", s.confidence >= 0.45f)
        assertTrue("covers most of track: ${s.startSec}..${s.endSec} of ${r.durationSec}",
            s.endSec - s.startSec > r.durationSec * 0.5f)
    }

    @Test fun `arrhythmic noise yields no beat sections`() {
        val rnd = Random(7)
        val pcm = FloatArray((30f * SR).toInt()) { (rnd.nextFloat() * 2 - 1) * 0.3f }
        val r = analyze(pcm)
        assertTrue("noise must not invent a grid: ${r.beatSections.size}", r.beatSections.isEmpty())
    }

    // ---- P0-5: grid arithmetic for snapping ----

    @Test fun `snap candidates prioritize phrase over downbeat over plain beat`() {
        val s = BeatSection(0f, 60f, 120f, 0.0f, 0.9f, downbeatPhase = 0)
        // at 120bpm period = 0.5s: beats at 0, .5, 1.0 ... downbeats at 0, 2, 4 ... phrase at 0, 8, 16
        val cands = s.snapCandidates(7.6f, 1.0f)
        assertTrue(cands.isNotEmpty())
        // 8.0s is beat 16 = bar 4 start = phrase boundary
        val at8 = cands.filter { abs(it.first - 8.0f) < 0.01f }
        assertTrue("8.0s present: $cands", at8.isNotEmpty())
        assertEquals("8.0s is phrase priority", 0, at8.first().second)
        val at9 = cands.filter { abs(it.first - 9.0f) < 0.01f }
        if (at9.isNotEmpty()) assertEquals("9.0s is plain beat", 2, at9.first().second)
    }

    // ---- P0-3: heuristic vocal detection ----

    @Test fun `sustained voice-like midband yields vocal sections, percussion does not`() {
        val voice = analyze(voiceLike(30f))
        assertTrue("voice sections: ${voice.vocalSections.size}", voice.vocalSections.isNotEmpty())
        val coverage = voice.vocalSections.sumOf { (it.endSec - it.startSec).toDouble() } / voice.durationSec
        assertTrue("voice coverage $coverage", coverage > 0.4)
        val perc = analyze(percussionOnly(30f))
        val percCoverage = perc.vocalSections.sumOf { (it.endSec - it.startSec).toDouble() } / perc.durationSec
        assertTrue("percussion coverage $percCoverage must stay low vs voice $coverage",
            percCoverage < coverage * 0.5)
    }

    // ---- P0-2: Temperley + tuning compensation ----

    private fun progressionChords(): FloatArray {
        // I-iii-vi-IV in E major: E G#m C#m A — the classic minor-bias trap:
        // Krumhansl reads the aggregate as G# minor (mediant), the correct answer is E major.
        fun triad(root: Double, minor: Boolean, seconds: Float): FloatArray {
            val third = root * Math.pow(2.0, (if (minor) 3.0 else 4.0) / 12.0)
            val fifth = root * Math.pow(2.0, 7.0 / 12.0)
            return chord(listOf(root, third, fifth, root * 2), seconds)
        }
        val e = 164.81      // E3
        val gsm = 207.65    // G#3
        val csm = 138.59    // C#3
        val a = 110.0 * Math.pow(2.0, 5.0 / 12.0) * 2 // A3 220hz actually — use 220.0
        // Pop loops scan with tonic emphasis — the loop resolves on I, so E gets
        // more time than the passing chords. Equal-time loops are genuinely ambiguous
        // even in theory (relative major/minor share the key signature exactly).
        val seq = mutableListOf<FloatArray>()
        repeat(4) {
            seq += triad(e, false, 3.75f)
            seq += triad(gsm, true, 2.5f)
            seq += triad(220.0, false, 2.5f)   // A major (IV)
            seq += triad(csm, true, 2.5f)      // C# minor (vi)
        }
        return concat(*seq.toTypedArray())
    }

    @Test fun `pop progression I-iii-vi-IV in E major does not misclassify as mediant minor`() {
        val r = analyze(progressionChords())
        assertFalse("K-S bias trap: ${r.keyName} — must not be the mediant minor",
            r.keyTonic == 8 && r.keyMinor) // G# minor
        assertEquals("E major expected: ${r.keyName}", 4, r.keyTonic)
        assertFalse("must be major: ${r.keyName}", r.keyMinor)
    }

    @Test fun `A minor triad still reads as A minor under Temperley`() {
        val r = analyze(chord(listOf(220.0, 261.63, 329.63, 440.0), 15f))
        assertEquals("tonic ${r.keyName}", 9, r.keyTonic)
        assertTrue("minor", r.keyMinor)
    }

    @Test fun `sharp-tuned chord still detects its key and measures the offset`() {
        val r = analyze(chord(listOf(261.63, 329.63, 392.0, 523.25), 15f, centsSharp = 30.0))
        assertEquals("C major despite +30c: ${r.keyName}", 0, r.keyTonic)
        assertFalse(r.keyMinor)
        assertTrue("tuning measured: ${r.tuningCents}", r.tuningCents > 5f)
    }

    // ---- size budget ----

    @Test fun `current analysis of long rhythmic track stays within 10KB`() {
        val r = analyze(clickTrain(120.0, 240f))
        val json = kotlinx.serialization.json.Json.encodeToString(TrackAnalysis.serializer(), r)
        assertTrue("size ${json.length}B", json.length <= 10 * 1024)
        assertEquals(TrackAnalysis.ALGO_VERSION, r.version)
    }

    @Test fun `compressed low-crest-factor rhythmic track still detects BPM`() {
        val n = (30f * SR).toInt()
        val period = 60.0 / 128.0
        val pcm = FloatArray(n) { i ->
            val t = i.toDouble() / SR
            val pos = t % period
            // Loud continuous synth bed + modest rhythmic transient on top (compressed master)
            val bed = 0.28 * sin(2 * PI * 220.0 * t) + 0.14 * sin(2 * PI * 440.0 * t)
            val pulse = if (pos < 0.03) 0.35 * sin(2 * PI * 1400.0 * pos) else 0.0
            (bed + pulse).toFloat()
        }
        val r = analyze(pcm)
        assertNotNull("compressed rhythmic track must not lose BPM", r.bpm)
        assertTrue("expected ~128 BPM, got ${r.bpm}", kotlin.math.abs(r.bpm!! - 128f) <= 3f)
    }
}
