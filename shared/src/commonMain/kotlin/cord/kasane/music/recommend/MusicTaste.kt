package cord.kasane.music.recommend

import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.automix.MixTrack
import cord.kasane.music.neural.NeuralFeatures
import cord.kasane.music.profile.*
import kotlin.math.abs
import kotlin.math.sqrt

/** Signals for ranking an existing candidate pool. Never supplies candidates itself. */
class MusicTaste(
    private val profile: ListenerProfile,
    private val session: SessionMood,
    private val now: Long,
    private val analysis: (String) -> TrackAnalysis?,
    private val features: (String) -> NeuralFeatures?,
) {
    fun track(id: String, artist: String, online: Boolean = false): MixTrack {
        val dsp = analysis(id)
        val neural = features(id)
        val evidence = profile.trackAffinity(id, now) + .25 * profile.artistAffinity(artist, now)
        val preference = (evidence / (3 + abs(evidence)) - profile.skipRate(id)).coerceIn(-1.0, 1.0)
        return MixTrack(id, artist, dsp, dsp?.let { TrackMoodClassifier.classify(it, neural) },
            online, neural?.embedding, preference)
    }

    private val local = mutableMapOf<String, MixTrack>()
    private fun local(t: cord.kasane.music.model.Track) = local.getOrPut(t.id) { track(t.id, t.artist) }

    fun boost(t: cord.kasane.music.model.Track): Float {
        val item = local(t)
        val manual = session.mode == MoodMode.MANUAL
        val direction = session.manualVector?.takeIf { manual } ?: session.vector
        val mood = item.mood
        val fit = if (mood == null || direction.confidence <= 0f) 0f
            else ((mood affinityTo direction) - (MoodVector.uniform() affinityTo direction))
        return (1f + (if (manual) .13f else .25f) * item.preference.toFloat() +
            fit * (if (manual) 1.2f else .5f * direction.confidence)).coerceIn(.4f, 1.6f)
    }

    fun similarity(a: cord.kasane.music.model.Track, b: cord.kasane.music.model.Track): Float {
        val metadata = RecommendationEngine.similarity(a, b)
        val x = local(a)
        val y = local(b)
        val acoustic = acousticSimilarity(x.embedding, y.embedding)
        val mood = if (x.mood != null && y.mood != null) (x.mood affinityTo y.mood) else null
        return metadata + (acoustic?.let { .8f * it } ?: 0f) +
            (mood?.let { .25f * ((it - .75f) * 4).coerceIn(0f, 1f) } ?: 0f)
    }
}

/** Center the cosine baseline of Discogs-EffNet (1280-d) or legacy MSD (200-d) embeddings; absence is not dissimilarity. */
fun acousticSimilarity(a: FloatArray?, b: FloatArray?): Float? {
    if (a == null || b == null || a.size != b.size || (a.size != 1280 && a.size != 200)) return null
    var aa = 0.0; var bb = 0.0; var ab = 0.0
    for (i in a.indices) {
        val x = a[i].toDouble(); val y = b[i].toDouble()
        aa += x * x; bb += y * y; ab += x * y
    }
    if (aa <= 0.0 || bb <= 0.0) return null
    val cosine = ab / sqrt(aa * bb)
    val floor = if (a.size == 1280) 0.35 else 0.45
    val span = if (a.size == 1280) 0.55 else 0.50
    return if (cosine.isFinite()) ((cosine - floor) / span).coerceIn(0.0, 1.0).toFloat() else null
}
