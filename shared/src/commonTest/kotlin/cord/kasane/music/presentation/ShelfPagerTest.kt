package cord.kasane.music.presentation

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogPage
import cord.kasane.music.model.CatalogShelf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShelfPagerTest {
    private fun shelf(n: String) = CatalogShelf(n, listOf(CatalogItem(n, CatalogKind.SONG, n)))
    private fun page(vararg titles: String, next: String? = null) = CatalogPage("", "", null, titles.map(::shelf), continuation = next)

    @Test fun startsFromTheFirstPageAndItsToken() {
        val p = ShelfPager({ error("not called") })
        p.reset(page("a", "b", next = "t1"))
        assertEquals(listOf("a", "b"), p.state.value.shelves.map { it.title }); assertEquals("t1", p.state.value.next)
    }

    @Test fun loadMoreAppendsAndFollowsTheNextToken() = runTest {
        val calls = mutableListOf<String>()
        val p = ShelfPager({ t -> calls += t; if (t == "t1") page("c", next = "t2") else page("d") })
        p.reset(page("a", next = "t1"))
        p.loadMore(); p.loadMore()
        assertEquals(listOf("t1", "t2"), calls)
        assertEquals(listOf("a", "c", "d"), p.state.value.shelves.map { it.title }); assertNull(p.state.value.next)
        p.loadMore()
        assertEquals(2, calls.size, "no token, no request")
    }

    @Test fun aShortFirstPageIsPrefetchedAndALongOneIsNot() = runTest {
        var calls = 0
        val short = ShelfPager({ calls++; page("x") })
        short.reset(page("a", "b", "c", "d", "e", next = "t1")); short.prefetchIfShort()
        assertEquals(1, calls)
        val long = ShelfPager({ calls++; page("x") })
        long.reset(page("a", "b", "c", "d", "e", "f", next = "t1")); long.prefetchIfShort()
        assertEquals(1, calls)
    }

    @Test fun aRepeatedTokenNeverLoopsAndEmptyPagesEndPaging() = runTest {
        var calls = 0
        val loop = ShelfPager({ calls++; page("x", next = "t1") })
        loop.reset(page("a", next = "t1")); loop.loadMore(); loop.loadMore(); loop.loadMore()
        assertEquals(1, calls); assertNull(loop.state.value.next)
        val empty = ShelfPager({ CatalogPage("", "", null, emptyList(), continuation = "t9") })
        empty.reset(page("a", next = "t8")); empty.loadMore()
        assertNull(empty.state.value.next)
    }

    @Test fun pagingStopsAfterTheBound() = runTest {
        var calls = 0
        val p = ShelfPager({ calls++; page("p$calls", next = "t${calls + 1}") }, maxPages = 3)
        p.reset(page("a", next = "t1"))
        repeat(8) { p.loadMore() }
        assertEquals(3, calls)
    }

    @Test fun aFailureStopsPagingInsteadOfRetryingForever() = runTest {
        var calls = 0
        val p = ShelfPager({ calls++; error("offline") })
        p.reset(page("a", next = "t1"))
        p.loadMore(); p.loadMore()
        assertEquals(1, calls); assertNull(p.state.value.next); assertTrue(p.state.value.failed); assertFalse(p.state.value.loadingMore)
    }

    @Test fun cancellationIsNeverSwallowed() = runTest {
        val gate = CompletableDeferred<Unit>()
        val p = ShelfPager({ gate.await(); page("x") })
        p.reset(page("a", next = "t1"))
        val job = async { p.loadMore() }
        testScheduler.runCurrent()
        assertTrue(p.state.value.loadingMore)
        job.cancel()
        testScheduler.runCurrent()
        assertTrue(job.isCancelled); assertFalse(p.state.value.loadingMore)
    }

    @Test fun onlyOneRequestRunsAtATime() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val p = ShelfPager({ calls++; gate.await(); page("x") })
        p.reset(page("a", next = "t1"))
        val a = async { p.loadMore() }; val b = async { p.loadMore() }
        testScheduler.runCurrent()
        gate.complete(Unit); a.await(); b.await()
        assertEquals(1, calls)
    }

    @Test fun resetClearsEverythingForANewFeed() = runTest {
        val p = ShelfPager({ page("x") })
        p.reset(page("a", next = "t1")); p.loadMore()
        p.reset(page("z", next = "t1"))
        assertEquals(listOf("z"), p.state.value.shelves.map { it.title }); assertEquals("t1", p.state.value.next)
        p.loadMore()
        assertEquals(listOf("z", "x"), p.state.value.shelves.map { it.title })
    }

    @Test fun resetFromCachedShelvesKeepsItsTokenUsable() = runTest {
        val p = ShelfPager({ page("more") })
        p.reset(listOf(shelf("cached")), "t1"); p.prefetchIfShort()
        assertEquals(listOf("cached", "more"), p.state.value.shelves.map { it.title })
    }
}
