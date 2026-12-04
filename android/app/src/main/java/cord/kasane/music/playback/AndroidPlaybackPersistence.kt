package cord.kasane.music.playback

import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * :app side of the shared [PlaybackStateStore] contract (`playback.json`, schema v1 — the same
 * file format the desktop writes). Restores queue/index/position/modes once at service start
 * and writes the snapshot at most every [periodMs] while state keeps changing, on every pause,
 * and synchronously on [flush] (service teardown).
 *
 * Restore is deliberately lazy: [apply] never calls `prepare()` — YouTube items carry
 * `kasane://track/…` URIs that `TransportMediaSource` resolves only on play, so the queue
 * renders fully offline and a cold start never waits on the network. `wasPlaying` is recorded
 * for schema parity but a cold start always resumes paused — like the desktop.
 */
class AndroidPlaybackPersistence(
    private val player: Player,
    private val store: PlaybackStateStore,
    private val scope: CoroutineScope,
    private val periodMs: Long = PERIOD_MS,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** While an automix overlap ramps the player volume, this returns the user's volume
     *  instead — otherwise a process death mid-fade would restore a partially faded volume
     *  as the user's preference. Null means no override active. */
    private val volumeOverride: (() -> Float?)? = null,
) {
    @Volatile private var dirty = false

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            dirty = true
            // A paused player's final position is worth a write outside the periodic tick.
            if (!player.isPlaying) write()
            // The restored queue sits in STATE_IDLE without prepare(): an external play
            // intent (headset button, notification, system resumption) must still start it.
            if (player.playWhenReady && player.playbackState == Player.STATE_IDLE &&
                player.mediaItemCount > 0
            ) {
                player.prepare()
            }
        }
    }

    fun start() {
        player.addListener(listener)
        scope.launch {
            while (isActive) {
                delay(periodMs)
                if (dirty || player.isPlaying) write()
            }
        }
    }

    /** Restores the stored snapshot once; a missing/corrupt/newer-schema file restores nothing. */
    fun restore() {
        store.read()?.let(::apply)
    }

    private fun apply(s: PersistedPlaybackState) {
        val items = s.queue.map { PlaybackService.trackToMediaItem(it) }
        if (items.isEmpty()) return
        player.setMediaItems(items, s.index.coerceIn(0, items.lastIndex), s.positionMs.coerceAtLeast(0))
        player.shuffleModeEnabled = s.shuffle
        player.repeatMode = when (s.repeat) {
            "all" -> Player.REPEAT_MODE_ALL
            "one" -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        player.volume = s.volume.coerceIn(0f, 1f)
    }

    /** Final synchronous write for service teardown — must not depend on the periodic job. */
    fun flush() {
        snapshot()?.let { runCatching { store.write(it) } }
    }

    fun close() {
        player.removeListener(listener)
    }

    private fun write() {
        dirty = false
        val snap = snapshot() ?: return
        scope.launch(io) { runCatching { store.write(snap) } }
    }

    private fun snapshot(): PersistedPlaybackState? {
        val count = player.mediaItemCount
        val index = player.currentMediaItemIndex
        if (count == 0 || index !in 0 until count) return null
        return PersistedPlaybackState(
            queue = (0 until count).map { PlaybackService.mediaItemToTrack(player.getMediaItemAt(it)) },
            index = index,
            positionMs = player.currentPosition.coerceAtLeast(0),
            volume = volumeOverride?.invoke() ?: player.volume,
            shuffle = player.shuffleModeEnabled,
            repeat = when (player.repeatMode) {
                Player.REPEAT_MODE_ALL -> "all"
                Player.REPEAT_MODE_ONE -> "one"
                else -> "off"
            },
            wasPlaying = player.isPlaying,
        )
    }

    private companion object {
        const val PERIOD_MS = 2_000L
    }
}
