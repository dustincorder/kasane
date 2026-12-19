package cord.kasane.music.neural

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import cord.kasane.music.analysis.Fft
import java.nio.FloatBuffer
import kotlin.math.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Local ONNX inference using Essentia Discogs-EffNet (1280-d embeddings + 400 styles)
 * paired with the MTG-Jamendo Mood/Theme head (56 classes).
 */
class DiscogsEffNet(
    private val store: NeuralModelStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val threads: () -> Int = { 1 },
) : NeuralAudioAnalyzer {
    override val packId = store.pack.id
    override val packVersion = store.pack.version
    @Volatile private var closed = false
    private val sessionLock = Any()
    private val sessions = arrayOfNulls<OrtSession>(2)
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

    override suspend fun analyze(pcm16k: FloatArray): NeuralFeatures {
        require(pcm16k.size >= 32_768 && pcm16k.all { it.isFinite() })
        val frames = (pcm16k.size - 1) / HOP_SIZE + 2
        val available = max(1, 1 + (frames - PATCH_FRAMES) / PATCH_HOP)
        val patches = min(20, available)
        val melPatches = Array(patches) { i ->
            val start = ((available - 1L) * i / max(1, patches - 1)).toInt() * PATCH_HOP * HOP_SIZE
            melPatch(pcm16k, start)
        }
        return inferPatches(melPatches)
    }

    suspend fun analyzeExcerpts(pcm16k: FloatArray): NeuralFeatures {
        require((pcm16k.size == 96_000 || pcm16k.size == 144_000) && pcm16k.all { it.isFinite() })
        val excerptCount = pcm16k.size / EXCERPT_SAMPLES
        val melPatches = Array(excerptCount * 2) { idx ->
            val excerptIdx = idx / 2
            val boundary = excerptIdx * EXCERPT_SAMPLES
            val endBoundary = boundary + EXCERPT_SAMPLES
            val start = if (idx % 2 == 0) boundary else boundary + 59 * HOP_SIZE
            melPatch(pcm16k, start, boundary, endBoundary)
        }
        return inferPatches(melPatches)
    }

    private fun ensureSession(index: Int, env: OrtEnvironment, desiredThreads: Int): OrtSession {
        synchronized(sessionLock) {
            check(!closed && store.pack == NeuralModelPack.ESSENTIA_DISCOGS_EFFNET && store.isEnabled())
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

    private suspend fun inferPatches(melPatches: Array<FloatArray>): NeuralFeatures = withContext(dispatcher) {
        val patches = melPatches.size
        require(patches >= 1)
        check(!closed && store.pack == NeuralModelPack.ESSENTIA_DISCOGS_EFFNET && store.isEnabled())
        if (!verified) {
            check(store.verifyInstalled())
            verified = true
        }
        val env = OrtEnvironment.getEnvironment()
        val activeThreads = threads().coerceIn(1, 2)

        val embeddings = Array(patches) { FloatArray(EMBEDDING_DIM) }
        val avgStyles = FloatArray(STYLE_COUNT)
        val avgEmbedding = FloatArray(EMBEDDING_DIM)

        val effSession = ensureSession(0, env, activeThreads)
        val effBatched = if (patches > 1) {
            runCatching {
                val flat = FloatArray(patches * PATCH_FRAMES * NUM_BANDS)
                for (i in 0 until patches) {
                    System.arraycopy(melPatches[i], 0, flat, i * melPatches[i].size, melPatches[i].size)
                }
                OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(flat),
                    longArrayOf(patches.toLong(), PATCH_FRAMES.toLong(), NUM_BANDS.toLong()),
                ).use { tensor ->
                    effSession.run(mapOf("melspectrogram" to tensor), setOf("activations", "embeddings")).use { result ->
                        val styleBuf = (result.get("activations").get() as OnnxTensor).floatBuffer
                        val embBuf = (result.get("embeddings").get() as OnnxTensor).floatBuffer
                        check(styleBuf.remaining() == patches * STYLE_COUNT)
                        check(embBuf.remaining() == patches * EMBEDDING_DIM)
                        for (i in 0 until patches) {
                            for (k in 0 until STYLE_COUNT) {
                                val v = styleBuf.get()
                                check(v.isFinite())
                                avgStyles[k] += v / patches
                            }
                            for (k in 0 until EMBEDDING_DIM) {
                                val v = embBuf.get()
                                check(v.isFinite())
                                embeddings[i][k] = v
                                avgEmbedding[k] += v / patches
                            }
                        }
                    }
                }
                true
            }.getOrDefault(false)
        } else false

        if (!effBatched) {
            avgStyles.fill(0f)
            avgEmbedding.fill(0f)
            for (i in 0 until patches) {
                ensureActive()
                check(!closed && store.isEnabled())
                OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(melPatches[i]),
                    longArrayOf(1, PATCH_FRAMES.toLong(), NUM_BANDS.toLong()),
                ).use { tensor ->
                    effSession.run(mapOf("melspectrogram" to tensor), setOf("activations", "embeddings")).use { result ->
                        val styleBuf = (result.get("activations").get() as OnnxTensor).floatBuffer
                        val embBuf = (result.get("embeddings").get() as OnnxTensor).floatBuffer
                        check(styleBuf.remaining() == STYLE_COUNT)
                        check(embBuf.remaining() == EMBEDDING_DIM)
                        for (k in 0 until STYLE_COUNT) {
                            val v = styleBuf.get()
                            check(v.isFinite())
                            avgStyles[k] += v / patches
                        }
                        for (k in 0 until EMBEDDING_DIM) {
                            val v = embBuf.get()
                            check(v.isFinite())
                            embeddings[i][k] = v
                            avgEmbedding[k] += v / patches
                        }
                    }
                }
            }
        }

        ensureActive()
        check(!closed && store.isEnabled())
        val moodSession = ensureSession(1, env, activeThreads)
        val avgMoodTheme = FloatArray(MOOD_THEME_COUNT)

        val moodBatched = if (patches > 1) {
            runCatching {
                val flatEmb = FloatArray(patches * EMBEDDING_DIM)
                for (i in 0 until patches) {
                    System.arraycopy(embeddings[i], 0, flatEmb, i * EMBEDDING_DIM, EMBEDDING_DIM)
                }
                OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(flatEmb),
                    longArrayOf(patches.toLong(), EMBEDDING_DIM.toLong()),
                ).use { tensor ->
                    moodSession.run(mapOf("embeddings" to tensor), setOf("activations")).use { result ->
                        val moodBuf = (result.get("activations").get() as OnnxTensor).floatBuffer
                        check(moodBuf.remaining() == patches * MOOD_THEME_COUNT)
                        for (i in 0 until patches) {
                            for (k in 0 until MOOD_THEME_COUNT) {
                                val v = moodBuf.get()
                                check(v.isFinite())
                                avgMoodTheme[k] += v / patches
                            }
                        }
                    }
                }
                true
            }.getOrDefault(false)
        } else false

        if (!moodBatched) {
            avgMoodTheme.fill(0f)
            for (i in 0 until patches) {
                ensureActive()
                check(!closed && store.isEnabled())
                OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(embeddings[i]),
                    longArrayOf(1, EMBEDDING_DIM.toLong()),
                ).use { tensor ->
                    moodSession.run(mapOf("embeddings" to tensor), setOf("activations")).use { result ->
                        val moodBuf = (result.get("activations").get() as OnnxTensor).floatBuffer
                        check(moodBuf.remaining() == MOOD_THEME_COUNT)
                        for (k in 0 until MOOD_THEME_COUNT) {
                            val v = moodBuf.get()
                            check(v.isFinite())
                            avgMoodTheme[k] += v / patches
                        }
                    }
                }
            }
        }

        mapFeatures(avgEmbedding, avgStyles, avgMoodTheme)
    }

    companion object {
        const val PATCH_FRAMES = 128
        const val PATCH_HOP = 62
        const val NUM_BANDS = 96
        const val FFT_SIZE = 512
        const val HOP_SIZE = 256
        const val EMBEDDING_DIM = 1280
        const val STYLE_COUNT = 400
        const val MOOD_THEME_COUNT = 56
        private const val EXCERPT_SAMPLES = 48_000

        // Verified MTG-Jamendo Mood/Theme (56 classes) indices.
        private val MOOD_ENERGETIC = intArrayOf(18, 20, 38, 50, 54, 40, 0)
        private val MOOD_RELAXED = intArrayOf(41, 5, 47, 46, 32, 37)
        private val MOOD_MELANCHOLIC = intArrayOf(33, 44, 17, 14, 4)
        private val MOOD_EUPHORIC = intArrayOf(26, 55, 39, 22, 51, 29, 30, 35)
        private val MOOD_AGGRESSIVE = intArrayOf(27, 11, 40, 0, 15)
        private val MOOD_ATMOSPHERIC = intArrayOf(48, 49, 16, 12, 21, 11)
        private val MOOD_FOCUSED = intArrayOf(3, 12, 5, 32, 13, 10)
        private val MOOD_DANCE = intArrayOf(38, 25, 18, 54)

        // Verified Discogs-400 style priors.
        private val STYLES_AGGRESSIVE = intArrayOf(
            314, 321, 340, 343, 344, 346, 353, 360, 378, 387, 392,
            42, 73, 84, 86, 87, 94, 113, 115, 120, 124,
        )
        private val STYLES_ATMOSPHERIC = intArrayOf(
            35, 45, 48, 49, 55, 56, 59, 61, 110, 126, 136, 311, 381, 397, 398,
        )
        private val STYLES_FOCUSED = intArrayOf(
            18, 20, 21, 22, 25, 35, 55, 105, 106, 107, 348,
        )
        private val STYLES_DANCE = intArrayOf(
            33, 47, 50, 52, 57, 64, 67, 69, 74, 83, 91, 114, 117, 118, 127, 129, 130, 135, 167,
        )

        private val window = FloatArray(FFT_SIZE) { (0.5 - 0.5 * cos(2 * PI * it / (FFT_SIZE - 1))).toFloat() }
        private val edges = DoubleArray(NUM_BANDS + 2) {
            val m = it * (15 + ln(8.0) * 27 / ln(6.4)) / (NUM_BANDS + 1)
            if (m < 15) m * 1000 / 15 else 1000 * exp((m - 15) * ln(6.4) / 27)
        }
        private val bandStartBin = IntArray(NUM_BANDS)
        private val bandWeights = Array(NUM_BANDS) { band ->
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
        internal fun melPatch(
            pcm: FloatArray,
            start: Int,
            boundary: Int = 0,
            endBoundary: Int = pcm.size,
        ): FloatArray {
            val result = FloatArray(PATCH_FRAMES * NUM_BANDS)
            val re = FloatArray(FFT_SIZE)
            val im = FloatArray(FFT_SIZE)
            val spectrum = FloatArray(FFT_SIZE / 2)
            val power = DoubleArray(FFT_SIZE / 2)
            val hiBound = min(endBoundary, pcm.size)
            repeat(PATCH_FRAMES) { frame ->
                for (i in re.indices) {
                    val sample = start + frame * HOP_SIZE + i - HOP_SIZE
                    re[i] = if (sample in boundary until hiBound) pcm[sample] * window[i] else 0f
                }
                im.fill(0f)
                Fft.magnitudesInto(re, im, spectrum)
                for (k in 0 until FFT_SIZE / 2) {
                    val s = spectrum[k].toDouble()
                    power[k] = s * s
                }
                val rowOffset = frame * NUM_BANDS
                for (band in 0 until NUM_BANDS) {
                    val lo = bandStartBin[band]
                    val w = bandWeights[band]
                    var sum = 0.0
                    for (j in w.indices) sum += w[j] * power[lo + j]
                    result[rowOffset + band] = log10(1.0 + sum).toFloat()
                }
            }
            return result
        }

        internal fun mapFeatures(
            embedding: FloatArray,
            styles: FloatArray,
            moodTheme: FloatArray,
        ): NeuralFeatures {
            require(embedding.size == EMBEDDING_DIM)
            require(styles.size == STYLE_COUNT)
            require(moodTheme.size == MOOD_THEME_COUNT)

            var normSq = 0.0
            for (v in embedding) {
                if (v.isFinite()) normSq += v.toDouble() * v
            }
            val norm = sqrt(normSq)
            val normalizedEmbedding = FloatArray(EMBEDDING_DIM) { i ->
                val v = embedding[i]
                if (norm > 1e-8 && v.isFinite()) {
                    round((v / norm).toFloat() * 10_000f) / 10_000f
                } else {
                    0f
                }
            }

            fun groupScore(probs: FloatArray, indices: IntArray): Float {
                var sum = 0f
                var maxVal = 0f
                var count = 0
                for (idx in indices) {
                    val p = probs[idx]
                    if (p.isFinite()) {
                        val c = p.coerceIn(0f, 1f)
                        sum += c
                        if (c > maxVal) maxVal = c
                        count++
                    }
                }
                if (count == 0) return 0f
                return (0.60f * maxVal + 0.40f * (sum / count)).coerceIn(0f, 1f)
            }

            fun maxIndex(probs: FloatArray, indices: IntArray): Float {
                var maxVal = 0f
                for (idx in indices) {
                    val p = probs[idx]
                    if (p.isFinite()) {
                        val c = p.coerceIn(0f, 1f)
                        if (c > maxVal) maxVal = c
                    }
                }
                return maxVal
            }

            val rawEnergetic = groupScore(moodTheme, MOOD_ENERGETIC)
            val rawRelaxed = groupScore(moodTheme, MOOD_RELAXED)
            val rawMelancholic = groupScore(moodTheme, MOOD_MELANCHOLIC)
            val rawEuphoric = groupScore(moodTheme, MOOD_EUPHORIC)
            val rawAggressive = (groupScore(moodTheme, MOOD_AGGRESSIVE) + 0.35f * maxIndex(styles, STYLES_AGGRESSIVE)).coerceAtMost(1f)
            val rawAtmospheric = (groupScore(moodTheme, MOOD_ATMOSPHERIC) + 0.25f * maxIndex(styles, STYLES_ATMOSPHERIC)).coerceAtMost(1f)
            val rawFocused = (groupScore(moodTheme, MOOD_FOCUSED) + 0.20f * maxIndex(styles, STYLES_FOCUSED)).coerceAtMost(1f)

            val maxR = maxOf(
                rawEnergetic,
                rawRelaxed,
                rawMelancholic,
                rawEuphoric,
                rawAggressive,
                rawAtmospheric,
                rawFocused,
            )

            val strength = if (maxR > 1e-4f) (maxR / 0.08f).coerceIn(0f, 1f) else 0f
            fun normMood(r: Float): Float {
                if (maxR <= 1e-4f) return 0f
                return (strength * (0.65f * (r / maxR).coerceIn(0f, 1f) + 0.35f * (r / 0.25f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
            }

            val energetic = normMood(rawEnergetic)
            val relaxed = normMood(rawRelaxed)
            val melancholic = normMood(rawMelancholic)
            val euphoric = normMood(rawEuphoric)
            val aggressive = normMood(rawAggressive)
            val atmospheric = normMood(rawAtmospheric)
            val focused = normMood(rawFocused)

            val pos = euphoric + 0.35f * relaxed
            val neg = melancholic + 0.85f * aggressive
            val val01 = ((pos - neg) / (pos + neg + 0.25f) * 0.5f + 0.5f).coerceIn(0f, 1f)
            val valence = 1f + 8f * val01

            val hi = energetic + aggressive + 0.45f * euphoric
            val lo = relaxed + 0.70f * atmospheric + 0.50f * melancholic + 0.50f * focused
            val aro01 = ((hi - lo) / (hi + lo + 0.25f) * 0.5f + 0.5f).coerceIn(0f, 1f)
            val arousal = 1f + 8f * aro01

            val danceable = ((0.60f * groupScore(moodTheme, MOOD_DANCE) / 0.25f) + 0.40f * maxIndex(styles, STYLES_DANCE))
                .coerceIn(0f, 1f)

            return NeuralFeatures(
                valence = valence,
                arousal = arousal,
                happy = euphoric,
                sad = melancholic,
                relaxed = relaxed,
                aggressive = aggressive,
                danceable = danceable,
                embedding = normalizedEmbedding,
                energetic = energetic,
                atmospheric = atmospheric,
                focused = focused,
            )
        }
    }
}
