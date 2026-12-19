package cord.kasane.music.neural

import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.profile.Mood
import cord.kasane.music.profile.TrackMoodClassifier
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import kotlin.io.path.createTempDirectory

class DiscogsEffNetTest {

    @Test fun melPatchProducesFinite128x96SpectrogramAndRespectsExcerptBoundaries() {
        val pcm = FloatArray(96_000) { i ->
            if (i < 48_000) sin(i * 0.17).toFloat() else 0.9f * sin(i * 0.41).toFloat()
        }
        val mel = DiscogsEffNet.melPatch(pcm, 0, boundary = 0, endBoundary = 48_000)
        assertEquals(DiscogsEffNet.PATCH_FRAMES * DiscogsEffNet.NUM_BANDS, mel.size)
        assertTrue(mel.all { it.isFinite() })
        assertTrue(mel.any { it > 0f }, "mel patch should contain non-zero energy")

        // Patch ending right at 48_000 must not see samples from index >= 48_000.
        val firstOnly = FloatArray(48_000) { i -> sin(i * 0.17).toFloat() }
        val bounded = DiscogsEffNet.melPatch(pcm, 59 * DiscogsEffNet.HOP_SIZE, boundary = 0, endBoundary = 48_000)
        val isolated = DiscogsEffNet.melPatch(firstOnly, 59 * DiscogsEffNet.HOP_SIZE, boundary = 0, endBoundary = 48_000)
        assertTrue(bounded.contentEquals(isolated), "melPatch must not bleed across excerpt boundary")
    }

    @Test fun mapFeaturesNormalizes1280EmbeddingAndSeparatesAllSevenMoods() {
        val emb = FloatArray(DiscogsEffNet.EMBEDDING_DIM) { i -> (i % 17 - 8) * 0.1f }
        val zeroStyles = FloatArray(DiscogsEffNet.STYLE_COUNT)
        val zeroMoods = FloatArray(DiscogsEffNet.MOOD_THEME_COUNT)

        // Silence / zero output stays bounded and finite.
        val silent = DiscogsEffNet.mapFeatures(FloatArray(DiscogsEffNet.EMBEDDING_DIM), zeroStyles, zeroMoods)
        assertEquals(0f, silent.energetic)
        assertEquals(0f, silent.relaxed)
        assertEquals(0f, silent.sad)
        assertEquals(0f, silent.happy)
        assertEquals(0f, silent.aggressive)
        assertEquals(0f, silent.atmospheric)
        assertEquals(0f, silent.focused)

        val dsp = TrackAnalysis(TrackAnalysis.ALGO_VERSION, bpm = 112f, energyDb = -18f, arousal = 0.5f, valence = 0.5f)
        val cases = listOf(
            Mood.ENERGETIC to Pair(intArrayOf(18, 20, 38, 54), intArrayOf()),
            Mood.RELAXED to Pair(intArrayOf(41, 5, 47, 46), intArrayOf()),
            Mood.MELANCHOLIC to Pair(intArrayOf(33, 44, 17), intArrayOf()),
            Mood.EUPHORIC to Pair(intArrayOf(26, 55, 39, 22), intArrayOf()),
            Mood.AGGRESSIVE to Pair(intArrayOf(27, 11), intArrayOf(344, 392)),
            Mood.ATMOSPHERIC to Pair(intArrayOf(48, 49, 16), intArrayOf(35, 381)),
            Mood.FOCUSED to Pair(intArrayOf(3, 12, 32), intArrayOf(105, 107)),
        )
        for ((expectedMood, indices) in cases) {
            val moods = FloatArray(DiscogsEffNet.MOOD_THEME_COUNT)
            val styles = FloatArray(DiscogsEffNet.STYLE_COUNT)
            indices.first.forEach { moods[it] = 0.45f }
            indices.second.forEach { styles[it] = 0.65f }
            val features = DiscogsEffNet.mapFeatures(emb, styles, moods)

            val outEmb = assertNotNull(features.embedding)
            assertEquals(DiscogsEffNet.EMBEDDING_DIM, outEmb.size)
            val norm = sqrt(outEmb.sumOf { it.toDouble() * it })
            assertTrue(abs(norm - 1.0) < 0.01, "expected unit L2 norm, got $norm")

            val json = Json.encodeToString(features)
            assertTrue(json.length < 16_000, "serialized NeuralFeatures too large: ${json.length}")

            val classified = TrackMoodClassifier.classify(dsp, features)
            assertEquals(expectedMood, classified.dominant, "expected $expectedMood for $features, got ${classified.dominant}")
        }
    }

    @Test fun trackMoodClassifierUsesFullSevenMoodNeuralScores() {
        val dsp = TrackAnalysis(TrackAnalysis.ALGO_VERSION, bpm = 110f, energyDb = -20f, arousal = 0.5f, valence = 0.5f)
        val baseline = TrackMoodClassifier.classify(dsp)
        val boosted = TrackMoodClassifier.classify(
            dsp,
            NeuralFeatures(
                valence = 5.0f,
                arousal = 5.0f,
                happy = 0.1f,
                sad = 0.1f,
                relaxed = 0.1f,
                aggressive = 0.1f,
                danceable = 0.2f,
                energetic = 0.1f,
                atmospheric = 0.95f,
                focused = 0.1f,
            ),
        )
        assertTrue(boosted[Mood.ATMOSPHERIC] > baseline[Mood.ATMOSPHERIC])
        assertTrue(boosted.confidence > baseline.confidence)
    }

    @Test fun offlineCacheSurvivesRestartAndIsRemovedWithPack() = runBlocking {
        val source = System.getenv("KASANE_TEST_MODELS") ?: return@runBlocking
        val root = createTempDirectory().toFile()
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected network") }.build()
        try {
            File(source, "essentia-discogs-effnet").copyRecursively(File(root, "essentia-discogs-effnet"))
            val owner = this
            suspend fun open(): NeuralLibrary {
                val library = NeuralLibrary(root, client, owner) { true }
                withTimeout(10_000) { library.state.first { !it.busy } }
                return library
            }
            val library = open()
            assertTrue(library.needs("audio"))
            library.process("audio", FloatArray(132_300) { sin(it * 0.17).toFloat() })
            assertEquals(1, library.state.value.count)
            val restarted = open()
            assertTrue(!restarted.needs("audio") && restarted.needs("other"))
            assertEquals(DiscogsEffNet.EMBEDDING_DIM, restarted.features("audio")?.embedding?.size)
            restarted.enable(false)
            withTimeout(10_000) { restarted.state.first { !it.busy } }
            assertTrue(!restarted.needs("other"))
            assertEquals(null, restarted.features("audio"))
            restarted.delete()
            withTimeout(10_000) { restarted.state.first { !it.busy } }
            assertTrue(!restarted.state.value.installed && !File(root, "results").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun localPackInferenceProducesValid1280EmbeddingAndMoods() = runBlocking {
        val root = System.getenv("KASANE_TEST_MODELS") ?: return@runBlocking
        val store = NeuralModelStore(OkHttpClient(), File(root))
        DiscogsEffNet(store).use { analyzer ->
            val a = analyzer.analyze(FloatArray(48_000) { sin(it * 0.17).toFloat() })
            val b = analyzer.analyze(FloatArray(48_000))
            assertEquals(DiscogsEffNet.EMBEDDING_DIM, a.embedding?.size)
            assertTrue(!a.embedding.contentEquals(b.embedding))
            assertTrue(listOf(a.happy, a.sad, a.relaxed, a.aggressive, a.danceable, a.energetic, a.atmospheric, a.focused).all {
                it != null && it.isFinite() && it in 0f..1f
            })
            assertTrue(a.valence != null && a.valence!! in 1f..9f)
            assertTrue(a.arousal != null && a.arousal!! in 1f..9f)

            val excerpts = analyzer.analyzeExcerpts(FloatArray(96_000) { sin(it.toDouble() * it * 0.000003).toFloat() })
            assertEquals(DiscogsEffNet.EMBEDDING_DIM, excerpts.embedding?.size)
            assertTrue(excerpts.embedding!!.all { it.isFinite() })
        }
    }
}
