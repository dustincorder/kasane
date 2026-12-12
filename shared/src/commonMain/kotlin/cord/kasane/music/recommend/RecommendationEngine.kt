package cord.kasane.music.recommend

import cord.kasane.music.model.Track
import kotlin.math.ln
import kotlin.math.max

/**
 * Listening signals for one track, aggregated locally on the device. No network, no LLM —
 * everything the offline recommender knows about a song.
 */
data class TrackSignal(
    val trackId: String,
    /** Completed or mostly-completed plays. */
    val plays: Int = 0,
    /** Early abandons (skipped before [RecommendationEngine.SKIP_FRACTION] of the track). */
    val skips: Int = 0,
    /** Last play timestamp, epoch ms; 0 when never played. */
    val lastPlayedAt: Long = 0,
    /** When the track entered the local collection, epoch ms; 0 unknown. */
    val addedAt: Long = 0,
    /** YouTube Music like state mirrored locally, or a local thumbs-up where it exists. */
    val liked: Boolean = false,
) {
    val skipRate: Float get() = if (plays + skips == 0) 0f else skips.toFloat() / (plays + skips)
}

/**
 * The offline recommendation engine: scores and orders a local collection from listening
 * signals and metadata similarity. Pure functions over immutable inputs — platforms feed
 * signals from their stores and render whatever sections the spec asks for.
 *
 * Score = affinity × recency, where
 *   affinity = log1p(plays) × (1 − skipRate) + likedBoost
 *   recency  = exponential half-life decay over [HALF_LIFE_MS]
 * Unplayed tracks score 0 as habits but still surface through "recently added" and as
 * similarity neighbours of whatever the listener actually enjoys.
 */
object RecommendationEngine {
    const val SKIP_FRACTION = 0.5f
    const val HALF_LIFE_MS = 14L * 24 * 60 * 60 * 1000 // two weeks
    private const val LIKED_BOOST = 1.5f
    private const val ARTIST_MATCH = 1.0f
    private const val ALBUM_MATCH = 0.6f

    /** Habit score of one track: how much this listener values it, decayed by staleness. */
    fun score(signal: TrackSignal?, now: Long): Float {
        if (signal == null) return 0f
        val affinity = ln(1f + signal.plays) * (1f - signal.skipRate) +
            (if (signal.liked) LIKED_BOOST else 0f)
        if (affinity <= 0f) return 0f
        if (signal.lastPlayedAt <= 0L) return affinity * 0.5f // liked but never played here
        val age = max(0L, now - signal.lastPlayedAt).toFloat()
        val decay = 0.5f * age / HALF_LIFE_MS
        return affinity / (1f + decay)
    }

    /** Metadata similarity of two tracks — shared artist weighs most, then shared album. */
    fun similarity(a: Track, b: Track): Float {
        if (a.id == b.id) return 0f
        var s = 0f
        if (a.artist.isNotBlank() && a.artist.equals(b.artist, true)) s += ARTIST_MATCH
        if (!a.album.isNullOrBlank() && a.album.equals(b.album, true) &&
            a.artist.equals(b.artist, true)) s += ALBUM_MATCH
        return s
    }

    /** Most played recently first — the "heavy rotation" aggregate. */
    fun heavyRotation(tracks: List<Track>, signals: Map<String, TrackSignal>, now: Long, limit: Int): List<Track> =
        tracks.filter { (signals[it.id]?.plays ?: 0) > 0 }
            .sortedByDescending { score(signals[it.id], now) }
            .take(limit)

    /** Recently played first — deduped, most recent play first. */
    fun recentlyPlayed(tracks: List<Track>, signals: Map<String, TrackSignal>, limit: Int): List<Track> =
        tracks.filter { (signals[it.id]?.lastPlayedAt ?: 0) > 0 }
            .sortedByDescending { signals[it.id]?.lastPlayedAt ?: 0 }
            .take(limit)

    /** Recently added to the collection first, played or not. */
    fun recentlyAdded(tracks: List<Track>, signals: Map<String, TrackSignal>, limit: Int): List<Track> =
        tracks.filter { (signals[it.id]?.addedAt ?: 0) > 0 }
            .sortedByDescending { signals[it.id]?.addedAt ?: 0 }
            .take(limit)

    /**
     * The personal mix: top habit tracks balanced with their similarity neighbours so the
     * queue is neither a plain repeat of the top-10 nor a random walk. Interleaves one
     * discovery (unplayed/skipped rarely, similar to a loved track) after every two staples.
     */
    fun personalMix(tracks: List<Track>, signals: Map<String, TrackSignal>, now: Long, limit: Int, taste: MusicTaste? = null): List<Track> {
        val scored = tracks.map { it to score(signals[it.id], now) * (taste?.boost(it) ?: 1f) }
        val staples = scored.filter { it.second > 0f }.sortedByDescending { it.second }
        if (staples.isEmpty()) return emptyList()
        val seeds = staples.take(10).map { it.first }
        fun discoveryScore(t: Track): Float {
            val sim = seeds.maxOf { taste?.similarity(it, t) ?: similarity(it, t) }
            if (sim <= 0f) return 0f
            val habit = score(signals[t.id], now)
            val novelty = if ((signals[t.id]?.plays ?: 0) == 0) 1f else 0.3f
            return sim * novelty * (1f - (signals[t.id]?.skipRate ?: 0f)) * (taste?.boost(t) ?: 1f) + habit * 0.2f
        }
        val discoveries = tracks.filter { t -> seeds.none { it.id == t.id } && staples.none { it.first.id == t.id } }
            .map { it to discoveryScore(it) }.filter { it.second > 0f }
            .sortedByDescending { it.second }.map { it.first }.toMutableList()
        val out = mutableListOf<Track>()
        val used = mutableSetOf<String>()
        val stapleQueue = staples.map { it.first }.toMutableList()
        while (out.size < limit && (stapleQueue.isNotEmpty() || discoveries.isNotEmpty())) {
            repeat(2) {
                if (out.size >= limit) return@repeat
                val next = stapleQueue.removeFirstOrNull() ?: return@repeat
                if (used.add(next.id)) out += next
            }
            val discovery = discoveries.removeFirstOrNull()
            if (discovery != null && out.size < limit && used.add(discovery.id)) out += discovery
        }
        return out.take(limit)
    }

    /**
     * Local radio from a seed: the same mechanism as YouTube's radio but computed offline —
     * similarity neighbours first, ordered by blended similarity + habit score, skipping
     * anything the listener keeps skipping.
     */
    fun localRadio(seed: Track, tracks: List<Track>, signals: Map<String, TrackSignal>, now: Long, limit: Int, taste: MusicTaste? = null): List<Track> {
        data class Row(val track: Track, val rank: Float)
        val rows = tracks.filter { it.id != seed.id }.map { t ->
            val sim = taste?.similarity(seed, t) ?: similarity(seed, t)
            val habit = score(signals[t.id], now)
            val penalty = (signals[t.id]?.skipRate ?: 0f)
            Row(t, (sim * 2f + habit) * (taste?.boost(t) ?: 1f) - penalty * 2f)
        }.filter { it.rank > 0f }.sortedByDescending { it.rank }
        return listOf(seed) + rows.map { it.track }.take(limit - 1)
    }
}
