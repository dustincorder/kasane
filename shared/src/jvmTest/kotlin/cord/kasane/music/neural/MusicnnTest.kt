package cord.kasane.music.neural

import java.io.File
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlin.io.path.createTempDirectory
import okhttp3.OkHttpClient

class MusicnnTest {
    @Test fun offlineCacheSurvivesRestartAndIsRemovedWithPack() = runBlocking {
        val source = System.getenv("KASANE_TEST_MODELS") ?: return@runBlocking
        val root = createTempDirectory().toFile()
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected network") }.build()
        try {
            File(source, "essentia-musicnn").copyRecursively(File(root, "essentia-musicnn"))
            val owner = this
            suspend fun open(): NeuralLibrary {
                val library = NeuralLibrary(root, client, owner) { true }
                withTimeout(10000) { library.state.first { !it.busy } }
                return library
            }
            val library = open()
            assertTrue(library.needs("audio"))
            library.process("audio", FloatArray(132300) { sin(it * 0.17).toFloat() })
            assertEquals(1, library.state.value.count)
            val restarted = open()
            assertTrue(!restarted.needs("audio") && restarted.needs("other"))
            assertEquals(200, restarted.features("audio")?.embedding?.size)
            restarted.enable(false)
            withTimeout(10000) { restarted.state.first { !it.busy } }
            assertTrue(!restarted.needs("other"))
            assertEquals(null, restarted.features("audio"))
            restarted.delete()
            withTimeout(10000) { restarted.state.first { !it.busy } }
            assertTrue(!restarted.state.value.installed && !File(root, "results").exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun localPack() = runBlocking {
        val root = System.getenv("KASANE_TEST_MODELS") ?: return@runBlocking
        val store = NeuralModelStore(OkHttpClient(), File(root))
        Musicnn(store).use { analyzer ->
            val a = analyzer.analyze(FloatArray(48000) { sin(it * 0.17).toFloat() })
            val b = analyzer.analyze(FloatArray(48000))
            assertTrue(a.embedding!!.size == 200 && !a.embedding.contentEquals(b.embedding))
            assertTrue(listOf(a.happy, a.sad, a.relaxed, a.aggressive, a.danceable).all { it!! in 0f..1f })
            assertTrue(a.valence!!.isFinite() && a.arousal!!.isFinite())
            // Essentia 2.1b6.dev1389, TensorflowPredictMusiCNN + TensorflowPredict2D, default hop 93.
            val chirp = analyzer.analyze(FloatArray(96000) { sin(it.toDouble() * it * 0.000003).toFloat() })
            val expected = listOf(2.653721f, 4.285941f, 7.369138f, .011013f, .154237f, .999937f, .000131f, .009721f)
            val actual = listOf(chirp.embedding!![0], chirp.valence, chirp.arousal, chirp.happy, chirp.sad,
                chirp.relaxed, chirp.aggressive, chirp.danceable)
            expected.forEachIndexed { i, value -> assertEquals(value, actual[i]!!, .001f) }
        }
    }

    @Test fun melPatchProducesFiniteNonZeroSpectrogram() {
        val pcm = FloatArray(48000) { sin(it * 0.17).toFloat() }
        val mel = Musicnn.melPatch(pcm, 0, 0)
        assertEquals(187 * 96, mel.size)
        assertTrue(mel.all { it.isFinite() })
        assertTrue(mel.any { it > 0f }, "mel patch should contain non-zero energy")
    }
}
