package cord.kasane.music.playback

import cord.kasane.music.model.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The queue snapshot a player writes so the next launch shows the same track, position and
 * modes it had. [Track] already carries the display metadata (title, artist, duration, art),
 * so the restored Now Playing renders before any network resolve; media URLs are never
 * persisted — they are re-resolved on play.
 */
@Serializable
data class PersistedPlaybackState(
    val schema: Int = SCHEMA,
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    val positionMs: Long = 0,
    val volume: Float = 1f,
    val shuffle: Boolean = false,
    /** "off" | "all" | "one" — the Connect wire encoding; each platform maps to its own enum. */
    val repeat: String = "off",
    /** Whether playback was running when saved; platforms decide if a restart resumes or pauses. */
    val wasPlaying: Boolean = false,
    val savedAtMs: Long = 0,
    val autoAddedIds: Set<String> = emptySet(),
) {
    companion object {
        /** Bump when the layout changes; [parse] must migrate every older schema it accepts. */
        const val SCHEMA = 1

        /**
         * Decodes a stored payload: unreadable JSON, a newer schema and a snapshot whose
         * index points outside its queue all degrade to null — persistence failure must
         * never break startup.
         */
        fun parse(json: Json, text: String): PersistedPlaybackState? =
            runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
                ?.takeIf { it.schema <= SCHEMA && it.queue.isNotEmpty() && it.index in it.queue.indices }
    }
}

/**
 * Storage contract — one small payload per install. Implementations write atomically
 * (tmp + rename) and never persist secrets, tokens or resolved stream URLs.
 *
 * Restore semantics (shared by every client): queue, index, position and modes land in
 * player state without touching the network; media is resolved only when the user plays.
 * The desktop restores paused; a client that can resume (Android/Media3) uses [wasPlaying].
 */
interface PlaybackStateStore {
    fun read(): PersistedPlaybackState?
    fun write(state: PersistedPlaybackState)
}
