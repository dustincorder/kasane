package cord.kasane.music.presentation

import cord.kasane.music.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerUiStateTest {
    private fun t(i: Int) = Track("id$i", "Track $i", "Artist")

    @Test fun anIdleStateHasNoTrackAndNoProgress() {
        val s = PlayerUiState()
        assertFalse(s.hasTrack); assertEquals(0f, s.fraction); assertNull(s.track)
    }

    @Test fun fractionIsClampedAndSafeWithUnknownDuration() {
        assertEquals(0.5f, PlayerUiState(positionMs = 50, durationMs = 100).fraction)
        assertEquals(1f, PlayerUiState(positionMs = 500, durationMs = 100).fraction)
        assertEquals(0f, PlayerUiState(positionMs = 5, durationMs = 0).fraction)
        assertEquals(0f, PlayerUiState(positionMs = -5, durationMs = 100).fraction)
    }

    @Test fun remainingNeverGoesNegative() {
        assertEquals(60_000, PlayerUiState(positionMs = 40_000, durationMs = 100_000).remainingMs)
        assertEquals(0, PlayerUiState(positionMs = 120_000, durationMs = 100_000).remainingMs)
    }

    @Test fun upNextFollowsTheEngineOrderNotTheListOrder() {
        val s = PlayerUiState(queue = (0..4).map(::t), queueIndex = 1, upcomingOrder = listOf(4, 2, 3))
        assertEquals(listOf("id4", "id2", "id3"), s.upNext.map { it.id })
    }

    @Test fun upNextIgnoresIndicesOutsideTheQueue() {
        val s = PlayerUiState(queue = (0..1).map(::t), queueIndex = 0, upcomingOrder = listOf(1, 9, -1))
        assertEquals(listOf("id1"), s.upNext.map { it.id })
    }

    @Test fun autoAddedIsPerQueueEntryNotPerTrack() {
        val s = PlayerUiState(queue = listOf(t(1), t(1)), autoAddedIndices = setOf(1))
        assertFalse(s.isAutoAdded(0)); assertTrue(s.isAutoAdded(1))
    }

    @Test fun remoteTargetsAreNamedForTheUi() {
        assertEquals("Phone", PlayerUiState(remoteDeviceName = "Phone").remoteDeviceName)
        assertTrue(PlayerUiState(remoteDeviceName = "Phone").isRemote)
        assertFalse(PlayerUiState().isRemote)
    }
}
