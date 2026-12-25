package cord.kasane.music.presentation

import cord.kasane.music.automix.AutomixTools
import cord.kasane.music.automix.LiveTransition
import cord.kasane.music.model.Track

enum class PlayerRepeat { Off, All, One }

/**
 * Everything a player surface (mini-player, bar, stage, queue, lyrics) needs, in platform-neutral units. Android and
 * Desktop map their own playback owners to it, local or remote; screens read only this.
 */
data class PlayerUiState(
    val track: Track? = null,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    /** Queue indices in the order they will actually play after the current item (follows shuffle). */
    val upcomingOrder: List<Int> = emptyList(),
    /** Queue entries the Smart Mix engine added itself; entry-level, not a track fact. */
    val autoAddedIndices: Set<Int> = emptySet(),
    /** Per-queue-index transition explainability (match, tool, tempo and key relation). */
    val transitions: Map<Int, AutomixTools.QueueTransitionInfo> = emptyMap(),
    val liveTransition: LiveTransition? = null,
    val shuffle: Boolean = false,
    val repeat: PlayerRepeat = PlayerRepeat.Off,
    val canSkipNext: Boolean = false,
    val canSkipPrevious: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    /** 0..1, or null when the owner has no volume (Android uses the system volume). */
    val volume: Float? = null,
    /** Confident leading silence of the playing file; lyrics shift by this much. */
    val introOffsetMs: Long = 0,
    /** Name of the Connect device that is playing instead of this one, when it is remote. */
    val remoteDeviceName: String? = null,
    /** Radio tuner filter chips (`All`, `Familiar`, `Discover`, ...) for the active radio queue. */
    val radioChips: List<cord.kasane.music.provider.RadioChip> = emptyList(),
) {
    val hasTrack: Boolean get() = track != null
    val isRemote: Boolean get() = remoteDeviceName != null
    val fraction: Float get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    val remainingMs: Long get() = (durationMs - positionMs).coerceAtLeast(0L)
    val upNext: List<Track> get() = upcomingOrder.mapNotNull { queue.getOrNull(it) }
    fun isAutoAdded(index: Int): Boolean = index in autoAddedIndices
}

/** The commands a player surface can issue. Local and remote owners implement it; routing is theirs, not the screen's. */
interface PlayerCommands {
    fun togglePlay()
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)
    fun setVolume(volume: Float)
    fun toggleShuffle()
    fun cycleRepeat()
    fun playIndex(index: Int)
    fun moveInQueue(from: Int, to: Int)
    fun removeFromQueue(index: Int)
    fun retry()
    fun dismissError()
}
