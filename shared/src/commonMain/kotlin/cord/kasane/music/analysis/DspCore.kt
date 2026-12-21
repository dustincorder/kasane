package cord.kasane.music.analysis

import kotlin.math.*

/** Iterative radix-2 FFT with immutable twiddles shared by the playback and analysis workers. */
object Fft {
    // A smaller radix-2 stage uses an exact power-of-two stride through this table.
    // Limit shared storage to the sizes used by DSP (2048) and MusiCNN (512).
    private class Twiddles(n: Int) {
        private val angle = -2.0 * PI / n
        val real = FloatArray(n / 2) { cos(angle * it).toFloat() }
        val imaginary = FloatArray(n / 2) { sin(angle * it).toFloat() }
    }

    private val dsp = Twiddles(2048)
    private val mel = Twiddles(512)

    fun magnitudes(re: FloatArray, im: FloatArray): FloatArray =
        FloatArray(re.size / 2).also { magnitudesInto(re, im, it) }

    fun magnitudesInto(re: FloatArray, im: FloatArray, out: FloatArray) {
        forward(re, im)
        val half = re.size / 2
        for (i in 0 until half) out[i] = sqrt(re[i] * re[i] + im[i] * im[i])
    }

    fun forward(re: FloatArray, im: FloatArray) {
        val n = re.size
        val table = when (n) {
            2048 -> dsp
            512 -> mel
            else -> Twiddles(n)
        }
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
            val stride = n / len
            for (i in 0 until n step len) {
                for (k in 0 until half) {
                    val wr = table.real[stride * k]
                    val wi = table.imaginary[stride * k]
                    val a = i + k; val b = a + half
                    val xr = re[b] * wr - im[b] * wi; val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                }
            }
            len = len shl 1
        }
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
    private var magBuf = FloatArray(fftSize / 2)
    private var prevMag: FloatArray? = null
    private var prevMagBuf = FloatArray(fftSize / 2)
    private var prevVoiceBandE: Double? = null

    // accumulators
    private val silence = cord.kasane.music.playback.SilenceIntervals(sampleRate)
    private var frames = 0L
    private var samples = 0L
    private var fluxSum = 0.0
    private var centroidSum = 0.0
    private var energySum = 0.0
    private var peakAbs = 0f
    private val chromaSum = DoubleArray(12)
    // tuning compensation: magnitude-weighted fractional pitch deviation (semitones, signed).
    // Every partial of a globally detuned recording shifts by the same fraction — the weighted
    // mean recovers it without ever storing a spectrum.
    private var fracWeightedSum = 0.0
    private var fracWeight = 0.0
    // vocal heuristic per frame: voice-band ratio series + frame energy (hints, not separation)
    private val voiceBandRatio = ArrayList<Float>()   // 300..3400Hz energy share per frame
    private val voiceBandStability = ArrayList<Float>() // 1 - normalized frame-to-frame band energy delta
    private val onset = ArrayList<Float>()          // positive spectral flux per frame — bounded by duration/0.023s ≈ 43/s
    private val onsetNorm = ArrayList<Float>()      // normalized spectral flux per frame (flux / magSum)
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
            silence.sample(s)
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
        Fft.magnitudesInto(re, im, magBuf)
        val mag = magBuf
        frames++
        var e = 0.0; var cen = 0.0; var magSum = 0.0; var flux = 0.0
        val binHz = sampleRate.toDouble() / fftSize
        val prev = prevMag
        var framePeakMag = 0f
        for (b in mag.indices) {
            val m = mag[b].toDouble()
            magSum += m; e += m * m; cen += b * m
            if (prev != null) { val d = m - prev[b]; if (d > 0) flux += d }
            if (mag[b] > framePeakMag) framePeakMag = mag[b]
        }
        // chroma: spectral peaks only, with parabolic interpolation of the peak position.
        // At fft 2048/22kHz one bin is ~10.8Hz while a low-frequency semitone is narrower
        // than that — folding every window-smeared bin by its center frequency misclassifies
        // low notes by design; interpolating local maxima recovers the true partial frequency.
        val peakFloor = framePeakMag * 0.02f
        for (b in 1 until mag.size - 1) {
            val m = mag[b]
            if (m < peakFloor || m < mag[b - 1] || m < mag[b + 1]) continue
            val hz = b * binHz
            if (hz < 55.0 || hz > 4000.0) continue
            val y0 = mag[b - 1].toDouble(); val y1 = m.toDouble(); val y2 = mag[b + 1].toDouble()
            val denom = y0 - 2.0 * y1 + y2
            val shift = if (abs(denom) > 1e-12) (0.5 * (y0 - y2) / denom).coerceIn(-0.5, 0.5) else 0.0
            val hzExact = (b + shift) * binHz
            if (hzExact < 40.0) continue
            val exact = 12.0 * log2(hzExact / 440.0) + 69
            val rounded = exact.roundToInt()
            val pc = ((rounded % 12) + 12) % 12
            chromaSum[pc] += y1
            fracWeightedSum += (exact - rounded) * y1
            fracWeight += y1
        }
        // voice-band statistics: 300..3400Hz share of frame energy + its time stability.
        // Voice lives in the mid band and sustains; percussion spikes, bass sits below, hats above.
        var bandE = 0.0; var bandTotal = 0.0
        for (b in mag.indices) {
            val hz = b * binHz; val m2 = mag[b].toDouble() * mag[b]
            bandTotal += m2
            if (hz in 300.0..3400.0) bandE += m2
        }
        val ratio = if (bandTotal > 0) (bandE / bandTotal).toFloat() else 0f
        val prevBand = prevVoiceBandE
        val stab = if (prevBand != null && bandE + prevBand > 1e-9)
            (1.0 - abs(bandE - prevBand) / (bandE + prevBand)).toFloat().coerceIn(0f, 1f) else 0.5f
        prevVoiceBandE = bandE
        voiceBandRatio += ratio
        voiceBandStability += stab
        prevMag = magBuf
        magBuf = prevMagBuf
        prevMagBuf = prevMag!!
        if (magSum > 0) centroidSum += cen / magSum
        val fluxNorm = if (magSum > 0) (flux / magSum).toFloat() else 0f
        fluxNormSum += fluxNorm
        energySum += e
        fluxSum += flux
        onset += flux.toFloat()
        onsetNorm += fluxNorm
        segEnergy += e.toFloat()
    }

    /** Frames of spectrum processed so far — 0 means nothing analyzable was fed. */
    fun framesAnalyzed(): Long = frames

    /** Calibration-visible diagnostics: mean per-frame normalized flux and mean spectral centroid Hz.
     *  Not part of [TrackAnalysis] — exposed for the reference-set harness, harmless in production. */
    fun debugFluxNormMean(): Double = if (frames > 0) fluxNormSum / frames else 0.0
    fun debugCentroidHz(): Double = if (frames > 0) (centroidSum / frames) * (sampleRate.toDouble() / fftSize) else 0.0

    private val fps get() = sampleRate.toDouble() / hop

    /** Raw feature values behind the mood/danceability proxies, for calibration against real corpora (tests/tools only). */
    internal fun debugFeatures(): Map<String, Double> {
        val centroid = if (frames > 0) (centroidSum / frames) * (sampleRate.toDouble() / fftSize) else 0.0
        val lufs = loudness()
        return mapOf("fluxNorm" to (if (frames > 0) fluxNormSum / frames else 0.0), "centroidHz" to centroid,
            "energyDb" to (if (samples > 0) 10.0 * log10((totalSumSq / samples) + 1e-12) else -100.0),
            "lra" to lufs.second, "lufs" to lufs.first, "hasGrid" to (if (beatGrid() != null) 1.0 else 0.0),
            "valence" to mood(centroid, lufs.second).first, "arousal" to mood(centroid, lufs.second).second)
    }

    /** Compact per-track result; see [TrackAnalysis]. */
    fun result(): TrackAnalysis {
        val durSec = samples.toDouble() / sampleRate
        val meanCentroidHz = if (frames > 0) (centroidSum / frames) * (sampleRate.toDouble() / fftSize) else 0.0
        // BPM + grid from onset autocorrelation (computed once and reused across metrics)
        val bpmGrid = beatGrid()
        val key = detectKey()
        val lufs = loudness()
        val energy = energyMetrics(bpmGrid != null)
        val sections = beatSections(durSec)
        val moodPair = mood(meanCentroidHz, lufs.second, key)
        return TrackAnalysis(
            version = TrackAnalysis.ALGO_VERSION,
            durationSec = durSec.toFloat(),
            bpm = bpmGrid?.first?.toFloat() ?: sections.firstOrNull()?.bpm,
            beatPhaseSec = bpmGrid?.second?.toFloat() ?: sections.firstOrNull()?.phaseSec ?: -1f,
            keyTonic = key?.first ?: -1,
            keyMinor = key?.second ?: false,
            keyConfidence = key?.third?.toFloat() ?: 0f,
            lufsI = lufs.first.toFloat(),
            loudnessRange = lufs.second.toFloat(),
            energyDb = energy.first.toFloat(),
            spectralCentroidHz = meanCentroidHz.toFloat(),
            danceability = energy.second.toFloat(),
            valence = moodPair.first.toFloat(),
            arousal = moodPair.second.toFloat(),
            moodConfidence = 0.3f, // spectral-proxy mood is a rough estimate — documented low confidence
            structure = structure(durSec),
            peakDb = (20.0 * log10(max(peakAbs, 1e-9f))).toFloat(),
            beatSections = sections,
            vocalSections = vocalSections(durSec),
            tuningCents = (tuningOffsetSemis() * 100.0).toFloat(),
            silence = silence.result(),
        )
    }

    /**
     * Local tempo grids: the onset envelope is autocorrelated in overlapping ~12s windows,
     * adjacent windows agreeing within 4% merge into sections. Phase is the grid offset
     * maximizing onset-flux alignment; the downbeat ordinal maximizes flux on every 4th beat.
     * Confidence is the normalized autocorrelation peak contrast — arrhythmic texture never
     * produces one, it simply yields no section.
     */
    private fun beatSections(durSec: Double): List<BeatSection> {
        val flux = onset
        if (flux.size < 64) return emptyList()
        val winFrames = (12.0 * fps).toInt().coerceAtLeast(48)
        val hopFrames = winFrames / 2
        val secPerFrame = 1.0 / fps
        data class Win(val startF: Int, val bpm: Double, val conf: Double)
        val wins = mutableListOf<Win>()
        var at = 0
        while (at + winFrames <= flux.size) {
            val m = measureWindowTempo(flux, at, winFrames)
            if (m != null) wins += Win(at, m.first, m.second)
            at += hopFrames
        }
        if (wins.isEmpty()) return emptyList()
        // merge adjacent windows whose tempo agrees within 4%
        val out = mutableListOf<BeatSection>()
        var runStart = wins[0].startF; var runEnd = wins[0].startF + winFrames
        var runBpm = wins[0].bpm; var runConf = wins[0].conf; var runN = 1
        fun flush() {
            val bpm = runBpm / runN
            val conf = (runConf / runN).coerceIn(0.0, 1.0)
            if (conf < 0.45f) return
            val startSec = runStart * secPerFrame
            val endSec = min(runEnd * secPerFrame, durSec)
            if (endSec - startSec < 4.0) return
            val period = 60.0 / bpm
            val phase = gridPhase(flux, runStart, runEnd, period)
            val down = downbeatOrdinal(flux, runStart, runEnd, period, phase)
            out += BeatSection(startSec.toFloat(), endSec.toFloat(), bpm.toFloat(),
                phase.toFloat(), conf.toFloat(), down)
        }
        for (i in 1 until wins.size) {
            val w = wins[i]
            val meanBpm = runBpm / runN
            if (abs(w.bpm - meanBpm) / meanBpm <= 0.04) {
                runEnd = w.startF + winFrames; runBpm += w.bpm; runConf += w.conf; runN++
            } else {
                flush()
                runStart = w.startF; runEnd = w.startF + winFrames
                runBpm = w.bpm; runConf = w.conf; runN = 1
            }
        }
        flush()
        return out
    }

    private fun adaptiveOnset(flux: List<Float>, start: Int, len: Int): FloatArray {
        val out = FloatArray(len)
        val prefix = DoubleArray(len + 1)
        for (i in 0 until len) prefix[i + 1] = prefix[i] + flux[start + i]
        val halfWin = (0.4 * fps).roundToInt().coerceAtLeast(4)
        for (i in 0 until len) {
            val lo = max(0, i - halfWin)
            val hi = min(len, i + halfWin + 1)
            val localMean = (prefix[hi] - prefix[lo]) / (hi - lo)
            out[i] = (flux[start + i] - (localMean * 1.10).toFloat()).coerceAtLeast(0f)
        }
        return out
    }

    /** Normalized autocorrelation tempo of one onset-envelope window, 60..200 BPM. */
    private fun measureWindowTempo(flux: List<Float>, start: Int, len: Int): Pair<Double, Double>? {
        var mean = 0.0
        var peak = 0f
        var meanNorm = 0.0
        var peakNorm = 0f
        val hasNorm = start + len <= onsetNorm.size
        for (k in start until start + len) {
            val v = flux[k]
            mean += v
            if (v > peak) peak = v
            if (hasNorm) {
                val vn = onsetNorm[k]
                meanNorm += vn
                if (vn > peakNorm) peakNorm = vn
            }
        }
        mean /= len
        if (hasNorm) meanNorm /= len
        if (mean <= 0.0 || peak < mean * 1.35f || (hasNorm && (meanNorm < 0.008 || peakNorm < 0.04f))) return null

        val onsetEnv = adaptiveOnset(flux, start, len)
        var power = 0.0
        for (v in onsetEnv) power += v.toDouble() * v
        if (power <= 1e-8) return null

        val minLag = (60.0 / 200.0 * fps).roundToInt().coerceAtLeast(1)
        val maxLag = (60.0 / 60.0 * fps).roundToInt().coerceAtMost(len / 2)
        if (maxLag <= minLag) return null
        val top = minOf(maxLag * 4, len / 2)
        val acf = DoubleArray(top + 1)
        for (lag in minLag..top) {
            var sum = 0.0; var powA = 0.0; var powB = 0.0
            for (k in lag until len) {
                val a = onsetEnv[k].toDouble()
                val b = onsetEnv[k - lag].toDouble()
                sum += a * b
                powA += a * a
                powB += b * b
            }
            val denom = kotlin.math.sqrt(powA * powB)
            acf[lag] = if (denom > 1e-12) (sum / denom).coerceAtLeast(0.0) else 0.0
        }
        val sorted = (minLag..maxLag).map { acf[it] }.sorted()
        val median = sorted[sorted.size / 2]
        val bestLag = pickTempoLag(acf, minLag, maxLag, fps)
        val bestVal = if (bestLag > 0) acf[bestLag.roundToInt()] else 0.0
        val prominence = (bestVal - median).coerceAtLeast(0.0)
        if (bestLag <= 0.0 || bestVal < 0.14 || prominence < 0.04) return null
        val conf = (0.45 + ((bestVal - 0.14) * 1.4 + (prominence - 0.04) * 1.8)).coerceIn(0.0, 1.0)
        return (60.0 * fps / bestLag) to conf
    }

    /** Grid phase: the offset within one period maximizing onset flux at grid positions. */
    private fun gridPhase(flux: List<Float>, startF: Int, endF: Int, periodSec: Double): Double {
        val periodF = periodSec * fps
        val steps = periodF.roundToInt().coerceAtLeast(2)
        var bestOff = 0; var bestScore = -1.0
        for (off in 0 until steps) {
            var acc = 0.0; var n = 0
            var t = startF + off
            while (t < endF && t < flux.size) { acc += flux[t]; n++; t += steps }
            if (n > 0 && acc / n > bestScore) { bestScore = acc / n; bestOff = off }
        }
        return (startF + bestOff) / fps
    }

    /** Which beat ordinal of each 4-beat bar carries the most onset weight — the downbeat. */
    private fun downbeatOrdinal(flux: List<Float>, startF: Int, endF: Int, periodSec: Double, phaseSec: Double): Int {
        val periodF = periodSec * fps
        val steps = periodF.roundToInt().coerceAtLeast(1)
        val startGrid = (phaseSec * fps).roundToInt()
        val acc = DoubleArray(4)
        val cnt = IntArray(4)
        var t = startGrid
        var ord = 0
        while (t < endF && t < flux.size) {
            if (t >= startF) { acc[ord % 4] += flux[t]; cnt[ord % 4]++ }
            t += steps; ord++
        }
        var best = 0
        for (i in 1..3) if (cnt[i] > 0 && acc[i] / cnt[i] > acc[best] / max(1, cnt[best])) best = i
        return best
    }

    /**
     * Heuristic vocal-activity sections: sustained mid-band (300..3400Hz) energy share.
     * Voice is continuous and mid-heavy; percussion spikes, bass sits below, hats above.
     * Frame score = ratio × stability, smoothed over ~1s; regions above the adaptive cut
     * (mean + 0.5σ of active frames) merge, gaps under 1.2s close, fragments under 2s drop.
     * HONEST LIMIT: dense instrumental midrange (guitar walls, synth leads) imitates voice —
     * scores are hints for transition planning, never source separation.
     */
    private fun vocalSections(durSec: Double): List<VocalSection> {
        val n = voiceBandRatio.size
        if (n < 32 || segEnergy.size != n) return emptyList()
        val maxE = segEnergy.maxOrNull()?.takeIf { it > 0 } ?: return emptyList()
        // per-frame hint, zeroed in silence
        val raw = FloatArray(n) {
            if (segEnergy[it] < maxE * 0.01f) 0f
            else voiceBandRatio[it] * (0.45f + 0.55f * voiceBandStability[it])
        }
        val winF = max(1, (1.0 * fps).toInt())
        val smooth = FloatArray(n) { i ->
            var acc = 0f; var c = 0
            for (k in max(0, i - winF / 2)..min(n - 1, i + winF / 2)) { acc += raw[k]; c++ }
            acc / c
        }
        val active = smooth.filterIndexed { i, _ -> segEnergy[i] >= maxE * 0.01f }
        if (active.isEmpty()) return emptyList()
        val mean = active.average()
        val varr = active.map { (it - mean) * (it - mean) }.average()
        // Uniform texture (spread small vs level) defeats the adaptive cut by construction —
        // mean+0.4σ always rejects half of an all-vocal track. Decide absolutely instead:
        // sustained mid-band dominance IS voice; absence of it is instruments.
        if (sqrt(varr) < 0.3 * mean) {
            if (mean < 0.22) return emptyList()
            val score = (mean * 2.2).coerceIn(0.0, 1.0).toFloat()
            return listOf(VocalSection(0f, durSec.toFloat(), score))
        }
        val cut = mean + 0.4 * sqrt(varr)
        val secPerFrame = 1.0 / fps
        val out = mutableListOf<VocalSection>()
        var regionStart = -1
        var acc = 0.0; var cnt = 0
        fun close(endIdx: Int) {
            if (regionStart >= 0) {
                val s = regionStart * secPerFrame; val e = endIdx * secPerFrame
                if (e - s >= 2.0 && cnt > 0) out += VocalSection(s.toFloat(), e.toFloat(),
                    ((acc / cnt) * 2.2).coerceIn(0.0, 1.0).toFloat())
            }
            regionStart = -1; acc = 0.0; cnt = 0
        }
        var lastAbove = -1
        for (i in 0 until n) {
            if (smooth[i] >= cut) {
                if (regionStart < 0) regionStart = i
                acc += smooth[i]; cnt++; lastAbove = i
            } else if (regionStart >= 0 && i - lastAbove > 1.2 * fps) {
                close(lastAbove + 1)
            }
        }
        if (regionStart >= 0) close(lastAbove + 1)
        return out
    }

    /**
     * The beat lag among 60..200 BPM. Raw autocorrelation alone prefers multiples of the beat period (half tempo) and
     * dotted/triplet sub-patterns (2/3 tempo) — live: 121 BPM read as 61 and 138 as 92. Candidates are therefore scored by
     * harmonic support (the same period must also repeat at 2x and 4x) and a mild prior around 120 BPM (log-normal, sigma
     * 0.8 octave), and a faster candidate wins only when it has real support of its own.
     */
    private fun pickTempoLag(acf: DoubleArray, minLag: Int, maxLag: Int, fps: Double): Double {
        fun at(lag: Int) = if (lag in 0 until acf.size) acf[lag] else 0.0
        // Mean-centered envelopes give a large negative autocorrelation floor; strength is measured above it.
        val sorted = (minLag..maxLag).map { at(it) }.sorted()
        val floor = sorted[sorted.size / 2]
        // Onsets are impulses, so a beat period that falls between two lags is split across them: take the best of the
        // neighbourhood, interpolating the period itself.
        fun strength(lag: Double): Double {
            val c = lag.roundToInt()
            return ((c - 1)..(c + 1)).maxOf { (at(it) - floor).coerceAtLeast(0.0) }
        }
        var best = 0; var bestScore = 0.0
        for (lag in minLag..maxLag) {
            val base = (at(lag) - floor).coerceAtLeast(0.0)
            if (base <= 0.0) continue
            val bpm = 60.0 * fps / lag
            val octaves = ln(bpm / 120.0) / ln(2.0)
            val prior = exp(-0.5 * (octaves / 0.8) * (octaves / 0.8))
            val score = (base + 0.5 * strength(2.0 * lag) + 0.25 * strength(4.0 * lag)) * prior
            if (score > bestScore) { bestScore = score; best = lag }
        }
        if (best == 0) return 0.0
        // Raw autocorrelation also peaks at 1.5 and 2 beats. Move to the faster period (2/3 or 1/2 of the lag) when it has
        // real support of its own and stays inside the plausible range.
        var lag = best.toDouble()
        repeat(2) {
            // Only below 150 BPM: at higher tempos one lag step is >5% and neighbourhood peaks stop being evidence.
            val candidates = listOf(lag * 2.0 / 3.0, lag / 2.0).filter {
                it >= minLag - 0.5 && 60.0 * fps / it <= 150.0 && strength(it) >= 0.6 * strength(lag) }
            val faster = candidates.maxByOrNull { strength(it) } ?: return@repeat
            lag = faster
        }
        // Parabolic interpolation around the integer peak: one lag step is 5-15% of the tempo at this frame rate, which
        // quantized live tempos to 17 distinct values (e.g. 117.5, 129.2, 143.6).
        val c = lag.roundToInt().coerceIn(minLag + 1, maxLag - 1)
        val a = at(c - 1); val b = at(c); val d = at(c + 1)
        val denom = a - 2 * b + d
        val delta = if (denom < 0) (0.5 * (a - d) / denom).coerceIn(-0.5, 0.5) else 0.0
        return (c + delta).coerceIn(minLag.toDouble(), maxLag.toDouble())
    }

    private fun beatGrid(): Pair<Double, Double>? {
        val flux = onset
        if (flux.size < 32) return null
        val mean = flux.average()
        if (mean <= 0) return null
        val peak = flux.maxOrNull() ?: return null
        if (peak < mean * 1.35f) return null
        val meanNorm = if (onsetNorm.isNotEmpty()) onsetNorm.average() else 0.0
        val peakNorm = onsetNorm.maxOrNull() ?: 0f
        if (meanNorm < 0.008 || peakNorm < 0.04f) return null

        val onsetEnv = adaptiveOnset(flux, 0, flux.size)
        var power = 0.0
        for (v in onsetEnv) power += v.toDouble() * v
        if (power <= 1e-8) return null

        val minLag = (60.0 / 200.0 * fps).roundToInt().coerceAtLeast(1)
        val maxLag = (60.0 / 60.0 * fps).roundToInt().coerceAtMost(flux.size / 2)
        if (maxLag <= minLag) return null
        val top = minOf(maxLag * 4, flux.size / 2)
        val acf = DoubleArray(top + 1)
        for (lag in minLag..top) {
            var sum = 0.0; var powA = 0.0; var powB = 0.0
            for (k in lag until onsetEnv.size) {
                val a = onsetEnv[k].toDouble()
                val b = onsetEnv[k - lag].toDouble()
                sum += a * b
                powA += a * a
                powB += b * b
            }
            val denom = kotlin.math.sqrt(powA * powB)
            acf[lag] = if (denom > 1e-12) (sum / denom).coerceAtLeast(0.0) else 0.0
        }
        val sorted = (minLag..maxLag).map { acf[it] }.sorted()
        val median = sorted[sorted.size / 2]
        val bestLag = pickTempoLag(acf, minLag, maxLag, fps)
        val bestVal = if (bestLag > 0) acf[bestLag.roundToInt()] else 0.0
        val prominence = (bestVal - median).coerceAtLeast(0.0)
        if (bestLag <= 0.0 || bestVal < 0.14 || prominence < 0.04) return null
        val bpm = 60.0 * fps / bestLag
        // beat phase: first strong adaptive onset
        val posVals = onsetEnv.filter { it > 0f }.sorted()
        val threshold = if (posVals.isNotEmpty()) posVals[((posVals.size - 1) * 0.80).toInt()] else Float.MAX_VALUE
        val first = onsetEnv.indexOfFirst { it >= threshold }.takeIf { it >= 0 } ?: 0
        return bpm to (first / fps)
    }

    /**
     * Temperley key detection over the tuning-compensated time-integrated chroma.
     * Why not Krumhansl-Schmuckler: the K-S profiles carry a mathematical bias toward minor —
     * their minor profile's mean weighting over-fits mediant substitutions, so pop progressions
     * like I-iii-vi-IV systematically misclassify as the mediant minor key (E major → G# minor).
     * Temperley/Kostka-Payne probe-tone ratings equalize the major/minor mean weights and were
     * validated on popular music; the published values below are the literature constants
     * (Temperley 1999/2007), the same ones the Sona reference study recommends.
     */
    private fun detectKey(): Triple<Int, Boolean, Double>? {
        val total = chromaSum.sum()
        if (total <= 0) return null
        val c = tuningCompensatedChroma()
        val major = doubleArrayOf(5.0, 2.0, 3.5, 2.0, 4.5, 4.0, 2.0, 4.5, 2.0, 3.5, 1.5, 4.0)
        val minor = doubleArrayOf(5.0, 2.0, 3.5, 4.5, 2.0, 4.0, 2.0, 4.5, 3.5, 2.0, 4.0, 1.5)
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

    /** Measured global tuning deviation in semitone fraction (−0.5..+0.5), 0 when immeasurable. */
    private fun tuningOffsetSemis(): Double =
        if (fracWeight > 0) (fracWeightedSum / fracWeight).coerceIn(-0.5, 0.5) else 0.0

    /** Chroma rotated against the measured tuning offset: a sharp recording spreads energy
     *  upward across nominal pitch classes; shifting the vector back by the fractional offset
     *  (linear interpolation on the circle) re-centers partials on their true classes. */
    private fun tuningCompensatedChroma(): DoubleArray {
        val total = chromaSum.sum()
        if (total <= 0) return DoubleArray(12)
        val off = tuningOffsetSemis()
        val norm = DoubleArray(12) { chromaSum[it] / total }
        if (abs(off) < 0.02) return norm
        val out = DoubleArray(12)
        for (p in 0..11) {
            // true pitch p was measured at position p + off — gather proportionally
            val pos = p + off
            val lo = floor(pos).toInt(); val frac = pos - lo
            val a = ((lo % 12) + 12) % 12
            val b = ((lo + 1) % 12 + 12) % 12
            out[p] = norm[a] * (1 - frac) + norm[b] * frac
        }
        return out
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
    private fun energyMetrics(hasBeatGrid: Boolean): Pair<Double, Double> {
        val db = if (samples > 0) 10.0 * log10((totalSumSq / samples) + 1e-12) else -100.0
        val bpmConf = if (hasBeatGrid) 1.0 else 0.0
        val fluxNorm = if (frames > 0) fluxNormSum / frames else 0.0
        // reference-measured fluxNorm span on real music: 0.15 sparse/ambient … 0.30 dense percussion
        // Calibrated on 40 real tracks (fluxNorm 0.146..0.383, median 0.32): the old span 0.10..0.30 clipped 57% of a 475-track
        // library to exactly 1.0. The flux term now spans the observed range and the grid adds a bonus instead of a floor.
        val dance = (0.7 * ((fluxNorm - 0.14) / 0.25).coerceIn(0.0, 1.0) + 0.3 * bpmConf).coerceIn(0.0, 1.0)
        return db to dance
    }

    /** Rough mood proxy, reference-calibrated 2026-12-05 on 13 real tracks (see MoodReferenceTest
     *  and KNOWN_ISSUES KI-79). Arousal is loudness recentered for mastered music (−35…−5 dBFS
     *  RMS span — the loudness war compresses everything into it) plus spectral brightness plus
     *  inverted dynamics: brickwalled material reads intense, dynamic sparse material reads calm.
     *  Valence is brightness + major-mode — honest residual: in a compressed pop corpus it cannot
     *  tell sad-but-bright from happy (Mitski's Nobody measures euphoric — documented, weighted
     *  low downstream). */
    private fun mood(centroidHz: Double, lra: Double, key: Triple<Int, Boolean, Double>? = detectKey()): Pair<Double, Double> {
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
                val endSec = idx * secPerFrame
                if (curKind >= 0) out += Segment(segStart.toFloat(), endSec.toFloat(), curKind,
                    label(segStart, endSec, durSec, curKind))
                curKind = k; segStart = endSec
            }
        }
        if (curKind >= 0) out += Segment(segStart.toFloat(), durSec.toFloat(), curKind, label(segStart, durSec, durSec, curKind))
        // merge tiny segments (<1.5s) into neighbours — structure, not waveform
        val merged = mutableListOf<Segment>()
        for (s in out) {
            if (merged.isNotEmpty() && s.endSec - s.startSec < 4f && s.label != Segment.LBL_SILENCE) {
                val prev = merged.removeAt(merged.lastIndex)
                merged += prev.copy(endSec = s.endSec) // absorb micro-segment into predecessor
            } else merged += s
        }
        return merged.ifEmpty { out.takeLast(1) }
    }

    private fun label(startSec: Double, endSec: Double, durSec: Double, kind: Int): Int = when {
        kind == Segment.SILENCE -> Segment.LBL_SILENCE
        endSec < durSec * 0.15 -> Segment.LBL_INTRO
        startSec >= durSec * 0.72 && endSec >= durSec * 0.90 &&
            (kind != Segment.HIGH || startSec >= durSec * 0.85) -> Segment.LBL_OUTRO
        else -> Segment.LBL_BODY
    }
}
