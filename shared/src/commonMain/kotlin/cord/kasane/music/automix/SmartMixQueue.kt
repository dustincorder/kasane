package cord.kasane.music.automix

import cord.kasane.music.profile.MoodVector

/**
 * Smart Mix owns exactly one thing: the system-generated part of the upcoming queue (radio-filled and its own picks).
 * Everything else is the listener's. (docs/PRODUCT_SPEC.md, "Automix and Smart Mix".) This object is the single source of
 * truth for both clients: they only gather candidates and apply [edits].
 *
 * - Plain playback keeps the queue as given, and so does Automix: it only prepares transitions between neighbours.
 * - Smart Mix re-ranks the HEAD of the system region: the next [LOOKAHEAD] system entries become the best chain of picks;
 *   the rest of the system entries (e.g. the long tail of a YouTube Music radio) keep their order behind them. User entries
 *   (queued by hand, or the collection they started) are never removed or moved relative to each other, and the current
 *   track is never touched.
 * - Candidates come from one pool: the system entries already queued plus YouTube Music's radio/recommendations while
 *   online; the local library offline. There is no silent fallback from online to the local library.
 * - The head is recomputed when the current track, the mixing settings or the mood changes ([trigger]); with unchanged
 *   inputs the result is unchanged (idempotent, deterministic per day).
 */
object SmartMixQueue {
    const val LOOKAHEAD = 5

    enum class Pool { REMOTE, LOCAL }

    /** Online (network usable and not in Offline Only) draws on YouTube Music; otherwise the local library. */
    fun pool(networkUsable: Boolean): Pool = if (networkUsable) Pool.REMOTE else Pool.LOCAL

    /** A queue entry as the planner sees it: [system] is true for radio-filled and Smart Mix-picked tracks. */
    data class Slot(val id: String, val system: Boolean)

    /** What changes the mixing situation: the settings and the full quantized session mood vector. */
    fun signature(settings: AutomixSettings, mood: MoodVector?, manualMood: Boolean): String {
        val weightsKey = mood?.weights?.joinToString(",") { ((it * 100f).toInt()).toString() } ?: "none"
        return "$settings|$weightsKey|${mood?.confidence?.let { (it * 10).toInt() }}|$manualMood"
    }

    /** The head is rebuilt when this changes: a new current track or a new signature. */
    fun trigger(currentId: String, signature: String): String = "$currentId|$signature"

    /** Greedy look-ahead chain: each pick is scored against the previous one, tracking artist/track diversity across picks. */
    fun chain(
        start: MixTrack, candidates: List<MixTrack>, settings: AutomixSettings, count: Int,
        recent: List<Triple<String, String, Long>> = emptyList(),
        targetMood: MoodVector? = null, targetManual: Boolean = false, dayEpoch: Long = 0,
    ): List<ScoredCandidate> {
        val picks = mutableListOf<ScoredCandidate>()
        var from = start
        var pool = candidates.filter { it.id != start.id }.distinctBy { it.id }
        val chainRecent = recent.toMutableList()
        if (start.artist.isNotBlank()) chainRecent += Triple(start.id, start.artist, 0L)
        repeat(count) { step ->
            val top = AutomixEngine.pickNext(from, pool, settings, chainRecent, targetMood, targetManual, dayEpoch) ?: return picks
            // Sona 1-step lookahead tie-breaker: among analyzed near-ties within 0.06, prefer
            // the candidate that also has the strongest continuation in the remaining pool.
            val next = if (step + 1 < count && pool.size >= 4 && top.track.analysis != null) {
                val scoredTop = pool.filter { it.analysis != null }
                    .map { AutomixEngine.score(from, it, settings, chainRecent, targetMood, targetManual) }
                    .filter { it.score >= top.score - 0.06 }
                    .sortedByDescending { it.score }
                    .take(4)
                if (scoredTop.size > 1) {
                    scoredTop.maxByOrNull { cand ->
                        val rem = pool.filter { it.id != cand.track.id && it.analysis != null }.take(12)
                        val bestNext = rem.maxOfOrNull { AutomixEngine.score(cand.track, it, settings).score } ?: 0.5
                        cand.score + 0.10 * (bestNext - 0.5)
                    } ?: top
                } else top
            } else top
            picks += next
            chainRecent += Triple(next.track.id, next.track.artist, 0L)
            from = next.track
            pool = pool.filter { it.id != next.track.id }
        }
        return picks
    }

    /**
     * The new upcoming queue: user entries first, in their order; then the [picks] (at most [window]) as the head of the
     * system region; then the remaining existing system entries in their original order. Nothing is dropped except
     * duplicates, and a pick never duplicates a user entry.
     */
    fun merge(upcoming: List<Slot>, picks: List<String>, window: Int = LOOKAHEAD): List<Slot> {
        val user = upcoming.filter { !it.system }
        val userIds = user.map { it.id }.toSet()
        val head = picks.filter { it !in userIds }.distinct().take(window)
        val headIds = head.toSet()
        val seen = mutableSetOf<String>()
        val rest = upcoming.filter { it.system && it.id !in headIds && it.id !in userIds && seen.add(it.id) }
        return user + head.map { Slot(it, system = true) } + rest.map { Slot(it.id, system = true) }
    }

    sealed interface Edit {
        data class Move(val from: Int, val to: Int) : Edit
        data class Insert(val at: Int, val id: String) : Edit
        data class Remove(val at: Int) : Edit
    }

    /**
     * The minimal in-place edits that turn [current] (ids of the upcoming queue, nearest first) into [desired]. Indices are
     * relative to the upcoming queue and valid when applied in order — the same list for Media3 and the desktop queue.
     */
    fun edits(current: List<String>, desired: List<String>): List<Edit> {
        val list = current.toMutableList()
        val out = mutableListOf<Edit>()
        desired.forEachIndexed { i, id ->
            if (i < list.size && list[i] == id) return@forEachIndexed
            val from = (i until list.size).firstOrNull { list[it] == id }
            if (from != null) { out += Edit.Move(from, i); list.add(i, list.removeAt(from)) }
            else { out += Edit.Insert(i, id); list.add(i, id) }
        }
        while (list.size > desired.size) { out += Edit.Remove(list.size - 1); list.removeAt(list.size - 1) }
        return out
    }
}
