package cord.kasane.music.neural

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import cord.kasane.music.analysis.Fft
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Local ONNX inference for Seto-Audio (INT8 research candidate):
 * - Encoder: mono 16 kHz 10 s log-Mel `[1, 1, 96, 501]` -> 256-d L2-normalized embedding + 10 calibrated Mood outputs.
 * - Mix Scorer: `(outro_A[256], intro_B[256], features[5])` -> transition score, crossfade seconds `[2, 12]`, 4 mix-style logits.
 *
 * Strictly optional and offline. DSP and the audio engine remain responsible for BPM/Key extraction and crossfade playback.
 */
class SetoAudio(
    private val store: NeuralModelStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val threads: () -> Int = { 1 },
) : NeuralAudioAnalyzer {
    override val packId = store.pack.id
    override val packVersion = store.pack.version

    @Volatile private var closed = false
    private val sessionLock = Any()
    private val sessions = arrayOfNulls<OrtSession>(2) // 0 = encoder, 1 = mix scorer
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

    private fun ensureSession(index: Int, env: OrtEnvironment, desiredThreads: Int): OrtSession {
        synchronized(sessionLock) {
            check(!closed && store.pack == NeuralModelPack.SETO_AUDIO && store.isEnabled())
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
                val session = env.createSession(store.fileOf(file).absolutePath, options)
                sessions[index] = session
                loadedThreads = desiredThreads
                return session
            }
        }
    }

    private suspend fun ensureVerified() {
        if (!verified) {
            check(store.verifyInstalled()) { "Seto-Audio weights failed integrity verification" }
            verified = true
        }
    }

    override suspend fun analyze(pcm16k: FloatArray): NeuralFeatures = analyzeWindow(pcm16k).second

    suspend fun analyzeWindow(pcm16k: FloatArray): Pair<FloatArray, NeuralFeatures> = withContext(dispatcher) {
        require(pcm16k.size >= N_FFT && pcm16k.all { it.isFinite() })
        check(!closed && store.pack == NeuralModelPack.SETO_AUDIO && store.isEnabled())
        ensureVerified()
        ensureActive()

        val logMel = computeLogMel(pcm16k)
        val env = OrtEnvironment.getEnvironment()
        val encoder = ensureSession(0, env, threads().coerceIn(1, 2))

        OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(logMel),
            longArrayOf(1L, 1L, N_MELS.toLong(), FRAMES.toLong()),
        ).use { tensor ->
            encoder.run(mapOf("log_mel" to tensor), setOf("embedding", "mood")).use { result ->
                val embBuf = (result.get("embedding").get() as OnnxTensor).floatBuffer
                val moodBuf = (result.get("mood").get() as OnnxTensor).floatBuffer
                check(embBuf.remaining() == EMBEDDING_DIM) { "Unexpected embedding dim: ${embBuf.remaining()}" }
                check(moodBuf.remaining() == MOOD_COUNT) { "Unexpected mood dim: ${moodBuf.remaining()}" }

                val embedding = FloatArray(EMBEDDING_DIM) {
                    val v = embBuf.get()
                    check(v.isFinite())
                    v
                }
                val mood = FloatArray(MOOD_COUNT) {
                    val v = moodBuf.get()
                    check(v.isFinite())
                    v.coerceIn(0f, 1f)
                }
                embedding to NeuralFeatures(
                    valence = mood[0],
                    arousal = mood[1],
                    happy = mood[2],
                    sad = mood[3],
                    relaxed = mood[4],
                    aggressive = mood[5],
                    danceable = mood[6],
                    energetic = mood[7],
                    atmospheric = mood[8],
                    focused = mood[9],
                    embedding = embedding,
                )
            }
        }
    }

    suspend fun scoreTransition(
        embOutroA: FloatArray,
        embIntroB: FloatArray,
        transitionFeatures: FloatArray,
    ): SetoMixScore = withContext(dispatcher) {
        require(embOutroA.size == EMBEDDING_DIM && embOutroA.all { it.isFinite() })
        require(embIntroB.size == EMBEDDING_DIM && embIntroB.all { it.isFinite() })
        require(transitionFeatures.size == TRANSITION_FEATURE_COUNT && transitionFeatures.all { it.isFinite() })
        check(!closed && store.pack == NeuralModelPack.SETO_AUDIO && store.isEnabled())
        ensureVerified()
        ensureActive()

        val env = OrtEnvironment.getEnvironment()
        val scorer = ensureSession(1, env, 1)

        OnnxTensor.createTensor(env, FloatBuffer.wrap(embOutroA), longArrayOf(1L, EMBEDDING_DIM.toLong())).use { outroTensor ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(embIntroB), longArrayOf(1L, EMBEDDING_DIM.toLong())).use { introTensor ->
                OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(transitionFeatures),
                    longArrayOf(1L, TRANSITION_FEATURE_COUNT.toLong()),
                ).use { featTensor ->
                    scorer.run(
                        mapOf(
                            "emb_outro_a" to outroTensor,
                            "emb_intro_b" to introTensor,
                            "transition_features" to featTensor,
                        ),
                        setOf("transition_score", "recommended_crossfade_sec", "mix_style_logits"),
                    ).use { result ->
                        val scoreBuf = (result.get("transition_score").get() as OnnxTensor).floatBuffer
                        val fadeBuf = (result.get("recommended_crossfade_sec").get() as OnnxTensor).floatBuffer
                        val logitsBuf = (result.get("mix_style_logits").get() as OnnxTensor).floatBuffer
                        check(scoreBuf.remaining() == 1 && fadeBuf.remaining() == 1 && logitsBuf.remaining() == MIX_STYLE_COUNT)
                        val score = scoreBuf.get().also { check(it.isFinite()) }.coerceIn(0f, 1f)
                        val crossfade = fadeBuf.get().also { check(it.isFinite()) }.coerceIn(2f, 12f)
                        val logits = FloatArray(MIX_STYLE_COUNT) { logitsBuf.get().also { check(it.isFinite()) } }
                        SetoMixScore(score, crossfade, logits)
                    }
                }
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW_SECONDS = 10
        const val WINDOW_SAMPLES = SAMPLE_RATE * WINDOW_SECONDS // 160_000
        const val N_FFT = 1024
        const val HOP_LENGTH = 320
        const val N_MELS = 96
        const val FRAMES = 501
        const val EMBEDDING_DIM = 256
        const val MOOD_COUNT = 10
        const val TRANSITION_FEATURE_COUNT = 5
        const val MIX_STYLE_COUNT = 4
        private const val F_MIN = 30.0
        private const val F_MAX = 8000.0
        private const val LOG_FLOOR = 1e-6f
        private const val SPEC_BINS = N_FFT / 2 + 1 // 513

        // Periodic Hann window matching torch.hann_window(n_fft, periodic=True)
        private val hannWindow = FloatArray(N_FFT) { n ->
            (0.5 - 0.5 * cos(2.0 * PI * n / N_FFT)).toFloat()
        }

        // HTK mel filterbank matching torchaudio.transforms.MelSpectrogram(..., mel_scale="htk", norm=None)
        private val melFilterbank: Array<FloatArray> by lazy {
            fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
            fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

            val mMin = hzToMel(F_MIN)
            val mMax = hzToMel(F_MAX)
            val fPts = DoubleArray(N_MELS + 2) { i ->
                melToHz(mMin + (mMax - mMin) * i / (N_MELS + 1))
            }
            val freqs = DoubleArray(SPEC_BINS) { k -> k.toDouble() * SAMPLE_RATE / N_FFT }

            Array(N_MELS) { m ->
                val fLeft = fPts[m]
                val fCenter = fPts[m + 1]
                val fRight = fPts[m + 2]
                val upSpan = (fCenter - fLeft).coerceAtLeast(1e-12)
                val downSpan = (fRight - fCenter).coerceAtLeast(1e-12)
                FloatArray(SPEC_BINS) { k ->
                    val f = freqs[k]
                    val up = (f - fLeft) / upSpan
                    val down = (fRight - f) / downSpan
                    max(0.0, min(up, down)).toFloat()
                }
            }
        }

        /**
         * Computes row-major `[N_MELS, FRAMES]` (`96 x 501`) natural log-Mel power spectrogram
         * matching `seto-audio/model_spec.json` (16 kHz, 10 s, n_fft=1024, hop=320, center=true, reflect pad, HTK).
         */
        fun computeLogMel(pcm16k: FloatArray): FloatArray {
            val window = if (pcm16k.size == WINDOW_SAMPLES) {
                pcm16k
            } else {
                FloatArray(WINDOW_SAMPLES).also { dst ->
                    val copyLen = min(pcm16k.size, WINDOW_SAMPLES)
                    System.arraycopy(pcm16k, 0, dst, 0, copyLen)
                }
            }

            val pad = N_FFT / 2 // 512
            val paddedLen = WINDOW_SAMPLES + 2 * pad
            val padded = FloatArray(paddedLen)
            for (i in 0 until pad) {
                padded[i] = window[pad - i]
                padded[pad + WINDOW_SAMPLES + i] = window[WINDOW_SAMPLES - 2 - i]
            }
            System.arraycopy(window, 0, padded, pad, WINDOW_SAMPLES)

            val out = FloatArray(N_MELS * FRAMES)
            val re = FloatArray(N_FFT)
            val im = FloatArray(N_FFT)
            val power = FloatArray(SPEC_BINS)
            val fb = melFilterbank

            for (t in 0 until FRAMES) {
                val offset = t * HOP_LENGTH
                for (n in 0 until N_FFT) {
                    re[n] = padded[offset + n] * hannWindow[n]
                    im[n] = 0f
                }
                Fft.forward(re, im)
                for (k in 0 until SPEC_BINS) {
                    val r = re[k]
                    val j = im[k]
                    power[k] = r * r + j * j
                }
                for (m in 0 until N_MELS) {
                    val weights = fb[m]
                    var energy = 0.0
                    for (k in 0 until SPEC_BINS) {
                        val w = weights[k]
                        if (w != 0f) energy += w * power[k]
                    }
                    val clamped = if (energy < LOG_FLOOR) LOG_FLOOR.toDouble() else energy
                    out[m * FRAMES + t] = ln(clamped).toFloat()
                }
            }
            return out
        }
    }
}
