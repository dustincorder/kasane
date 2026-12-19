package cord.kasane.music.neural

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import cord.kasane.music.analysis.Fft
import cord.kasane.music.analysis.VocalSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * FireRedVAD AED ONNX inference (16 kHz mono PCM -> 80-dim Kaldi log-mel fbank -> Kaldi CMVN ->
 * non-streaming DFSMN AED `[speech, singing, music]` -> compact [VocalSection] segments).
 */
class FireRedVad(
    private val store: NeuralModelStore,
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    data class CmvnStats(
        val means: FloatArray,
        val invStd: FloatArray,
    )

    private val sessionLock = Any()
    private var session: OrtSession? = null
    private var cmvn: CmvnStats? = null
    @Volatile private var closed = false
    @Volatile private var verified = false

    fun releaseSession() {
        synchronized(sessionLock) {
            runCatching { session?.close() }
            session = null
            verified = false
        }
    }

    override fun close() {
        closed = true
        releaseSession()
    }

    private fun ensureSessionAndCmvn(env: OrtEnvironment): Pair<OrtSession, CmvnStats> {
        synchronized(sessionLock) {
            check(!closed && store.pack == NeuralModelPack.FIRERED_VAD && store.isEnabled())
            val c = cmvn ?: run {
                val arkBytes = store.fileOf(store.pack.files[1]).readBytes()
                parseKaldiCmvnArk(arkBytes).also { cmvn = it }
            }
            val s = session ?: OrtSession.SessionOptions().use { opts ->
                opts.setIntraOpNumThreads(1)
                opts.setInterOpNumThreads(1)
                opts.setCPUArenaAllocator(false)
                env.createSession(store.fileOf(store.pack.files[0]).absolutePath, opts).also { session = it }
            }
            return s to c
        }
    }

    suspend fun detectVocals(pcm16k: FloatArray, offsetSec: Float = 0f): List<VocalSection> = withContext(dispatcher) {
        if (pcm16k.size < FRAME_LEN) return@withContext emptyList()
        check(!closed && store.pack == NeuralModelPack.FIRERED_VAD && store.isEnabled())
        if (!verified) {
            check(store.verifyInstalled())
            verified = true
        }
        val env = OrtEnvironment.getEnvironment()
        val (ortSession, cmvnData) = ensureSessionAndCmvn(env)

        val rawFbank = extractFbank(pcm16k)
        if (rawFbank.isEmpty()) return@withContext emptyList()
        val totalFrames = rawFbank.size
        val rawScores = FloatArray(totalFrames)

        // Process in bounded 30s chunks (3000 frames) so peak tensor RAM stays modest on older devices.
        val chunkFrames = 3000
        var startFrame = 0
        while (startFrame < totalFrames) {
            ensureActive()
            check(!closed)
            val count = min(chunkFrames, totalFrames - startFrame)
            val flatFeat = FloatArray(count * NUM_MEL_BINS)
            for (t in 0 until count) {
                val frame = rawFbank[startFrame + t]
                val rowOff = t * NUM_MEL_BINS
                for (m in 0 until NUM_MEL_BINS) {
                    flatFeat[rowOff + m] = (frame[m] - cmvnData.means[m]) * cmvnData.invStd[m]
                }
            }

            var featTensor: OnnxTensor? = null
            try {
                featTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(flatFeat),
                    longArrayOf(1, count.toLong(), NUM_MEL_BINS.toLong()),
                )
                ortSession.run(mapOf("feat" to featTensor)).use { result ->
                    val outBuf = (result[0] as OnnxTensor).floatBuffer
                    for (t in 0 until count) {
                        val speech = if (outBuf.hasRemaining()) outBuf.get() else 0f
                        val singing = if (outBuf.hasRemaining()) outBuf.get() else 0f
                        if (outBuf.hasRemaining()) outBuf.get() // music class
                        rawScores[startFrame + t] = frameVocalScore(speech, singing)
                    }
                }
            } finally {
                runCatching { featTensor?.close() }
            }
            startFrame += count
        }

        val smoothed = smooth(rawScores, SMOOTH_WINDOW)
        aggregateVocalSections(
            pcm16k = pcm16k,
            frameScores = smoothed,
            offsetSec = offsetSec,
        )
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_LEN = 400 // 25 ms @ 16 kHz
        private const val FRAME_SHIFT = 160 // 10 ms @ 16 kHz
        private const val FFT_SIZE = 512
        private const val NUM_MEL_BINS = 80
        private const val PRE_EMPH = 0.97f
        private const val LOW_FREQ = 20.0
        private const val HIGH_FREQ = 8000.0
        private const val SMOOTH_WINDOW = 5 // 50 ms centered moving average
        private const val BIN_SEC = 0.25f

        private val poveyWindow = FloatArray(FRAME_LEN) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i / (FRAME_LEN - 1))).pow(0.85).toFloat()
        }

        // Sparse HTK 80-bin mel filterbank over 257 FFT bins (0..8000 Hz at 16 kHz).
        private val melBins: Array<Pair<Int, FloatArray>> by lazy { buildMelFilterbank() }

        private fun hzToMel(hz: Double): Double = 1127.0 * ln(1.0 + hz / 700.0)

        private fun buildMelFilterbank(): Array<Pair<Int, FloatArray>> {
            val numBins = FFT_SIZE / 2 + 1
            val melLow = hzToMel(LOW_FREQ)
            val melHigh = hzToMel(HIGH_FREQ)
            val melDelta = (melHigh - melLow) / (NUM_MEL_BINS + 1)
            val fftBinWidth = SAMPLE_RATE.toDouble() / FFT_SIZE

            return Array(NUM_MEL_BINS) { m ->
                val leftMel = melLow + m * melDelta
                val centerMel = melLow + (m + 1) * melDelta
                val rightMel = melLow + (m + 2) * melDelta
                var first = -1
                val weights = ArrayList<Float>()
                for (k in 0 until numBins - 1) {
                    val mel = hzToMel(k * fftBinWidth)
                    val up = (mel - leftMel) / (centerMel - leftMel)
                    val down = (rightMel - mel) / (rightMel - centerMel)
                    val w = min(up, down).toFloat()
                    if (w > 0f) {
                        if (first < 0) first = k
                        weights += w
                    } else if (first >= 0) {
                        break
                    }
                }
                if (first < 0) (0 to FloatArray(0)) else (first to weights.toFloatArray())
            }
        }

        /**
         * Parses a Kaldi binary double matrix (`\0BDM `, rows=2, cols=81) from `cmvn.ark` and
         * computes per-bin `means` and `invStd` matching `kaldiio` + FireRedVAD.
         */
        internal fun parseKaldiCmvnArk(bytes: ByteArray): CmvnStats {
            require(bytes.size >= 15 && bytes[0] == 0.toByte() && bytes[1] == 'B'.code.toByte()) {
                "Invalid Kaldi binary header in cmvn.ark"
            }
            val tag = String(bytes, 2, 3, Charsets.US_ASCII)
            require(tag == "DM ") { "Expected Kaldi DM matrix in cmvn.ark, got '$tag'" }
            val buf = ByteBuffer.wrap(bytes, 5, bytes.size - 5).order(ByteOrder.LITTLE_ENDIAN)
            require(buf.get().toInt() == 4) { "Invalid rows header size in cmvn.ark" }
            val rows = buf.int
            require(buf.get().toInt() == 4) { "Invalid cols header size in cmvn.ark" }
            val cols = buf.int
            require(rows == 2 && cols == NUM_MEL_BINS + 1) {
                "Unexpected CMVN shape ${rows}x$cols"
            }
            require(buf.remaining() >= rows * cols * 8) { "Truncated cmvn.ark data" }
            val row0 = DoubleArray(cols) { buf.double }
            val row1 = DoubleArray(cols) { buf.double }
            val count = row0[NUM_MEL_BINS]
            require(count > 0.0) { "Invalid CMVN frame count $count" }

            val means = FloatArray(NUM_MEL_BINS)
            val invStd = FloatArray(NUM_MEL_BINS)
            for (i in 0 until NUM_MEL_BINS) {
                val mean = row0[i] / count
                val variance = max(row1[i] / count - mean * mean, 1e-20)
                means[i] = mean.toFloat()
                invStd[i] = (1.0 / sqrt(variance)).toFloat()
            }
            return CmvnStats(means = means, invStd = invStd)
        }

        internal fun frameVocalScore(speech: Float, singing: Float): Float {
            val s = if (speech.isFinite()) speech else 0f
            val g = if (singing.isFinite()) singing else 0f
            return max(s, g).coerceIn(0f, 1f)
        }

        internal fun smooth(values: FloatArray, width: Int = SMOOTH_WINDOW): FloatArray {
            if (values.isEmpty() || width <= 1) return values.copyOf()
            val half = width / 2
            return FloatArray(values.size) { i ->
                val lo = max(0, i - half)
                val hi = min(values.lastIndex, i + half)
                var sum = 0f
                for (j in lo..hi) sum += values[j]
                sum / (hi - lo + 1)
            }
        }

        /**
         * Extracts 80-dim Kaldi-compatible log-mel fbank features from 16 kHz mono float PCM.
         * Scales normalized `[-1, 1]` PCM by `32768f` to match Kaldi's 16-bit integer scale.
         */
        internal fun extractFbank(pcm16k: FloatArray): Array<FloatArray> {
            if (pcm16k.size < FRAME_LEN) return emptyArray()
            val numFrames = (pcm16k.size - FRAME_LEN) / FRAME_SHIFT + 1
            val re = FloatArray(FFT_SIZE)
            val im = FloatArray(FFT_SIZE)
            val power = FloatArray(FFT_SIZE / 2 + 1)
            val floor = exp(-50.0).toFloat()

            return Array(numFrames) { f ->
                val offset = f * FRAME_SHIFT
                var mean = 0.0
                for (i in 0 until FRAME_LEN) {
                    mean += pcm16k[offset + i] * 32768.0
                }
                mean /= FRAME_LEN

                var prev = 0f
                for (i in 0 until FRAME_LEN) {
                    val x = pcm16k[offset + i] * 32768f - mean.toFloat()
                    val emph = if (i == 0) x * (1f - PRE_EMPH) else x - PRE_EMPH * prev
                    prev = x
                    re[i] = emph * poveyWindow[i]
                }
                for (i in FRAME_LEN until FFT_SIZE) re[i] = 0f
                im.fill(0f)
                Fft.forward(re, im)

                power[0] = re[0] * re[0]
                power[FFT_SIZE / 2] = re[FFT_SIZE / 2] * re[FFT_SIZE / 2]
                for (k in 1 until FFT_SIZE / 2) {
                    val rk = re[k]
                    val ik = im[k]
                    power[k] = rk * rk + ik * ik
                }

                FloatArray(NUM_MEL_BINS) { m ->
                    val (first, w) = melBins[m]
                    var energy = 0f
                    for (j in w.indices) {
                        energy += power[first + j] * w[j]
                    }
                    ln(max(energy, floor))
                }
            }
        }

        /**
         * Aggregates 10 ms frame scores into 250 ms energy-gated buckets (zeroing digital silence)
         * and merges consecutive active buckets with similar score so serialized [TrackAnalysis]
         * stays compact (well under 10 KB).
         */
        internal fun aggregateVocalSections(
            pcm16k: FloatArray,
            frameScores: FloatArray,
            offsetSec: Float = 0f,
            binSec: Float = BIN_SEC,
        ): List<VocalSection> {
            if (frameScores.isEmpty() || pcm16k.size < FRAME_LEN) return emptyList()
            val totalSec = pcm16k.size.toFloat() / SAMPLE_RATE
            val bins = ArrayList<VocalSection>()
            var relStart = 0f
            while (relStart + 0.05f < totalSec) {
                val relEnd = min(totalSec, relStart + binSec)
                val s0 = (relStart * SAMPLE_RATE).toInt().coerceIn(0, pcm16k.size)
                val s1 = (relEnd * SAMPLE_RATE).toInt().coerceIn(s0, pcm16k.size)
                if (s1 > s0) {
                    var sqSum = 0.0
                    for (i in s0 until s1) {
                        val v = pcm16k[i].toDouble()
                        sqSum += v * v
                    }
                    val score = if (sqSum / (s1 - s0) < 1e-8) {
                        0f
                    } else {
                        val f0 = (relStart * 100f).toInt().coerceIn(0, frameScores.lastIndex)
                        val f1 = (relEnd * 100f).toInt().coerceIn(f0, frameScores.lastIndex)
                        var sum = 0.0
                        for (f in f0..f1) sum += frameScores[f]
                        (sum / (f1 - f0 + 1)).toFloat().coerceIn(0f, 1f)
                    }
                    if (score >= 0.08f) {
                        bins += VocalSection(offsetSec + relStart, offsetSec + relEnd, score)
                    }
                }
                relStart = relEnd
            }
            if (bins.isEmpty()) return emptyList()

            val merged = ArrayList<VocalSection>(bins.size)
            var cur = bins[0]
            var curDur = cur.endSec - cur.startSec
            for (i in 1 until bins.size) {
                val next = bins[i]
                val nextDur = next.endSec - next.startSec
                if (next.startSec - cur.endSec <= 0.02f && abs(next.score - cur.score) <= 0.12f) {
                    val totalDur = curDur + nextDur
                    val avgScore = ((cur.score * curDur) + (next.score * nextDur)) / totalDur
                    cur = VocalSection(cur.startSec, next.endSec, avgScore.coerceIn(0f, 1f))
                    curDur = totalDur
                } else {
                    merged += cur
                    cur = next
                    curDur = nextDur
                }
            }
            merged += cur
            return merged
        }
    }
}
