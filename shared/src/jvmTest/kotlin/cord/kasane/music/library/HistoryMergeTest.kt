package cord.kasane.music.library

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryMergeTest {

    private data class Local(val id: String, val at: Long, val ord: Int)

    private val now: Long = java.util.Calendar.getInstance().apply {
        set(2025, 11, 3, 20, 0, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun day(offset: Int, hour: Int = 12): Long = java.util.Calendar.getInstance().apply {
        timeInMillis = now; add(java.util.Calendar.DAY_OF_YEAR, -offset)
        set(java.util.Calendar.HOUR_OF_DAY, hour); set(java.util.Calendar.MINUTE, 0)
    }.timeInMillis

    private fun song(id: String) = CatalogItem(id, CatalogKind.SONG, "t$id")
    private fun shelf(title: String, vararg ids: String) = CatalogShelf(title, ids.map(::song))

    private fun merge(local: List<Local>, shelves: List<CatalogShelf>) =
        mergeHistory(local, shelves, { it.at }, { it.ord }, { it.id }, now, Locale.ENGLISH)

    @Test fun filteringHistoryKeepsMatchingEntriesInTheirOriginalDays() {
        val history = merge(
            listOf(Local("local", day(0), 1)),
            listOf(shelf("Today", "skip"), shelf("Yesterday", "remote")),
        )
        val filtered = history.matchingHistory("MATCH ARTIST") { "Local artist match" }
        assertEquals(listOf("Today"), filtered.map { it.label })
        assertEquals("local", filtered.single().entries.single().local?.id)
        assertEquals(listOf("Yesterday"), history.matchingHistory("tREMOTE") { it.id }.map { it.label })
        assertEquals(history, history.matchingHistory(" ") { it.id })
    }

    @Test fun `local-only without remote is the plain local grouping`() {
        val out = merge(listOf(Local("a", day(0), 1), Local("b", day(1), 2)), emptyList())
        assertEquals(listOf("Today", "Yesterday"), out.map { it.label })
        assertEquals("a", out[0].entries[0].local?.id)
    }

    @Test fun `remote never overwrites a local row of the same track on the same day`() {
        val out = merge(listOf(Local("a", day(0), 1)), listOf(shelf("Today", "a", "b")))
        assertEquals(1, out.size)
        val ids = out[0].entries.map { it.local?.id ?: it.remote?.id }
        assertEquals(listOf("a", "b"), ids)
        assertEquals(1, out[0].entries.count { it.local != null })
        assertTrue(out[0].entries[0].local != null, "local row comes first")
    }

    @Test fun `remote supplements days the client never saw`() {
        val out = merge(
            listOf(Local("a", day(0), 1)),
            listOf(shelf("Today", "a"), shelf("Yesterday", "x"), shelf("December 1, 2025", "old1")),
        )
        assertEquals(listOf("Today", "Yesterday", "Dec 1, 2025"), out.map { it.label })
        assertEquals(listOf("x"), out[1].entries.map { it.remote?.id })
    }

    @Test fun `remote repeats within one day collapse to the first occurrence`() {
        val out = merge(emptyList(), listOf(shelf("Today", "a", "a", "b", "a")))
        assertEquals(listOf("a", "b"), out[0].entries.map { it.remote?.id })
    }

    @Test fun `same song on different days is not a duplicate`() {
        val out = merge(
            listOf(Local("a", day(0), 1)),
            listOf(shelf("Today", "a"), shelf("Yesterday", "a")),
        )
        assertEquals(2, out.size)
        assertEquals(listOf("a"), out[1].entries.map { it.remote?.id }, "yesterday's remote play survives")
    }

    @Test fun `unaligned shelf titles keep youtube label and entries`() {
        val out = merge(
            listOf(Local("a", day(0), 1)),
            listOf(shelf("Today", "a"), shelf("Heute", "f1")),
        )
        assertEquals(2, out.size)
        assertEquals("Heute", out[1].label)
        assertEquals(listOf("f1"), out[1].entries.map { it.remote?.id })
    }

    @Test fun `offline guest path — empty remote yields exactly the local days`() {
        val local = listOf(Local("a", day(0), 1), Local("b", day(3), 2))
        val merged = merge(local, emptyList())
        val plain = groupHistoryByDay(local, { it.at }, { it.ord }, now, Locale.ENGLISH)
        assertEquals(plain.map { it.label }, merged.map { it.label })
        assertEquals(plain.flatMap { it.entries }.map { it.id },
            merged.flatMap { s -> s.entries.mapNotNull { it.local?.id } })
    }
}
