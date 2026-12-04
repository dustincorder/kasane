package cord.kasane.music.profile

import kotlinx.serialization.Serializable

/** Where the play was initiated from — context matters for interpreting skips. */
@Serializable
enum class ListenSource { SEARCH, PLAYLIST, RADIO, QUEUE, HOME, LIBRARY, OTHER }

@Serializable
enum class ListenEventType { PLAY, SKIP, REPLAY, COMPLETION }

/** Coarse time-of-day buckets — enough for preference shape, useless for surveillance. */
enum class DayPart(val hours: IntRange) {
    NIGHT(0..5), MORNING(6..11), DAY(12..17), EVENING(18..23);

    companion object {
        fun of(hour: Int): DayPart = entries.first { hour in it.hours }
    }
}

/**
 * One listening event, provider-independent. Skip classification (early vs late) is derived,
 * not stored — [skipEarly] uses the shared threshold: a skip in the first [EARLY_SKIP_FRACTION]
 * of the track is a negative signal, a late skip is nearly neutral.
 */
@Serializable
data class ListeningEvent(
    val type: ListenEventType,
    val trackId: String,
    val artist: String = "",
    /** Position where the event happened (skip point, replay start), ms. */
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val source: ListenSource = ListenSource.OTHER,
    val timestampMs: Long,
    /** Groups events of one continuous listening session; the engine treats within-session
     *  repeats differently from across-session returns. */
    val sessionId: String = "",
) {
    val skipEarly: Boolean
        get() = type == ListenEventType.SKIP && durationMs > 0 &&
            positionMs < durationMs * EARLY_SKIP_FRACTION

    val skipLate: Boolean get() = type == ListenEventType.SKIP && !skipEarly

    val completionRatio: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    companion object {
        /** Skip before this fraction of the track = genuine dislike; after — context-dependent. */
        const val EARLY_SKIP_FRACTION = 0.3f
    }
}
