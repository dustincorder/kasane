package cord.kasane.music.automix

import cord.kasane.music.profile.MoodVector

/**
 * Smart Mix owns exactly one thing: the system-generated tail of the upcoming queue. Everything else is the listener's.
 * (docs/PRODUCT_SPEC.md, "Automix and Smart Mix".)
 *
 * - Plain playback keeps the queue as given, and so does Automix: it only prepares transitions between neighbours.
 * - Smart Mix keeps a short look-ahead of picks after the user's own entries. The current track is never touched, and
 *   entries the listener queued (manually, or the collection they started) are never removed or moved by Smart Mix.
 * - Candidates come from one pool: YouTube Music's recommendations/radio while online, the local library offline.
 * - A change of mood, vibe or mixing settings replaces the system tail; otherwise the tail is only topped up, so
 *   what is already queued ahead stays put and the queue does not shuffle itself every few seconds.
 */
object SmartMixQueue {
    const val LOOKAHEAD = 5

    enum class Pool { REMOTE, LOCAL }

    /** Online (network usable and not in Offline Only) draws on YouTube Music; otherwise the local library. */
    fun pool(networkUsable: Boolean): Pool = if (networkUsable) Pool.REMOTE else Pool.LOCAL

    /** A queue entry as the planner sees it: [system] is true for radio-filled and Smart Mix-picked tracks. */
    data class Slot(val id: String, val system: Boolean)

    /** What triggers a replace: the mixing settings and the session mood (including a manual pick). */
    fun signature(settings: AutomixSettings, mood: MoodVector?, manualMood: Boolean): String =
        "$settings|${mood?.dominant}|${mood?.confidence?.let { (it * 10).toInt() }}|$manualMood"

    /** Greedy look-ahead chain: each pick is scored against the previous one, never repeating a candidate. */
    fun chain(
        start: MixTrack, candidates: List<MixTrack>, settings: AutomixSettings, count: Int,
        recent: List<Triple<String, String, Long>> = emptyList(),
        targetMood: MoodVector? = null, targetManual: Boolean = false, dayEpoch: Long = 0,
    ): List<ScoredCandidate> {
        val picks = mutableListOf<ScoredCandidate>()
        var from = start
        var pool = candidates.filter { it.id != start.id }.distinctBy { it.id }
        repeat(count) {
            val next = AutomixEngine.pickNext(from, pool, settings, recent, targetMood, targetManual, dayEpoch) ?: return picks
            picks += next
            from = next.track
            pool = pool.filter { it.id != next.track.id }
        }
        return picks
    }

    /**
     * The new upcoming queue. User entries keep their order and come first; system entries are [picks] (replace) or the
     * existing system entries plus [picks] up to [lookahead] (top-up). Duplicates of user entries are dropped.
     */
    fun merge(upcoming: List<Slot>, picks: List<String>, replace: Boolean, lookahead: Int = LOOKAHEAD): List<Slot> {
        val user = upcoming.filter { !it.system }
        val taken = user.map { it.id }.toMutableSet()
        val kept = if (replace) emptyList() else upcoming.filter { it.system && taken.add(it.id) }
        val added = picks.filter { taken.add(it) }.take((lookahead - kept.size).coerceAtLeast(0))
        return user + kept + added.map { Slot(it, system = true) }
    }

    /** How many system entries still wait in the queue. */
    fun systemAhead(upcoming: List<Slot>): Int = upcoming.count { it.system }
}
