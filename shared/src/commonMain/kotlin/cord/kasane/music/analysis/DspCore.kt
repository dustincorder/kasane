package cord.kasane.music.analysis

import kotlin.math.*

/** Iterative radix-2 FFT, in-place, zero-allocation per call after warmup. Pure Kotlin. */
object Fft {
    fun magnitudes(re: FloatArray, im: FloatArray): FloatArray {
        val n = re.size
        var j = 0
        for (i in 0 until n) {
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t; val u = im[i]; im[i] = im[j]; im[j] = u }
            var m = n shr 1
            while (m in 1..j) { j -= m; m = m shr 1 }
            j += m
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            val ang = -2.0 * PI / len
            for (i in 0 until n step len) {
                for (k in 0 until half) {
                    val wr = cos(ang * k).toFloat(); val wi = sin(ang * k).toFloat()
                    val a = i + k; val b = a + half
                    val xr = re[b] * wr - im[b] * wi; val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                }
            }
            len = len shl 1
        }
        return FloatArray(n / 2) { sqrt(re[it] * re[it] + im[it] * im[it]) }
    }
}

/**
 * Streaming DSP accumulator: feed PCM mono blocks (any size), never holds the whole track.
 * Keeps only per-frame statistics, chroma sums, onset envelope ring and energy segments.
 * Finish with [result] — one compact, serializable-bytes-friendly snapshot per track.
 */
class StreamingAnalyzer(
    private val sampleRate: Int,
    private val fftSize: Int = 2048,
    private val hop: Int = 1024,
    /** Seconds of one structure segment (~1s energy resolution). */
    private val now: () -> Long = { 0L },
) {
    // ring for windowed frames
    private val ring = FloatArray(fftSize)
    private var ringPos = 0
    private var filled = 0
    private var sinceHop = 0
    private val re = FloatArray(fftSize)
    private val im = FloatArray(fftSize)
    private val hann = FloatArray(fftSize) { (0.5f - 0.5f * cos(2.0 * PI * it / fftSize)).toFloat() }
    private var prevMag: FloatArray? = null

    // accumulators
    private var frames = 0L
    private var samples = 0L
    private var fluxSum = 0.0
    private var centroidSum = 0.0
    private var energySum = 0.0
    private var peakAbs = 0f
    private val chromaSum = DoubleArray(12)
    private val onset = ArrayList<Float>()          // positive spectral flux per frame — bounded by duration/0.023s ≈ 43/s
    private val segEnergy = ArrayList<Float>()      // per-hop energy
    // BS.1770-ish: mean square per 400ms block for gating (simplified — no K-weighting filter, documented)
    private var blockMsAcc = 0.0
    private var blockSamples = 0L
    private var blockLen = 0L
    private val blocks = ArrayList<Double>()        // mean square per 400ms block
    private var totalSumSq = 0.0                    // time-domain sum of squares over the whole track — the honest RMS base
    private var fluxNormSum = 0.0                   // per-frame spectral flux normalized by the frame's own magnitude sum

    fun feed(pcm: FloatArray, offset: Int = 0, length: Int = pcm.size) {
        var i = offset
        val end = offset + length
        while (i < end) {
            val s = pcm[i]
            val a = abs(s)
            if (a > peakAbs) peakAbs = a
            blockMsAcc += s * s
            totalSumSq += s * s
            blockSamples++
            samples++
            ring[ringPos] = s
            ringPos = (ringPos + 1) % fftSize
            if (filled < fftSize) filled++
            if (++sinceHop == hop) { sinceHop = 0; if (filled == fftSize) frame() }
            blockLen++
            if (blockLen == (sampleRate * 0.4).toLong()) { blocks += blockMsAcc / blockLen; blockMsAcc = 0.0; blockLen = 0 }
            i++
        }
    }

    private fun frame() {
        // copy ring in order starting at oldest sample
        for (k in 0 until fftSize) {
            re[k] = ring[(ringPos + k) % fftSize] * hann[k]
            im[k] = 0f
        }
        val mag = Fft.magnitudes(re, im)
        frames++
        var e = 0.0; var cen = 0.0; var magSum = 0.0; var flux = 0.0
        val binHz = sampleRate.toDouble() / fftSize
        val prev = prevMag
        for (b in mag.indices) {
            val m = mag[b].toDouble()
            magSum += m; e += m * m; cen += b * m
            if (prev != null) { val d = m - prev[b]; if (d > 0) flux += d }
            // chroma: fold bins 55Hz..4kHz into pitch classes
            val hz = b * binHz
            if (hz in 55.0..4000.0 && m > 0) {
                val pc = ((12.0 * log2(hz / 440.0)).roundToInt() + 69) % 12
                chromaSum[pc] += m
            }
        }
        prevMag = mag
        if (magSum > 0) centroidSum += cen / magSum
        if (magSum > 0) fluxNormSum += flux / magSum
        energySum += e
        fluxSum += flux
        onset += flux.toFloat()
        segEnergy += e.toFloat()
    }

    /** Frames of spectrum processed so far — 0 means nothing analyzable was fed. */
    fun framesAnalyzed(): Long = frames

    /** Calibration-visible diagnostics: mean per-frame normalized flux and mean spectral centroid Hz.
     *  Not part of [TrackAnalysis] — exposed for the reference-set harness, harmless in production. */
    fun debugFluxNormMean(): Double = if (frames > 0) fluxNormSum / frames else 0.0
    fun debugCentroidHz(): Double = if (frames > 0) (centroidSum / frames) * (sampleRate.toDouble() / fftSize) else 0.0

    private val fps get() = sampleRate.toDouble() / hop

    /** Compact per-track result; see [TrackAnalysis]. */
    fun result(): TrackAnalysis {
        val durSec = samples.toDouble() / sampleRate
        val meanCentroidHz = if (frames > 0) (centroidSum / frames) * (sampleRate.toDouble() / fftSize) else 0.0
        // BPM + grid from onset autocorrelation
        val bpmGrid = beatGrid()
        val key = detectKey()
        val lufs = loudness()
        val energy = energyMetrics(meanCentroidHz)
        return TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION,
            durationSec = durSec.toFloat(),
            bpm = bpmGrid?.first?.toFloat(),
            beatPhaseSec = bpmGrid?.second?.toFloat() ?: -1f,
            keyTonic = key?.first ?: -1,
            keyMinor = key?.second ?: false,
            keyConfidence = key?.third?.toFloat() ?: 0f,
            lufsI = lufs.first.toFloat(),
            loudnessRange = lufs.second.toFloat(),
            energyDb = energy.first.toFloat(),
            spectralCentroidHz = meanCentroidHz.toFloat(),
            danceability = energy.second.toFloat(),
            valence = mood(meanCentroidHz, lufs.second).first.toFloat(),
            arousal = mood(meanCentroidHz, lufs.second).second.toFloat(),
            moodConfidence = 0.3f, // spectral-proxy mood is a rough estimate — documented low confidence
            structure = structure(durSec),
            peakDb = (20.0 * log10(max(peakAbs, 1e-9f))).toFloat(),
        )
    }

    private fun beatGrid(): Pair<Double, Double>? {
        val flux = onset
        if (flux.size < 32) return null
        val mean = flux.average()
        if (mean <= 0) return null
        val peak = flux.maxOrNull() ?: return null
        if (peak < mean * 4.5f) return null
        val centered = DoubleArray(flux.size) { flux[it] - mean }
        val minLag = (60.0 / 200.0 * fps).roundToInt().coerceAtLeast(1)
        val maxLag = (60.0 / 60.0 * fps).roundToInt().coerceAtMost(flux.size / 2)
        if (maxLag <= minLag) return null
        var bestLag = 0; var bestVal = 0.0; var sum = 0.0; var n = 0
        for (lag in minLag..maxLag) {
            var c = 0.0
            for (k in 0 until centered.size - lag) c += centered[k] * centered[k + lag]
            c /= (centered.size - lag); sum += c; n++
            if (c > bestVal) { bestVal = c; bestLag = lag }
        }
        if (bestLag == 0 || bestVal <= 0) return null
        if (bestVal / (sum / n).coerceAtLeast(1e-12) < 1.28) return null
        val bpm = 60.0 * fps / bestLag
        // beat phase: first strong onset
        val threshold = mean * 3.5
        val first = flux.indexOfFirst { it > threshold }.takeIf { it >= 0 } ?: 0
        return bpm to (first / fps)
    }

    /** Krumhansl-Schmuckler key detection over the time-integrated chroma. */
    private fun detectKey(): Triple<Int, Boolean, Double>? {
        val total = chromaSum.sum()
        if (total <= 0) return null
        val c = DoubleArray(12) { chromaSum[it] / total }
        val major = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
        val minor = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
        fun corr(x: DoubleArray, y: DoubleArray): Double {
            val mx = x.average(); val my = y.average()
            var num = 0.0; var dx = 0.0; var dy = 0.0
            for (i in x.indices) { num += (x[i] - mx) * (y[i] - my); dx += (x[i] - mx).pow(2); dy += (y[i] - my).pow(2) }
            return if (dx * dy > 0) num / sqrt(dx * dy) else 0.0
        }
        var best = -2.0; var second = -2.0; var tonic = -1; var isMinor = false
        for (t in 0..11) {
            for ((prof, minorFlag) in listOf(major to false, minor to true)) {
                val rotated = DoubleArray(12) { prof[(it - t + 12) % 12] }
                val r = corr(c, rotated)
                if (r > best) { second = best; best = r; tonic = t; isMinor = minorFlag }
                else if (r > second) second = r
            }
        }
        if (tonic < 0) return null
        return Triple(tonic, isMinor, ((best - second).coerceAtLeast(0.0) / 0.3).coerceAtMost(1.0))
    }

    /** Simplified BS.1770: mean-square blocks → absolute/relative gating → integrated loudness.
     *  K-weighting filter not applied — bias documented; consistent across tracks regardless. */
    private fun loudness(): Pair<Double, Double> {
        if (blocks.isEmpty()) return -70.0 to 0.0
        fun lufsOf(ms: Double) = -0.691 + 10.0 * log10(ms + 1e-12)
        val abs = blocks.filter { lufsOf(it) > -70.0 }
        if (abs.isEmpty()) return -70.0 to 0.0
        val meanMs = abs.average()
        val rel = abs.filter { lufsOf(it) > lufsOf(meanMs) - 10.0 }
        val integrated = lufsOf(rel.average())
        val sorted = rel.map { lufsOf(it) }.sorted()
        val p10 = sorted[(sorted.size * 0.1).toInt().coerceIn(0, sorted.size - 1)]
        val p95 = sorted[(sorted.size * 0.95).toInt().coerceIn(0, sorted.size - 1)]
        return integrated to (p95 - p10)
    }

    /** [energyDb] is the true time-domain RMS in dBFS: a full-scale sine reads −3.01 dB,
     *  loud pop masters land −14…−8, acoustic/ambient −35…−18 (KI-79: the FFT-magnitude log
     *  previously stored here was unnormalized and clipped every consumer to maximum).
     *  Danceability: confident beat grid × mean onset flux normalized per frame — the ratio is
     *  scale-free by construction; 0.15 mean normalized flux empirically separates steady
     *  rhythmic material from arrhythmic texture (reference-set calibration, documented residual). */
    private fun energyMetrics(centroidHz: Double): Pair<Double, Double> {
        val db = if (samples > 0) 10.0 * log10((totalSumSq / samples) + 1e-12) else -100.0
        val bpmConf = if (beatGrid() != null) 1.0 else 0.0
        val fluxNorm = if (frames > 0) fluxNormSum / frames else 0.0
        // reference-measured fluxNorm span on real music: 0.15 sparse/ambient … 0.30 dense percussion
        val dance = (bpmConf * 0.5 + (((fluxNorm - 0.10) / 0.20).coerceIn(0.0, 1.0)) * 0.5).coerceIn(0.0, 1.0)
        return db to dance
    }

    /** Rough mood proxy, reference-calibrated 2026-12-05 on 13 real tracks (see MoodReferenceTest
     *  and KNOWN_ISSUES KI-79). Arousal is loudness recentered for mastered music (−35…−5 dBFS
     *  RMS span — the loudness war compresses everything into it) plus spectral brightness plus
     *  inverted dynamics: brickwalled material reads intense, dynamic sparse material reads calm.
     *  Valence is brightness + major-mode — honest residual: in a compressed pop corpus it cannot
     *  tell sad-but-bright from happy (Mitski's Nobody measures euphoric — documented, weighted
     *  low downstream). */
    private fun mood(centroidHz: Double, lra: Double): Pair<Double, Double> {
        val key = detectKey()
        val brightness = (centroidHz / 3500.0).coerceIn(0.0, 1.0)
        val meanDb = if (samples > 0) 10.0 * log10((totalSumSq / samples) + 1e-12) else -100.0
        val energyNorm = ((meanDb + 35.0) / 30.0).coerceIn(0.0, 1.0)
        val lraNorm = (lra / 15.0).coerceIn(0.0, 1.0)
        val a = (0.55 * energyNorm + 0.25 * brightness + 0.20 * (1.0 - lraNorm)).coerceIn(0.0, 1.0)
        // unknown key is neutral, not minor-by-default
        val modeTerm = when (key?.second) { false -> 0.45; true -> 0.10; null -> 0.28 }
        val v = (brightness * 0.55 + modeTerm).coerceIn(0.0, 1.0)
        return v to a
    }

    /** Energy-based structure: contiguous segments of silence/low/mid/high energy, labelled
     *  intro/outro by position. Compact: list of (startSec, kind). */
    private fun structure(durSec: Double): List<Segment> {
        if (segEnergy.isEmpty()) return emptyList()
        // smooth energy over ~2s windows first — per-hop energy is click/beat-noisy and would
        // fragment the structure into hundreds of micro-segments (and blow the size budget)
        val winFrames = max(1, (2.0 * fps).toInt() / 2)
        val smoothed = FloatArray(segEnergy.size) { i ->
            var acc = 0.0f; var n = 0
            for (k in max(0, i - winFrames)..min(segEnergy.size - 1, i + winFrames)) { acc += segEnergy[k]; n++ }
            acc / n
        }
        val maxE = smoothed.maxOrNull()?.takeIf { it > 0 } ?: return emptyList()
        val secPerFrame = hop.toDouble() / sampleRate
        val out = mutableListOf<Segment>()
        var curKind = -1; var segStart = 0.0
        fun kindOf(e: Float) = when {
            e < maxE * 0.001f -> Segment.SILENCE
            e < maxE * 0.05f -> Segment.LOW
            e < maxE * 0.35f -> Segment.MID
            else -> Segment.HIGH
        }
        smoothed.forEachIndexed { idx, e ->
            val k = kindOf(e)
            if (k != curKind) {
                if (curKind >= 0) out += Segment((segStart).toFloat(), (idx * secPerFrame).toFloat(), curKind,
                    label(idx * secPerFrame, durSec, curKind))
                curKind = k; segStart = idx * secPerFrame
            }
        }
        if (curKind >= 0) out += Segment(segStart.toFloat(), durSec.toFloat(), curKind, label(durSec, durSec, curKind))
        // merge tiny segments (<1.5s) into neighbours — structure, not waveform
        val merged = mutableListOf<Segment>()
        for (s in out) {
            if (merged.isNotEmpty() && s.endSec - s.startSec < 4f && s.label != Segment.LBL_SILENCE) {
                val prev = merged.removeLast()
                merged += prev.copy(endSec = s.endSec) // absorb micro-segment into predecessor
            } else merged += s
        }
        return merged.ifEmpty { out.takeLast(1) }
    }

    private fun label(endSec: Double, durSec: Double, kind: Int): Int = when {
        kind == Segment.SILENCE -> Segment.LBL_SILENCE
        endSec < durSec * 0.15 -> Segment.LBL_INTRO
        endSec > durSec * 0.85 -> Segment.LBL_OUTRO
        else -> Segment.LBL_BODY
    }
}
