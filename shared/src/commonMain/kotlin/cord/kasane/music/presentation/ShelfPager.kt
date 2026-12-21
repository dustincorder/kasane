package cord.kasane.music.presentation

import cord.kasane.music.model.CatalogPage
import cord.kasane.music.model.CatalogShelf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex

data class PagerState(
    val shelves: List<CatalogShelf> = emptyList(),
    /** Continuation token of the next page, or null when there is none (or paging stopped). */
    val next: String? = null,
    val loadingMore: Boolean = false,
    /** Paging stopped because a request failed; the shelves loaded so far stay. */
    val failed: Boolean = false,
)

/**
 * Continuation paging for a shelf feed (Home, a mood feed). One rule for both clients: a token is requested once, at most
 * [maxPages] pages follow the first, an empty page or a repeated token ends paging, a failure stops it, and only one request
 * runs at a time. A short first page is topped up with one prefetch so the feed feels full on arrival.
 */
class ShelfPager(
    private val fetch: suspend (continuation: String) -> CatalogPage,
    private val maxPages: Int = 10,
    private val prefetchBelow: Int = 5,
) {
    private val mutable = MutableStateFlow(PagerState())
    val state: StateFlow<PagerState> = mutable.asStateFlow()
    private val seen = mutableSetOf<String>()
    private var pages = 0
    private val gate = Mutex()

    fun reset(first: CatalogPage?) = reset(first?.shelves.orEmpty(), first?.continuation)

    fun reset(shelves: List<CatalogShelf>, next: String?) {
        seen.clear(); pages = 0
        mutable.value = PagerState(shelves, next)
    }

    suspend fun prefetchIfShort() {
        val s = mutable.value
        if (s.shelves.size <= prefetchBelow && s.next != null) loadMore()
    }

    suspend fun loadMore() {
        if (!gate.tryLock()) return
        try {
            val token = mutable.value.next ?: return
            if (pages >= maxPages || !seen.add(token)) { mutable.value = mutable.value.copy(next = null); return }
            mutable.value = mutable.value.copy(loadingMore = true)
            try {
                val more = fetch(token)
                pages++
                mutable.value = mutable.value.let {
                    it.copy(shelves = it.shelves + more.shelves, next = more.continuation?.takeIf { t -> t !in seen && more.shelves.isNotEmpty() })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.value = mutable.value.copy(next = null, failed = true)
            } finally {
                mutable.value = mutable.value.copy(loadingMore = false)
            }
        } finally { gate.unlock() }
    }
}
