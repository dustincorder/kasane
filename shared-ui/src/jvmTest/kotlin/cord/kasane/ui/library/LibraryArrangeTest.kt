package cord.kasane.ui.library

import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryArrangeTest {
    private data class Row(val title: String, val sub: String = "")
    private val rows = listOf(Row("Zebra", "Band A"), Row("apple", "Band B"), Row("Mango", "Band A"), Row("Éclair", "Band C"))
    private fun arrange(q: String = "", sort: LibrarySort = LibrarySort.Added, pinned: Int = 0) =
        rows.arranged(q, sort, { it.title }, { it.sub }, pinned).map { it.title }

    @Test fun addedKeepsTheServerOrder() = assertEquals(listOf("Zebra", "apple", "Mango", "Éclair"), arrange())

    @Test fun nameSortsIgnoreCaseAndAccents() {
        assertEquals(listOf("apple", "Éclair", "Mango", "Zebra"), arrange(sort = LibrarySort.NameAsc))
        assertEquals(listOf("Zebra", "Mango", "Éclair", "apple"), arrange(sort = LibrarySort.NameDesc))
    }

    @Test fun queryMatchesTitleOrSubtitleEveryWord() {
        assertEquals(listOf("Zebra"), arrange("zebra band a"))
        assertEquals(listOf("Éclair"), arrange("eclair"))
        assertEquals(emptyList(), arrange("band a zzz"))
    }

    @Test fun pinnedItemsStayFirstWhateverTheSort() {
        assertEquals(listOf("Zebra", "apple", "Éclair", "Mango"), arrange(sort = LibrarySort.NameAsc, pinned = 1))
    }

    @Test fun aBlankQueryChangesNothing() = assertEquals(arrange(), arrange("   "))
}
