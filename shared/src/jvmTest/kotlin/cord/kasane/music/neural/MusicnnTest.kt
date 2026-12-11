package cord.kasane.music.neural

import java.io.File
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

class MusicnnTest {
    @Test fun localPack() = runBlocking {
        val root = System.getenv("KASANE_TEST_MODELS") ?: return@runBlocking
        val store = NeuralModelStore(OkHttpClient(), File(root))
        Musicnn(store).use { analyzer ->
            val a = analyzer.analyze(FloatArray(48000) { sin(it * 0.17).toFloat() })
            val b = analyzer.analyze(FloatArray(48000))
            assertTrue(a.embedding!!.size == 200 && !a.embedding.contentEquals(b.embedding))
            assertTrue(listOf(a.happy, a.sad, a.relaxed, a.aggressive, a.danceable).all { it!! in 0f..1f })
            assertTrue(a.valence!!.isFinite() && a.arousal!!.isFinite())
        }
    }
}
