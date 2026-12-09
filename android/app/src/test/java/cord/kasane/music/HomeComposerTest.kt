package cord.kasane.music

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.HistoryEntity
import cord.kasane.music.model.Track
import cord.kasane.music.ui.HomeComposer
import cord.kasane.music.ui.HomeSection
import org.junit.Assert.*
import org.junit.Test

/**
 * Contract of the online/offline split (docs/PRODUCT_SPEC.md, "Online and offline Home"). Online Home is YouTube Music's
 * feed untouched; Kasane's own recommender exists only offline. These tests exist so nobody re-adds a local stand-in
 * for a shelf the service did not send.
 */
class HomeComposerTest {
    private fun song(id: String) = CatalogItem(id, CatalogKind.SONG, "Song $id", "Artist $id")
    private fun album(id: String) = CatalogItem(id, CatalogKind.ALBUM, "Album $id", "Artist")
    private fun artist(id: String) = CatalogItem(id, CatalogKind.ARTIST, "Artist $id")
    private fun video(id: String) = CatalogItem(id, CatalogKind.VIDEO, "Video $id", "A")
    private fun play(id: String, at: Long) = HistoryEntity(trackId = id, title = "Song $id", artist = "Artist $id", playedAt = at)
    private fun build(remote: List<CatalogShelf>, history: List<HistoryEntity> = emptyList(), saved: List<Track> = emptyList(),
        offlineOnly: Boolean = false, signals: Map<String, cord.kasane.music.recommend.TrackSignal> = emptyMap()) =
        HomeComposer.build(remote, history, saved, offlineOnly, signals, now = 1_000_000L)

    @Test fun onlineHomeKeepsEveryShelfInServiceOrderWithAllItems() {
        val remote = listOf(
            CatalogShelf("Music videos for you", listOf(video("v1"), video("v2"), video("v3"))),
            CatalogShelf("Listen again", listOf("a", "b", "c").map(::song)),
            CatalogShelf("Song mixes", listOf("a", "e", "f", "g").map(::song)),
            CatalogShelf("Long shelf", (1..40).map { song("l$it") }),
            CatalogShelf("Albums for you", listOf(album("x"), album("y")), moreBrowseId = "FEmore"))
        val sections = build(remote)
        assertEquals(remote.map { it.title }, sections.map { it.title })
        val mixes = sections.filterIsInstance<HomeSection.SongRows>().single { it.title == "Song mixes" }
        assertEquals("a repeated song stays, as in the official feed", listOf("a", "e", "f", "g"), mixes.tracks.map { it.id })
        assertEquals("shelves are never truncated", 40, sections.filterIsInstance<HomeSection.SongRows>().single { it.title == "Long shelf" }.tracks.size)
        assertEquals("FEmore", (sections.last() as HomeSection.Collections).more)
    }

    @Test fun anAbsentShelfIsNeverFabricatedFromLocalOrCloudHistory() {
        val remote = listOf(CatalogShelf("Song mixes", (1..5).map { song("m$it") }))
        val history = (1..6).map { play("h$it", it.toLong()) }
        val saved = (1..4).map { Track("s$it", "Saved $it", "A") }
        val sections = build(remote, history, saved)
        assertEquals(listOf("Song mixes"), sections.map { it.title })
        assertTrue(sections.none { it.title.equals("Listen again", true) || it.title.equals("Quick picks", true) || it.title.contains("Recently played") })
    }

    @Test fun onlineHomeWithoutAnyRemoteShelvesIsEmptyNotLocal() {
        val sections = build(emptyList(), (1..6).map { play("h$it", it.toLong()) }, (1..4).map { Track("s$it", "Saved $it", "A") })
        assertTrue(sections.isEmpty())
    }

    @Test fun moodChipShowsOnlyThatMoodsRemoteFeed() {
        val sections = build(listOf(CatalogShelf("Energize", listOf("a", "b", "c").map(::song)), CatalogShelf("Albums", listOf("m", "n").map(::album))))
        assertEquals(listOf("Energize", "Albums"), sections.map { it.title })
    }

    @Test fun shelfKindsChooseOnlyThePresentation() {
        val sections = build(listOf(
            CatalogShelf("Mixed", listOf(song("a"), song("b"), album("m"), album("n"), song("c"))),
            CatalogShelf("Artists", listOf(artist("p"), artist("q"))),
            CatalogShelf("Tiny album shelf", listOf(album("z"))),
            CatalogShelf("Videos", listOf(video("v1"), video("v2")))))
        assertEquals(listOf(HomeSection.Mixed::class, HomeSection.Artists::class, HomeSection.Collections::class, HomeSection.Videos::class), sections.map { it::class })
        assertEquals("a one-item shelf is still the service's shelf", 1, (sections[2] as HomeSection.Collections).items.size)
    }

    @Test fun aServiceGridShelfIsDrawnAsAGridWithItsContentUntouched() {
        val items = (1..24).map { song("g$it") } + album("m")
        val sections = build(listOf(CatalogShelf("Speed dial", items, grid = true), CatalogShelf("Song mixes", (1..5).map { song("m$it") })))
        val grid = sections.first() as HomeSection.Grid
        assertEquals(items, grid.items)
        assertEquals(listOf("Speed dial", "Song mixes"), sections.map { it.title })
    }

    @Test fun emptyShelvesAreSkippedButNothingElseIs() {
        assertEquals(listOf("Full"), build(listOf(CatalogShelf("Empty", emptyList()), CatalogShelf("Full", listOf("a").map(::song)))).map { it.title })
    }

    @Test fun offlineOnlyIgnoresTheServiceAndUsesLocalMusic() {
        val remote = listOf(CatalogShelf("Listen again", listOf("a", "b", "c").map(::song)))
        val saved = listOf(Track("s", "Saved", "A"))
        val sections = build(remote, listOf(play("h", 1), play("i", 2), play("j", 3)), saved, offlineOnly = true)
        assertTrue(sections.first() is HomeSection.SavedOffline)
        assertTrue(sections.none { it.key.startsWith("remote:") })
    }

    @Test fun offlineRecommenderShelvesComeFromSavedMusicAndSignals() {
        val saved = (1..10).map { Track("s$it", "Song $it", "Artist ${it % 3}", durationSeconds = 200.0) }
        val signals = saved.associate { it.id to cord.kasane.music.recommend.TrackSignal(it.id, plays = 12 - it.id.drop(1).toInt(), lastPlayedAt = 1_000L * it.id.drop(1).toInt()) }
        val sections = build(emptyList(), saved = saved, offlineOnly = true, signals = signals)
        val titles = sections.map { it.title }
        assertTrue("$titles", "Heavy rotation" in titles && "Your offline mix" in titles)
        val offlineIds = saved.map { it.id }.toSet()
        sections.filterIsInstance<HomeSection.SongRows>().flatMap { it.tracks }.forEach { assertTrue("${it.id} is not local music", it.id in offlineIds) }
    }
}

class SearchHistoryPolicyTest {
    @Test fun recentSearchesAreNewestFirstDeduplicatedAndBounded() {
        val p = cord.kasane.music.settings.SearchHistoryPolicy
        var list = emptyList<String>()
        (1..10).forEach { list = p.add(list, "query $it") }
        assertEquals(p.LIMIT, list.size); assertEquals("query 10", list.first())
        list = p.add(list, "QUERY 5")
        assertEquals("QUERY 5", list.first()); assertEquals(1, list.count { it.equals("query 5", true) })
        assertEquals(list, p.add(list, "   ")); assertFalse(p.add(list, "a\nb").first().contains('\n'))
    }
}
