package cord.kasane.music.profile

import androidx.media3.common.Player

/**
 * Translates Media3 player transitions into provider-independent [ListeningEvent]s.
 *
 * Dedup decision (documented): the existing History feature records counted plays into Room
 * for display — it has no skips/positions/sessions and its schema can't grow without a
 * forbidden destructive migration. This recorder therefore observes the SAME player hooks but
 * writes to the listener profile instead; history remains untouched. Overlap is one boolean
 * of CPU per transition.
 *
 * Time-of-day note: the shared profile buckets by `ts % 24h` — timestamps handed in here are
 * shifted by the device timezone offset so buckets mean LOCAL time, per the shared contract.
 */
class ListeningRecorder(
    private val emit: (ListeningEvent) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private var currentId: String? = null
    private var currentArtist: String = ""
    private var currentDurationMs: Long = 0
    private var sessionId: String = newSession()
    private var lastEventAt: Long = 0
    private var endedNaturally = false

    /** A session breaks after 30 minutes of silence — matches the scrobbler's intuition. */
    private fun newSession() = "s${nowMs()}"
    private fun session(): String {
        if (nowMs() - lastEventAt > 30 * 60_000) sessionId = newSession()
        return sessionId
    }

    /** Local-time-shifted timestamp per the shared daypart contract. */
    private fun localTs(): Long {
        val now = nowMs()
        return now + java.util.TimeZone.getDefault().getOffset(now)
    }

    /** Duration arrives after the transition (player resets) — the READY state backfills it. */
    fun updateDuration(durationMs: Long) {
        if (durationMs > 0) currentDurationMs = durationMs
    }

    fun trackStarted(id: String, artist: String, durationMs: Long) {
        currentId = id; currentArtist = artist; currentDurationMs = durationMs
        endedNaturally = false
        emit(ListeningEvent(ListenEventType.PLAY, id, artist, durationMs = durationMs,
            timestampMs = localTs(), sessionId = session()).also { lastEventAt = nowMs() })
    }

    /**
     * Classification of a media-item transition away from [currentId]:
     *  - natural end (AUTO) → COMPLETION
     *  - manual seek away (SEEK) → SKIP with position — early/late derived in shared core
     *  - same item restarting after an end or near-end → REPLAY
     */
    fun transitionAway(positionMs: Long, reason: Int, nextMediaId: String?, automaticMix: Boolean = false) {
        val id = currentId ?: return
        val ts = localTs()
        val automatic = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || automaticMix
        when {
            automatic && nextMediaId == id ->
                emit(ListeningEvent(ListenEventType.REPLAY, id, currentArtist, positionMs, currentDurationMs,
                    timestampMs = ts, sessionId = session()))
            automatic ->
                emit(ListeningEvent(ListenEventType.COMPLETION, id, currentArtist,
                    currentDurationMs, currentDurationMs, timestampMs = ts, sessionId = session()))
            nextMediaId == id && endedNaturally ->
                emit(ListeningEvent(ListenEventType.REPLAY, id, currentArtist, positionMs, currentDurationMs,
                    timestampMs = ts, sessionId = session()))
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK ->
                emit(ListeningEvent(ListenEventType.SKIP, id, currentArtist, positionMs, currentDurationMs,
                    timestampMs = ts, sessionId = session()))
            else -> {
                // Kasane's radio-fill mutates the playlist at track boundaries — the transition
                // reason then arrives as PLAYLIST_CHANGED and the AUTO/SEEK distinction is lost.
                // Positional inference is the honest semantic left: near-end = completion-ish,
                // early = a skip no matter which button or mutation caused it.
                if (nextMediaId != null && nextMediaId != id && currentDurationMs > 0) {
                    val ratio = positionMs.toFloat() / currentDurationMs
                    when {
                        ratio >= 0.85f -> emit(ListeningEvent(ListenEventType.COMPLETION, id, currentArtist,
                            positionMs, currentDurationMs, timestampMs = ts, sessionId = session()))
                        positionMs >= 5_000 -> emit(ListeningEvent(ListenEventType.SKIP, id, currentArtist,
                            positionMs, currentDurationMs, timestampMs = ts, sessionId = session()))
                        else -> Unit // first seconds — ambiguous, honest nothing
                    }
                }
            }
        }
        lastEventAt = nowMs()
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) endedNaturally = true
    }

    fun playbackEnded(positionMs: Long) {
        // STATE_ENDED without a follow-up item — the completion transition already fired via AUTO
        // in the normal case; this only closes a dangling session
        lastEventAt = nowMs()
    }
}
