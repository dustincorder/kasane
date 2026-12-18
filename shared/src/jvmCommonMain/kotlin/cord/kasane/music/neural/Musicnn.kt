package cord.kasane.music.neural

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import cord.kasane.music.analysis.Fft
import java.nio.FloatBuffer
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Local inference only. DEAM scores retain their native scale. */
class Musicnn(
    private val store: NeuralModelStore,
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default,
    private val threads: () -> Int = { 1 },
) : NeuralAudioAnalyzer {
    override val packId = store.pack.id
    override val packVersion = store.pack.version
    @Volatile private var closed = false
    private val sessionLock = Any()
    private val sessions = arrayOfNulls<OrtSession>(NeuralModelPack.ESSENTIA_MUSICNN.files.size)
    private var loadedThreads = 0
    @Volatile private var verified = false

    fun releaseSessions() {
        synchronized(sessionLock) {
            for (i in sessions.indices) {
                runCatching { sessions[i]?.close() }
                sessions[i] = null
            }
            loadedThreads = 0
            verified = false
        }
    }

    override fun close() {
        closed = true
        releaseSessions()
    }

    override suspend fun analyze(pcm16k: FloatArray): NeuralFeatures = infer(pcm16k, separate = false, includeDanceability = true)

    suspend fun analyzeExcerpts(pcm16k: FloatArray): NeuralFeatures {
        require(pcm16k.size == 96000 || pcm16k.size == 144000)
        // Danceability head is saturated in production (docs/architecture/neural-analysis.md) and ignored.
        return infer(pcm16k, separate = true, includeDanceability = false)
    }

    private fun ensureSession(index: Int, env: OrtEnvironment, desiredThreads: Int): OrtSession {
        synchronized(sessionLock) {
            check(!closed && store.pack == NeuralModelPack.ESSENTIA_MUSICNN && store.isEnabled())
            if (loadedThreads != 0 && loadedThreads != desiredThreads) {
                for (i in sessions.indices) {
                    runCatching { sessions[i]?.close() }
                    sessions[i] = null
                }
            }
            sessions[index]?.let { return it }
            val file = store.pack.files[index]
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(desiredThreads)
                options.setInterOpNumThreads(1)
                options.setCPUArenaAllocator(false)
                val s = env.createSession(store.fileOf(file).absolutePath, options)
                sessions[index] = s
                loadedThreads = desiredThreads
                return s
            }
        }
    }

    private suspend fun infer(pcm16k: FloatArray, separate: Boolean, includeDanceability: Boolean): NeuralFeatures = withContext(dispatcher) {
        require(pcm16k.size >= 48000 && pcm16k.all { it.isFinite() })
        check(!closed && store.pack == NeuralModelPack.ESSENTIA_MUSICNN && store.isEnabled())
        if (!verified) {
            check(store.verifyInstalled())
            verified = true
        }
        val env = OrtEnvironment.getEnvironment()
        // Essentia centers the first frame at zero and discards incomplete 187-frame patches.
        val frames = (pcm16k.size - 1) / 256 + 2
        val available = 1 + (frames - 187) / 93
        val patches = if (separate) pcm16k.size / 48000 else min(20, available)
        val embeddings = Array(patches) { FloatArray(200) }
        val heads = Array(6) { FloatArray(2) }
        val activeThreads = threads().coerceIn(1, 2)
        val modelCount = if (includeDanceability) store.pack.files.size else store.pack.files.size - 1

        // Precompute mel patches once for the base model.
        val melPatches = Array(patches) { i ->
            ensureActive()
            val start = ((available - 1L) * i / max(1, patches - 1)).toInt() * 93 * 256
            if (separate) mel(pcm16k, i * 48000, i * 48000) else mel(pcm16k, start)
        }

        for (index in 0 until modelCount) {
            ensureActive()
            check(!closed && store.isEnabled())
            val session = ensureSession(index, env, activeThreads)
            val base = index == 0
            val outputName = if (base) "embeddings" else session.outputNames.single()
            val inputName = session.inputNames.single()
            val supportsBatch = patches > 1 && runCatching {
                (session.inputInfo[inputName]?.info as? TensorInfo)?.shape?.getOrNull(0)?.let { it <= 0L } == true
            }.getOrDefault(false)

            var batchedOk = false
            if (supportsBatch) {
                batchedOk = runCatching {
                    val flat = FloatArray(if (base) patches * 187 * 96 else patches * 200)
                    for (i in 0 until patches) {
                        val src = if (base) melPatches[i] else embeddings[i]
                        System.arraycopy(src, 0, flat, i * src.size, src.size)
                    }
                    val shape = if (base) longArrayOf(patches.toLong(), 187, 96) else longArrayOf(patches.toLong(), 200)
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(flat), shape).use { tensor ->
                        session.run(mapOf(inputName to tensor), setOf(outputName)).use { result ->
                            val values = (result[0] as OnnxTensor).floatBuffer
                            val stride = if (base) 200 else 2
                            check(values.remaining() == patches * stride)
                            for (i in 0 until patches) {
                                val target = if (base) embeddings[i] else heads[index - 1]
                                for (k in 0 until stride) {
                                    val value = values.get()
                                    check(value.isFinite())
                                    target[k] += if (base) value else value / patches
                                }
                            }
                        }
                    }
                    true
                }.getOrDefault(false)
            }

            if (!batchedOk) {
                for (i in 0 until patches) {
                    ensureActive()
                    check(!closed)
                    val input = if (base) melPatches[i] else embeddings[i]
                    val shape = if (base) longArrayOf(1, 187, 96) else longArrayOf(1, 200)
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
                        session.run(mapOf(inputName to tensor), setOf(outputName)).use { result ->
                            val values = (result[0] as OnnxTensor).floatBuffer
                            val target = if (base) embeddings[i] else heads[index - 1]
                            check(values.remaining() == target.size)
                            for (k in target.indices) {
                                val value = values.get()
                                check(value.isFinite())
                                target[k] += if (base) value else value / patches
                            }
                        }
                    }
                }
            }
        }
        NeuralFeatures(
            valence = heads[0][0], arousal = heads[0][1], happy = heads[1][0],
            sad = heads[2][1], relaxed = heads[3][1], aggressive = heads[4][0],
            danceable = if (includeDanceability) heads[5][0] else null,
            embedding = FloatArray(200) { k -> embeddings.sumOf { it[k].toDouble() }.toFloat() / patches },
        )
    }

    private fun mel(pcm: FloatArray, start: Int, boundary: Int = 0): FloatArray =
        melPatch(pcm, start, boundary)

    companion object {
        private val window = FloatArray(512) { (0.5 - 0.5 * cos(2 * PI * it / 511)).toFloat() }
        private val edges = DoubleArray(98) {
            val m = it * (15 + ln(8.0) * 27 / ln(6.4)) / 97
            if (m < 15) m * 1000 / 15 else 1000 * exp((m - 15) * ln(6.4) / 27)
        }
        private val bandStartBin = IntArray(96)
        private val bandWeights = Array(96) { band ->
            val l = edges[band]
            val c = edges[band + 1]
            val r = edges[band + 2]
            val lo = ceil(l / 31.25).toInt()
            val hi = min(255, (r / 31.25).toInt())
            bandStartBin[band] = lo
            val scale = 20000.0 / (r - l)
            if (hi < lo) DoubleArray(0) else DoubleArray(hi - lo + 1) { idx ->
                val hz = (lo + idx) * 31.25
                min((hz - l) / (c - l), (r - hz) / (r - c)) * scale
            }
        }

        // Essentia TensorflowInputMusiCNN: Slaney spacing, unit-area power filters, log compression.
        internal fun melPatch(pcm: FloatArray, start: Int, boundary: Int = 0): FloatArray {
            val result = FloatArray(187 * 96)
            val re = FloatArray(512)
            val im = FloatArray(512)
            val spectrum = FloatArray(256)
            val power = DoubleArray(256)
            repeat(187) { frame ->
                for (i in re.indices) {
                    val sample = start + frame * 256 + i - 256
                    re[i] = if (sample >= boundary && sample < pcm.size) pcm[sample] * window[i] else 0f
                }
                im.fill(0f)
                Fft.magnitudesInto(re, im, spectrum)
                for (k in 0 until 256) {
                    val s = spectrum[k].toDouble()
                    power[k] = s * s
                }
                val rowOffset = frame * 96
                for (band in 0 until 96) {
                    val lo = bandStartBin[band]
                    val w = bandWeights[band]
                    var sum = 0.0
                    for (j in w.indices) sum += w[j] * power[lo + j]
                    result[rowOffset + band] = log10(1.0 + sum).toFloat()
                }
            }
            return result
        }
    }
}
