package cord.kasane.desktop.playback

import cord.kasane.music.playback.PersistedPlaybackState
import cord.kasane.music.playback.PlaybackStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Owns save/restore of the player snapshot: restores once at construction, then writes the
 * latest state at most every [SAVE_INTERVAL_MS] while it keeps changing, plus a final write
 * on [flush] (called from `DesktopApp.close`). A killed process loses at most that window
 * of position; a clean exit loses nothing.
 */
@OptIn(FlowPreview::class)
class PlaybackPersistence(
    private val player: DesktopPlayer,
    private val store: PlaybackStateStore,
    scope: CoroutineScope,
) {
    init {
        store.read()?.let { s ->
            player.restore(
                s.queue, s.index, s.positionMs / 1000.0, s.shuffle,
                when (s.repeat) {
                    "all" -> RepeatMode.ALL
                    "one" -> RepeatMode.ONE
                    else -> RepeatMode.OFF
                },
                s.volume,
                s.autoAddedIds,
            )
        }
        scope.launch {
            player.state.sample(SAVE_INTERVAL_MS).distinctUntilChanged().collect { write(it) }
        }
    }

    fun flush() = write(player.state.value)

    private fun write(s: PlayerState) {
        if (s.queue.isEmpty() || s.index !in s.queue.indices) return
        store.write(PersistedPlaybackState(
            queue = s.queue, index = s.index,
            positionMs = (s.positionSec * 1000).toLong().coerceAtLeast(0),
            volume = s.volume.coerceIn(0f, 1f),
            shuffle = s.shuffle,
            repeat = s.repeat.name.lowercase(),
            wasPlaying = s.isPlaying,
            autoAddedIds = s.autoAddedIds,
        ))
    }

    private companion object { const val SAVE_INTERVAL_MS = 2_000L }
}
