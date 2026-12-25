package cord.kasane.music.ui.components

import cord.kasane.studio.components.StudioSheet

import cord.kasane.studio.components.studioSurface
import androidx.compose.foundation.layout.Box

import cord.kasane.studio.theme.Studio

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.Track
import cord.kasane.music.playback.PlaybackUiState
import cord.kasane.music.profile.MoodVector
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.screens.QueueUiState

/** The queue screen is common code (:ui); Android projects its Media3 state into it and hosts it in a sheet. */
@Composable
fun QueueSheet(
    state: PlaybackUiState,
    onPlayIndex: (Int) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onRemove: (Int) -> Unit,
    onDismiss: () -> Unit,
    trackMood: ((String) -> MoodVector?)? = null,
    onSelectRadioChip: ((cord.kasane.music.provider.RadioChip) -> Unit)? = null,
) {
    StudioSheet(onDismiss = onDismiss, containerColor = Studio.colors.ground) {
        QueueContent(state, onPlayIndex, onMove, onRemove, trackMood = trackMood, onSelectRadioChip = onSelectRadioChip)
    }
}

@Composable
fun QueueContent(
    state: PlaybackUiState,
    onPlayIndex: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    trackMood: ((String) -> MoodVector?)? = null,
    onSelectRadioChip: ((cord.kasane.music.provider.RadioChip) -> Unit)? = null,
) {
    cord.kasane.ui.screens.QueueContent(
        QueueUiState(state.queue, state.queueIndex, state.upcomingOrder, state.isPlaying, state.isLoading, state.shuffleEnabled,
            autoAddedIndices = state.autoAddedIndices, transitionInfo = state.transitionInfo, radioChips = state.radioChips),
        onPlayIndex, onMove, onRemove, Modifier.heightIn(max = 640.dp).navigationBarsPadding(),
        trackMood = trackMood, onSelectRadioChip = onSelectRadioChip)
}

@Preview(name = "412", showBackground = true, widthDp = 412, heightDp = 892)
@Composable
fun QueuePreview() {
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            val tracks = listOf("Intro", "Midnight City Lights", "Subway Melancholy with a very long title that has to truncate", "Synthetic Dawn", "Neon Drift", "Echoes").mapIndexed { i, t -> Track("track$i", t, "Artist $i", durationSeconds = 180.0 + i * 7) }
            QueueContent(PlaybackUiState(currentTrack = tracks[2], queue = tracks, queueIndex = 2, isPlaying = true, upcomingOrder = listOf(3, 4, 5)), {}, { _, _ -> }, {})
        }
    }
}
