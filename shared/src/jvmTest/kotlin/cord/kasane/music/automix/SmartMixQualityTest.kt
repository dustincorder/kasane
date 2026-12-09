package cord.kasane.music.automix

import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.profile.Mood
import cord.kasane.music.profile.TrackMoodClassifier
import cord.kasane.music.profile.MoodVector
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Quality of real picks, not queue mechanics: 159 real analyses of a real library (analysis v4 snapshot, 2026-12-09). Different manual
 * moods must produce audibly different Smart Mix chains, and each chain must lean the way its mood says.
 */
class SmartMixQualityTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val corpus: Map<String, TrackAnalysis> by lazy {
        val root = json.parseToJsonElement(checkNotNull(javaClass.getResourceAsStream("/analysis/real_corpus_v4.json")).readBytes().decodeToString()) as JsonObject
        root.mapValues { json.decodeFromJsonElement(TrackAnalysis.serializer(), it.value) }
    }
    private fun mix(id: String) = MixTrack(id, artist = id.take(3), analysis = corpus[id], mood = corpus[id]?.let(TrackMoodClassifier::classify))
    private val settings = AutomixSettings(mode = MixMode.SMART_MIX)

    private fun chain(start: String, target: Mood): List<String> =
        SmartMixQueue.chain(mix(start), corpus.keys.map(::mix), settings, count = 8,
            targetMood = MoodVector.of(target to 1f, confidence = 0.9f), targetManual = true).map { it.track.id }

    @Test fun differentMoodsGiveDifferentPicksFromTheSameStart() {
        val start = corpus.keys.sorted()[40]
        val energetic = chain(start, Mood.ENERGETIC).toSet(); val relaxed = chain(start, Mood.RELAXED).toSet()
        val overlap = energetic.intersect(relaxed).size / 8.0
        println("QUALITY overlap energetic/relaxed = $overlap")
        assertTrue(overlap <= 0.25, "energetic and relaxed chains share ${(overlap * 100).toInt()}% of their picks")
    }

    @Test fun picksLeanTheWayTheMoodSays() {
        val starts = corpus.keys.sorted().filterIndexed { i, _ -> i % 20 == 0 }
        fun meanArousal(target: Mood) = starts.flatMap { chain(it, target) }.mapNotNull { corpus[it]?.arousal }.average()
        val energetic = meanArousal(Mood.ENERGETIC); val relaxed = meanArousal(Mood.RELAXED)
        println("QUALITY mean arousal of picks: energetic=$energetic relaxed=$relaxed")
        assertTrue(energetic > relaxed + 0.05, "energetic picks ($energetic) should be clearly more aroused than relaxed picks ($relaxed)")
    }
}
