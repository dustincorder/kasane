package cord.kasane.music

import androidx.media3.common.Player
import cord.kasane.music.model.Track
import cord.kasane.music.playback.PlaybackUiState
import cord.kasane.music.playback.toPlayerUiState
import cord.kasane.music.presentation.PlayerRepeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerUiStateAdapterTest {
    private fun t(i: Int) = Track("id$i", "Track $i", "Artist")

    @Test fun mapsTheFactsOfTheMediaControllerProjection() {
        val src = PlaybackUiState(currentTrack = t(1), isPlaying = true, isLoading = false, currentPositionMs = 1_000, durationMs = 4_000,
            queue = listOf(t(0), t(1), t(2)), queueIndex = 1, upcomingOrder = listOf(2), autoAddedIndices = setOf(2),
            shuffleEnabled = true, repeatMode = Player.REPEAT_MODE_ALL, canSkipNext = true, canSkipPrevious = true, errorMessage = "boom", noticeMessage = "hi")
        val ui = src.toPlayerUiState()
        assertEquals("id1", ui.track?.id); assertTrue(ui.isPlaying)
        assertEquals(1_000L, ui.positionMs); assertEquals(4_000L, ui.durationMs); assertEquals(0.25f, ui.fraction)
        assertEquals(listOf("id2"), ui.upNext.map { it.id }); assertTrue(ui.isAutoAdded(2))
        assertTrue(ui.shuffle); assertEquals(PlayerRepeat.All, ui.repeat)
        assertTrue(ui.canSkipNext && ui.canSkipPrevious)
        assertEquals("boom", ui.error); assertEquals("hi", ui.notice)
        assertNull(ui.volume); assertNull(ui.remoteDeviceName)
    }

    @Test fun mapsEveryRepeatMode() {
        assertEquals(PlayerRepeat.Off, PlaybackUiState(repeatMode = Player.REPEAT_MODE_OFF).toPlayerUiState().repeat)
        assertEquals(PlayerRepeat.One, PlaybackUiState(repeatMode = Player.REPEAT_MODE_ONE).toPlayerUiState().repeat)
        assertEquals(PlayerRepeat.All, PlaybackUiState(repeatMode = Player.REPEAT_MODE_ALL).toPlayerUiState().repeat)
    }

    @Test fun anIdleProjectionHasNoTrack() {
        val ui = PlaybackUiState().toPlayerUiState()
        assertFalse(ui.hasTrack); assertFalse(ui.isRemote)
    }

    @Test fun aRemoteTargetIsNamed() {
        assertEquals("Phone", PlaybackUiState(currentTrack = t(1)).toPlayerUiState(remoteDeviceName = "Phone").remoteDeviceName)
    }
}
