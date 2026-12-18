package cord.kasane.music.neural

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import cord.kasane.music.analysis.Fft
import cord.kasane.music.analysis.VocalSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * FireRedVAD Stream-VAD ONNX inference (16 kHz mono PCM -> 80-dim Kaldi log-mel fbank -> CMVN ->
 * 8-block DFSMN streaming ONNX -> [VocalSection] segments).
 */
class FireRedVad(
    private val store: NeuralModelStore,
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    @Serializable
    private data class CmvnData(
        val dim: Int = 80,
        val means: List<Float>,
        val inv_stddevs: List<Float>,
    )

    private val sessionLock = Any()
    private var session: OrtSession? = null
    private var cmvn: CmvnData? = null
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

    private fun ensureSessionAndCmvn(env: OrtEnvironment): Pair<OrtSession, CmvnData> {
        synchronized(sessionLock) {
            check(!closed && store.pack == NeuralModelPack.FIRERED_VAD && store.isEnabled())
            val c = cmvn ?: run {
                val cmvnFile = store.fileOf(store.pack.files[1])
                Json { ignoreUnknownKeys = true }.decodeFromString<CmvnData>(cmvnFile.readText())
                    .also { require(it.means.size == 80 && it.inv_stddevs.size == 80); cmvn = it }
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
        val probs = FloatArray(totalFrames)

        // Initialize 8 FSMN block caches: [1, 128, 10]
        var caches = Array(NUM_BLOCKS) { FloatArray(PROJ_DIM * CACHE_LEN) }
        val chunkFrames = 100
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
                    flatFeat[rowOff + m] = (frame[m] - cmvnData.means[m]) * cmvnData.inv_stddevs[m]
                }
            }

            val inputs = HashMap<String, OnnxTensor>(9)
            try {
                inputs["feat"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(flatFeat), longArrayOf(1, count.toLong(), NUM_MEL_BINS.toLong()))
                for (b in 0 until NUM_BLOCKS) {
                    inputs["cache_$b"] = OnnxTensor.createTensor(
                        env,
                        FloatBuffer.wrap(caches[b]),
                        longArrayOf(1, PROJ_DIM.toLong(), CACHE_LEN.toLong()),
                    )
                }
                ortSession.run(inputs).use { result ->
                    val probsBuf = (result[0] as OnnxTensor).floatBuffer
                    for (t in 0 until count) {
                        val p = probsBuf.get()
                        probs[startFrame + t] = if (p.isFinite()) p.coerceIn(0f, 1f) else 0f
                    }
                    for (b in 0 until NUM_BLOCKS) {
                        val nextBuf = (result[b + 1] as OnnxTensor).floatBuffer
                        val nextArr = FloatArray(nextBuf.remaining())
                        nextBuf.get(nextArr)
                        caches[b] = nextArr
                    }
                }
            } finally {
                inputs.values.forEach { runCatching { it.close() } }
            }
            startFrame += count
        }

        probsToVocalSections(probs, frameShiftSec = FRAME_SHIFT.toFloat() / SAMPLE_RATE, offsetSec = offsetSec)
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_LEN = 400 // 25 ms @ 16 kHz
        private const val FRAME_SHIFT = 160 // 10 ms @ 16 kHz
        private const val FFT_SIZE = 512
        private const val NUM_MEL_BINS = 80
        private const val NUM_BLOCKS = 8
        private const val PROJ_DIM = 128
        private const val CACHE_LEN = 10
        private const val PRE_EMPHASIS = 0.97f

        private val poveyWindow = FloatArray(FRAME_LEN) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i / (FRAME_LEN - 1))).pow(0.85).toFloat()
        }

        private fun hzToMel(hz: Double): Double = 1127.0 * ln(1.0 + hz / 700.0)

        private val melStartBin = IntArray(NUM_MEL_BINS)
        private val melWeights = Array(NUM_MEL_BINS) { m ->
            val lowFreq = 20.0
            val highFreq = SAMPLE_RATE * 0.5
            val melLow = hzToMel(lowFreq)
            val melHigh = hzToMel(highFreq)
            val melDelta = (melHigh - melLow) / (NUM_MEL_BINS + 1)
            val leftMel = melLow + m * melDelta
            val centerMel = melLow + (m + 1) * melDelta
            val rightMel = melLow + (m + 2) * melDelta
            val fftBinWidth = SAMPLE_RATE.toDouble() / FFT_SIZE
            val lo = ((700.0 * (exp(leftMel / 1127.0) - 1.0)) / fftBinWidth).toInt().coerceIn(0, FFT_SIZE / 2 - 1)
            val hi = min(FFT_SIZE / 2 - 1, ((700.0 * (exp(rightMel / 1127.0) - 1.0)) / fftBinWidth).toInt() + 1)
            melStartBin[m] = lo
            if (hi < lo) DoubleArray(0) else DoubleArray(hi - lo + 1) { idx ->
                val mel = hzToMel((lo + idx) * fftBinWidth)
                val up = (mel - leftMel) / (centerMel - leftMel)
                val down = (rightMel - mel) / (rightMel - centerMel)
                max(0.0, min(up, down))
            }
        }

        /** Extracts Kaldi-compatible 80-dim log-mel filterbank frames at 16 kHz (25ms window, 10ms hop). */
        internal fun extractFbank(pcm16k: FloatArray): Array<FloatArray> {
            if (pcm16k.size < FRAME_LEN) return emptyArray()
            val numFrames = 1 + (pcm16k.size - FRAME_LEN) / FRAME_SHIFT
            val re = FloatArray(FFT_SIZE)
            val im = FloatArray(FFT_SIZE)
            val mag = FloatArray(FFT_SIZE / 2)
            val power = DoubleArray(FFT_SIZE / 2)
            val winBuf = FloatArray(FRAME_LEN)

            return Array(numFrames) { f ->
                val start = f * FRAME_SHIFT
                var mean = 0.0
                for (i in 0 until FRAME_LEN) {
                    val s = pcm16k[start + i] * 32768f
                    winBuf[i] = s
                    mean += s
                }
                val dc = (mean / FRAME_LEN).toFloat()
                re.fill(0f)
                im.fill(0f)
                var prev = winBuf[0] - dc
                re[0] = (prev * (1f - PRE_EMPHASIS)) * poveyWindow[0]
                for (i in 1 until FRAME_LEN) {
                    val cur = winBuf[i] - dc
                    re[i] = (cur - PRE_EMPHASIS * prev) * poveyWindow[i]
                    prev = cur
                }
                Fft.magnitudesInto(re, im, mag)
                for (k in 0 until FFT_SIZE / 2) {
                    val v = mag[k].toDouble()
                    power[k] = v * v
                }
                FloatArray(NUM_MEL_BINS) { m ->
                    val lo = melStartBin[m]
                    val w = melWeights[m]
                    var sum = 0.0
                    for (j in w.indices) sum += w[j] * power[lo + j]
                    ln(max(sum, 1.1920929e-7)).toFloat()
                }
            }
        }

        /**
         * Hysteresis post-processing: onset >= 0.50, offset < 0.35, merges gaps < 0.40s,
         * and drops transient blips < 0.25s.
         */
        internal fun probsToVocalSections(
            probs: FloatArray,
            frameShiftSec: Float = 0.01f,
            offsetSec: Float = 0f,
        ): List<VocalSection> {
            if (probs.isEmpty()) return emptyList()
            val rawSegments = mutableListOf<Triple<Int, Int, Float>>()
            var active = false
            var segStart = 0
            var probSum = 0f
            for (i in probs.indices) {
                val p = probs[i]
                if (!active) {
                    if (p >= 0.50f) {
                        active = true
                        segStart = i
                        probSum = p
                    }
                } else {
                    if (p < 0.35f) {
                        val len = i - segStart
                        rawSegments += Triple(segStart, i, probSum / len)
                        active = false
                    } else {
                        probSum += p
                    }
                }
            }
            if (active) {
                val len = probs.size - segStart
                rawSegments += Triple(segStart, probs.size, probSum / len)
            }

            val minDurFrames = (0.25f / frameShiftSec).toInt()
            val maxGapFrames = (0.40f / frameShiftSec).toInt()
            val merged = mutableListOf<Triple<Int, Int, Float>>()
            for (seg in rawSegments) {
                if (seg.second - seg.first < minDurFrames) continue
                val prev = merged.lastOrNull()
                if (prev != null && seg.first - prev.second <= maxGapFrames) {
                    val prevLen = prev.second - prev.first
                    val curLen = seg.second - seg.first
                    val avg = (prev.third * prevLen + seg.third * curLen) / (prevLen + curLen)
                    merged[merged.lastIndex] = Triple(prev.first, seg.second, avg)
                } else {
                    merged += seg
                }
            }

            return merged.map { (s, e, conf) ->
                VocalSection(
                    startSec = offsetSec + s * frameShiftSec,
                    endSec = offsetSec + e * frameShiftSec,
                    score = conf.coerceIn(0f, 1f),
                )
            }
        }
    }
}
