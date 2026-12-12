package cord.kasane.music.neural

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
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
) : NeuralAudioAnalyzer {
    override val packId = store.pack.id
    override val packVersion = store.pack.version
    @Volatile private var closed = false
    override fun close() { closed = true }

    override suspend fun analyze(pcm16k: FloatArray): NeuralFeatures = infer(pcm16k, false)

    suspend fun analyzeExcerpts(pcm16k: FloatArray): NeuralFeatures {
        require(pcm16k.size == 96000 || pcm16k.size == 144000)
        return infer(pcm16k, true)
    }

    private suspend fun infer(pcm16k: FloatArray, separate: Boolean): NeuralFeatures = withContext(dispatcher) {
        require(pcm16k.size >= 48000 && pcm16k.all { it.isFinite() })
        check(!closed && store.pack == NeuralModelPack.ESSENTIA_MUSICNN && store.isEnabled() && store.verifyInstalled())
        val env = OrtEnvironment.getEnvironment()
        // Essentia centers the first frame at zero and discards incomplete 187-frame patches.
        val frames = (pcm16k.size - 1) / 256 + 2
        val available = 1 + (frames - 187) / 93
        val patches = if (separate) pcm16k.size / 48000 else min(20, available)
        val embeddings = Array(patches) { FloatArray(200) }
        val heads = Array(6) { FloatArray(2) }
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(1)
            options.setInterOpNumThreads(1)
            options.setCPUArenaAllocator(false)
            // Keep only one graph resident. Run each head on individual patches before averaging.
            store.pack.files.forEachIndexed { index, file ->
                ensureActive()
                check(!closed && store.isEnabled())
                env.createSession(store.fileOf(file).absolutePath, options).use { session ->
                    for (i in embeddings.indices) {
                        ensureActive()
                        check(!closed)
                        val base = index == 0
                        // Subsample long clips on the original grid, never between patch boundaries.
                        val start = ((available - 1L) * i / max(1, patches - 1)).toInt() * 93 * 256
                        val input = when {
                            !base -> embeddings[i]
                            separate -> mel(pcm16k, i * 48000, i * 48000)
                            else -> mel(pcm16k, start)
                        }
                        val shape = if (base) longArrayOf(1, 187, 96) else longArrayOf(1, 200)
                        val output = if (base) "embeddings" else session.outputNames.single()
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
                            session.run(mapOf(session.inputNames.single() to tensor), setOf(output)).use { result ->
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
        }
        NeuralFeatures(
            valence = heads[0][0], arousal = heads[0][1], happy = heads[1][0],
            sad = heads[2][1], relaxed = heads[3][1], aggressive = heads[4][0],
            danceable = heads[5][0],
            embedding = FloatArray(200) { k -> embeddings.sumOf { it[k].toDouble() }.toFloat() / patches },
        )
    }

    private val window = FloatArray(512) { (0.5 - 0.5 * cos(2 * PI * it / 511)).toFloat() }
    private val edges = DoubleArray(98) {
        val m = it * (15 + ln(8.0) * 27 / ln(6.4)) / 97
        if (m < 15) m * 1000 / 15 else 1000 * exp((m - 15) * ln(6.4) / 27)
    }

    // Essentia TensorflowInputMusiCNN: Slaney spacing, unit-area power filters, log compression.
    private fun mel(pcm: FloatArray, start: Int, boundary: Int = 0): FloatArray {
        val result = FloatArray(187 * 96)
        val re = FloatArray(512)
        val im = FloatArray(512)
        repeat(187) { frame ->
            for (i in re.indices) {
                val sample = start + frame * 256 + i - 256
                re[i] = if (sample >= boundary && sample < pcm.size) pcm[sample] * window[i] else 0f
            }
            im.fill(0f)
            val spectrum = Fft.magnitudes(re, im)
            repeat(96) { band ->
                val l = edges[band]
                val c = edges[band + 1]
                val r = edges[band + 2]
                var sum = 0.0
                for (k in ceil(l / 31.25).toInt()..min(255, (r / 31.25).toInt())) {
                    val hz = k * 31.25
                    sum += min((hz - l) / (c - l), (r - hz) / (r - c)) * spectrum[k] * spectrum[k]
                }
                result[frame * 96 + band] = log10(1 + 20000 * sum / (r - l)).toFloat()
            }
        }
        return result
    }
}
