package cord.kasane.music

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogPage
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.provider.ListenAgain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListenAgainTest {
    private fun song(id: String) = CatalogItem(id, CatalogKind.SONG, "Song $id")
    private fun page(vararg shelves: CatalogShelf) = CatalogPage("", "", null, shelves.toList())

    @Test fun takesNewestDistinctSongsAcrossDayShelves() {
        val history = page(CatalogShelf("Today", listOf(song("a"), song("b"), song("a"))),
            CatalogShelf("Yesterday", listOf(song("c"), song("b"), song("d"))))
        assertEquals(listOf("a", "b", "c", "d"), ListenAgain.fromHistory(history)!!.items.map { it.id })
    }

    @Test fun boundedBySize() {
        val history = page(CatalogShelf("Today", (1..40).map { song("s$it") }))
        assertEquals(ListenAgain.SIZE, ListenAgain.fromHistory(history)!!.items.size)
    }

    @Test fun tooLittleHistoryProducesNoShelf() {
        assertNull(ListenAgain.fromHistory(null))
        assertNull(ListenAgain.fromHistory(page(CatalogShelf("Today", listOf(song("a"), song("b"))))))
    }
}
