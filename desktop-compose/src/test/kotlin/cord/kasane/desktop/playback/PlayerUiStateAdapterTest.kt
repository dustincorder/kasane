package cord.kasane.desktop.playback

import cord.kasane.music.model.Track
import cord.kasane.music.presentation.PlayerRepeat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerUiStateAdapterTest {
    private fun t(i: Int) = Track("id$i", "Track $i", "Artist")

    @Test fun convertsSecondsToMillisecondsAndIdsToQueueIndices() {
        val src = PlayerState(queue = (0..3).map(::t), index = 1, isPlaying = true, positionSec = 12.5, durationSec = 50.0, volume = 0.4f,
            shuffle = true, repeat = RepeatMode.ONE, autoAddedIds = setOf("id3"), error = "e", notice = "n", introOffsetMs = 800)
        val ui = src.toPlayerUiState()
        assertEquals("id1", ui.track?.id); assertEquals(12_500L, ui.positionMs); assertEquals(50_000L, ui.durationMs); assertEquals(0.25f, ui.fraction)
        assertEquals(listOf("id2", "id3"), ui.upNext.map { it.id })
        assertTrue(ui.isAutoAdded(3)); assertFalse(ui.isAutoAdded(2))
        assertEquals(0.4f, ui.volume); assertTrue(ui.shuffle); assertEquals(PlayerRepeat.One, ui.repeat)
        assertEquals("e", ui.error); assertEquals("n", ui.notice); assertEquals(800L, ui.introOffsetMs)
        assertTrue(ui.canSkipNext && ui.canSkipPrevious)
    }

    @Test fun anEmptyQueueHasNoTrackAndNoUpNext() {
        val ui = PlayerState().toPlayerUiState()
        assertFalse(ui.hasTrack); assertTrue(ui.upNext.isEmpty()); assertFalse(ui.canSkipNext)
    }

    @Test fun repeatAllKeepsNextAvailableAtTheEnd() {
        val ui = PlayerState(queue = (0..1).map(::t), index = 1, repeat = RepeatMode.ALL).toPlayerUiState()
        assertTrue(ui.canSkipNext); assertEquals(PlayerRepeat.All, ui.repeat)
    }

    @Test fun aRemoteTargetIsNamed() {
        assertEquals("Laptop", PlayerState(queue = listOf(t(0)), index = 0).toPlayerUiState(remoteDeviceName = "Laptop").remoteDeviceName)
    }
}
