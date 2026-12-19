package cord.kasane.music
import cord.kasane.music.model.Track
import cord.kasane.music.playback.QueuePolicy
import kotlin.test.*
class QueuePolicyTest {
    @Test fun keepsOrderAndRemovesDuplicateMediaIds() {
        val a = Track("a", "A", "Artist")
        val b = Track("b", "B", "Artist")
        assertEquals(listOf(a,b), QueuePolicy.prepare(listOf(a,a,b)))
    }
    @Test fun movesEarlierItemImmediatelyAfterCurrent() { assertEquals(1, QueuePolicy.nextInsertionIndex(1, 0, 4)) }
    @Test fun movesLaterItemAfterCurrent() { assertEquals(2, QueuePolicy.nextInsertionIndex(1, 3, 4)) }
    @Test fun insertsNewItemAfterCurrent() { assertEquals(2, QueuePolicy.nextInsertionIndex(1, null, 4)) }
    @Test fun rejectsBlankIds() { assertTrue(QueuePolicy.prepare(listOf(Track("", "", ""))).isEmpty()) }
    @Test fun capsUnboundedLists() {
        assertEquals(QueuePolicy.LIMIT, QueuePolicy.prepare((0..3000).map { Track("$it", "$it", "") }).size)
    }

    @Test fun radioOnCurrentTrackAnchorsAtIt() {
        val tracks = (0..4).map { Track("t$it", "T$it", "") }
        val start = QueuePolicy.anchoredRadio(tracks, index = 2, seedId = "t2")!!
        // The playing item stays put with its position — only the upcoming tail is replaced.
        assertEquals(tracks.take(3), start.items)
        assertEquals(2, start.startIndex)
        assertFalse(start.shuffle)
    }

    @Test fun radioOnAnotherTrackStartsFresh() {
        val tracks = (0..4).map { Track("t$it", "T$it", "") }
        assertNull(QueuePolicy.anchoredRadio(tracks, index = 1, seedId = "t3"))
        assertNull(QueuePolicy.anchoredRadio(tracks, index = 9, seedId = "t1"))
        assertNull(QueuePolicy.anchoredRadio(emptyList(), index = 0, seedId = "t0"))
    }

    @Test fun enrichFromRadioFillsOnlyMissingFields() {
        val seed = Track("a", "A", "", album = null, durationSeconds = 0.0)
        val full = Track("a", "A (radio)", "Artist", album = "Album", durationSeconds = 200.0, thumbnailUri = "art", videoType = "ATV")
        val result = QueuePolicy.enrichFromRadio(listOf(seed), listOf(full))
        assertEquals(Track("a", "A", "Artist", album = "Album", durationSeconds = 200.0, thumbnailUri = "art", videoType = "ATV"), result.single())
    }

    @Test fun enrichFromRadioNeverOverwritesExistingData() {
        val queued = Track("a", "A", "Mine", album = "My Album", durationSeconds = 100.0, thumbnailUri = "mine", videoType = "OMV")
        val page = Track("a", "A", "Other", album = "Other Album", durationSeconds = 200.0, thumbnailUri = "other", videoType = "ATV")
        val queue = listOf(queued)
        assertSame(queue, QueuePolicy.enrichFromRadio(queue, listOf(page)))
    }

    @Test fun enrichFromRadioLeavesUnrelatedIdsAlone() {
        val other = Track("b", "B", "")
        val result = QueuePolicy.enrichFromRadio(listOf(Track("a", "A", ""), other), listOf(Track("a", "A", "Artist")))
        assertEquals("Artist", result[0].artist)
        assertSame(other, result[1])
    }

    @Test fun enrichFromRadioReturnsSameInstanceWhenNothingMatches() {
        val queue = listOf(Track("a", "A", ""))
        assertSame(queue, QueuePolicy.enrichFromRadio(queue, listOf(Track("z", "Z", "Artist"))))
        assertSame(queue, QueuePolicy.enrichFromRadio(queue, emptyList()))
    }
}
