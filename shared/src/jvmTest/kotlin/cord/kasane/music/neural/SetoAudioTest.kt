package cord.kasane.music.neural

import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

class SetoAudioTest {

    private fun sine16k(freqHz: Double = 440.0, seconds: Int = 10): FloatArray =
        FloatArray(SetoAudio.SAMPLE_RATE * seconds) { i ->
            (0.5 * sin(2.0 * PI * freqHz * i / SetoAudio.SAMPLE_RATE)).toFloat()
        }

    @Test
    fun logMelMatchesExpectedShapeAndIsFinite() {
        val mel = SetoAudio.computeLogMel(sine16k())
        assertEquals(SetoAudio.N_MELS * SetoAudio.FRAMES, mel.size)
        assertTrue(mel.all { it.isFinite() })
        val minVal = mel.minOrNull() ?: Float.NaN
        val maxVal = mel.maxOrNull() ?: Float.NaN
        assertTrue(maxVal > minVal, "Expected non-constant spectrogram for 440 Hz sine")
    }

    @Test
    fun realLocalInt8PackRunsEncoderAndMixScorer() = runBlocking {
        val artifacts = File("/home/slut/Projects/seto-audio/artifacts/mtg-v1/int8")
        if (!artifacts.isDirectory) return@runBlocking

        val tempRoot = kotlin.io.path.createTempDirectory(prefix = "seto-test-").toFile()
        try {
            val packDir = File(tempRoot, NeuralModelPack.SETO_AUDIO.id).apply { mkdirs() }
            for (file in NeuralModelPack.SETO_AUDIO.files) {
                File(artifacts, file.name).copyTo(File(packDir, file.name), overwrite = true)
            }
            val store = NeuralModelStore(OkHttpClient(), tempRoot, NeuralModelPack.SETO_AUDIO)
            assertTrue(store.verifyInstalled(), "Copied Seto-Audio artifacts failed SHA-256 verification")
            store.setEnabled(true)

            SetoAudio(store).use { seto ->
                val (embA, moodA) = seto.analyzeWindow(sine16k(220.0))
                val (embB, moodB) = seto.analyzeWindow(sine16k(440.0))
                assertEquals(SetoAudio.EMBEDDING_DIM, embA.size)
                assertEquals(SetoAudio.EMBEDDING_DIM, embB.size)

                val normA = sqrt(embA.fold(0.0) { acc, v -> acc + v * v })
                assertTrue(abs(normA - 1.0) < 0.02, "Expected L2-normalized embedding, got norm=$normA")

                listOf(
                    moodA.valence, moodA.arousal, moodA.happy, moodA.sad, moodA.relaxed,
                    moodA.aggressive, moodA.danceable, moodA.energetic, moodA.atmospheric, moodA.focused,
                    moodB.valence, moodB.arousal,
                ).forEach { value ->
                    assertTrue(value != null && value in 0f..1f, "Mood score out of range: $value")
                }

                val score = seto.scoreTransition(
                    embOutroA = embA,
                    embIntroB = embB,
                    transitionFeatures = floatArrayOf(0.02f, 0.85f, -0.1f, 0.0f, 0.0f),
                )
                assertTrue(score.transitionScore in 0f..1f)
                assertTrue(score.recommendedCrossfadeSec in 2f..12f)
                assertEquals(SetoAudio.MIX_STYLE_COUNT, score.mixStyleLogits.size)
                assertTrue(score.mixStyleLogits.all { it.isFinite() })
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
