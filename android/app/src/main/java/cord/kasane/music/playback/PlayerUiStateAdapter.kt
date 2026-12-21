package cord.kasane.music.playback

import androidx.media3.common.Player
import cord.kasane.music.presentation.PlayerRepeat
import cord.kasane.music.presentation.PlayerUiState

/** Maps the MediaController projection to the platform-neutral player contract used by every player surface. */
fun PlaybackUiState.toPlayerUiState(remoteDeviceName: String? = null): PlayerUiState = PlayerUiState(
    track = currentTrack,
    isPlaying = isPlaying,
    isLoading = isLoading,
    positionMs = currentPositionMs,
    durationMs = durationMs,
    queue = queue,
    queueIndex = queueIndex,
    upcomingOrder = upcomingOrder,
    autoAddedIndices = autoAddedIndices,
    transitions = transitionInfo,
    liveTransition = liveTransition,
    shuffle = shuffleEnabled,
    repeat = when (repeatMode) { Player.REPEAT_MODE_ALL -> PlayerRepeat.All; Player.REPEAT_MODE_ONE -> PlayerRepeat.One; else -> PlayerRepeat.Off },
    canSkipNext = canSkipNext,
    canSkipPrevious = canSkipPrevious,
    error = errorMessage,
    notice = noticeMessage,
    remoteDeviceName = remoteDeviceName,
)
