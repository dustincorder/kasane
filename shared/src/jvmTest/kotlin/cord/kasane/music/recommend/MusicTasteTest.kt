package cord.kasane.music.recommend

import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.automix.*
import cord.kasane.music.model.Track
import cord.kasane.music.neural.NeuralFeatures
import cord.kasane.music.profile.*
import java.io.File
import kotlinx.serialization.json.Json
import kotlin.test.*

class MusicTasteTest {
    private val dsp = TrackAnalysis(5, bpm = 105f, energyDb = -22f, arousal = .5f, valence = .5f)
    private val settings = AutomixSettings(mode = MixMode.SMART_MIX)

    @Test fun fallbackAndDanceability() {
        val baseline = TrackMoodClassifier.classify(dsp)
        assertEquals(baseline, TrackMoodClassifier.classify(dsp, NeuralFeatures(danceable = 1f)))
        assertEquals(baseline, TrackMoodClassifier.classify(dsp, NeuralFeatures(valence = Float.NaN)))
        assertNull(acousticSimilarity(FloatArray(200), FloatArray(200)))
        assertNull(acousticSimilarity(FloatArray(1280), FloatArray(1280)))
        val effSame = FloatArray(1280).apply { this[0] = 1f }
        val effOrtho = FloatArray(1280).apply { this[1] = 1f }
        assertEquals(1f, acousticSimilarity(effSame, effSame)!!, 1e-4f)
        assertEquals(0f, acousticSimilarity(effSame, effOrtho)!!, 1e-4f)
        assertNull(acousticSimilarity(FloatArray(200).apply { this[0] = 1f }, effSame))
        assertTrue(TrackMoodClassifier.classify(dsp, NeuralFeatures(relaxed = .99f))[Mood.RELAXED] > baseline[Mood.RELAXED])
    }

    @Test fun acousticTieBreakAndPreference() {
        val profile = ListenerProfile().record(ListeningEvent(ListenEventType.COMPLETION, "liked", timestampMs = 1L))
        val taste = MusicTaste(profile, SessionMood(), 1L, { dsp }) { id ->
            NeuralFeatures(embedding = FloatArray(200).apply { this[if (id == "far") 1 else 0] = 1f })
        }
        val tracks = listOf("seed", "far", "near", "liked").map { Track(it, it, it) }
        val pool = tracks.map { taste.track(it.id, it.artist) }
        assertEquals("liked", AutomixEngine.pickNext(pool.first(), pool, settings)?.track?.id)
        assertEquals("near", AutomixEngine.pickNext(pool.first(), pool.take(3), settings)?.track?.id)
        assertEquals("liked", RecommendationEngine.localRadio(tracks.first(), tracks, emptyMap(), 1L, 4, taste)[1].id)
    }

    /** Optional paired evaluation: each DSP row has independent ranking and evaluation windows. */
    @Test fun realSelections() {
        val dir = System.getenv("KASANE_RANK_CORPUS")?.let(::File) ?: return
        val analyses = File(dir, "dsp.jsonl").readLines().map { Json.decodeFromString<TrackAnalysis>(it) }
        val features = File(dir, "features").readLines().map { line ->
            val v = line.trim().split(" ").map(String::toFloat)
            require(v.size == 207)
            NeuralFeatures(v[200], v[201], v[202], v[203], v[204], v[205], v[206], v.take(200).toFloatArray())
        }.chunked(4)
        require(features.size == analyses.size && features.size >= 10)
        val tracks = analyses.indices.map { Track("$it", "$it", "$it") }
        for (enabled in listOf(false, true)) {
            val taste = MusicTaste(ListenerProfile(), SessionMood(), 1L, { analyses[it.toInt()] },
                { if (enabled) features[it.toInt()][1] else null })
            val pool = tracks.map { taste.track(it.id, it.artist) }
            fun held(id: String) = features[id.toInt()][3]
            fun cosine(a: String, b: String): Double {
                val x = held(a).embedding!!; val y = held(b).embedding!!
                return x.indices.sumOf { x[it].toDouble() * y[it] } /
                    kotlin.math.sqrt(x.sumOf { it.toDouble() * it } * y.sumOf { it.toDouble() * it })
            }
            val radio = tracks.flatMap { start ->
                RecommendationEngine.localRadio(start, tracks, emptyMap(), 1L, 6, taste).drop(1).map { cosine(start.id, it.id) }
            }
            println("RANK neural=$enabled radio=${radio.average()}")
            for (mood in Mood.entries) {
                val picks = pool.flatMap { start ->
                    val chain = SmartMixQueue.chain(start, pool, settings, 5,
                        targetMood = MoodVector.of(mood to 1f, confidence = 1f), targetManual = true)
                    (listOf(start.id) + chain.map { it.track.id }).zipWithNext()
                }
                assertEquals(pool.size * 5, picks.size)
                val similarity = picks.map { cosine(it.first, it.second) }.average()
                val next = picks.map { held(it.second) }
                println("RANK neural=$enabled $mood cos=$similarity arousal=${next.map { it.arousal!! }.average()} " +
                    "valence=${next.map { it.valence!! }.average()} aggressive=${next.map { it.aggressive!! }.average()}")
            }
        }
    }
}
