package cord.kasane.music.home

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Contract of the online/offline split (docs/PRODUCT_SPEC.md, "Online and offline Home"). Online Home is YouTube Music's
 * feed untouched; Kasane's own recommender exists only offline. One composer serves Android and Desktop.
 */
class HomeComposerTest {
    private fun song(id: String) = CatalogItem(id, CatalogKind.SONG, "Song $id", "Artist $id")
    private fun album(id: String) = CatalogItem(id, CatalogKind.ALBUM, "Album $id", "Artist")
    private fun artist(id: String) = CatalogItem(id, CatalogKind.ARTIST, "Artist $id")
    private fun video(id: String) = CatalogItem(id, CatalogKind.VIDEO, "Video $id", "A")
    private fun track(id: String) = Track(id, "Saved $id", "A")
    private fun shelf(title: String, items: List<CatalogItem>, more: String? = null) = CatalogShelf(title, items, moreBrowseId = more)

    @Test fun onlineHomeKeepsEveryShelfInServiceOrderWithAllItems() {
        val remote = listOf(
            shelf("Music videos for you", listOf(video("v1"), video("v2"), video("v3"))),
            shelf("Listen again", listOf("a", "b", "c").map(::song)),
            shelf("Song mixes", listOf("a", "e", "f", "g").map(::song)),
            shelf("Long shelf", (1..40).map { song("l$it") }),
            shelf("Albums for you", listOf(album("x"), album("y")), more = "FEmore"))
        val sections = HomeComposer.build(remote)
        assertEquals(remote.map { it.title }, sections.map { it.title })
        assertEquals(listOf("a", "e", "f", "g"), sections.filterIsInstance<HomeSection.SongRows>().single { it.title == "Song mixes" }.tracks.map { it.id })
        assertEquals(40, sections.filterIsInstance<HomeSection.SongRows>().single { it.title == "Long shelf" }.tracks.size)
        assertEquals("FEmore", (sections.last() as HomeSection.Collections).more)
    }

    @Test fun anAbsentShelfIsNeverFabricatedFromLocalData() {
        val sections = HomeComposer.build(listOf(shelf("Song mixes", (1..5).map { song("m$it") })), saved = (1..4).map { track("s$it") })
        assertEquals(listOf("Song mixes"), sections.map { it.title })
        assertTrue(sections.none { it.title.equals("Listen again", true) || it.title.equals("Quick picks", true) || it is HomeSection.OfflineMusic })
    }

    @Test fun onlineHomeWithoutRemoteShelvesIsEmptyNotLocal() {
        assertTrue(HomeComposer.build(emptyList(), saved = (1..4).map { track("s$it") }).isEmpty())
    }

    @Test fun shelfKindsChooseOnlyThePresentation() {
        val sections = HomeComposer.build(listOf(
            shelf("Mixed", listOf(song("a"), song("b"), album("m"), album("n"), song("c"))),
            shelf("Artists", listOf(artist("p"), artist("q"))),
            shelf("Tiny album shelf", listOf(album("z"))),
            shelf("Videos", listOf(video("v1"), video("v2")))))
        assertEquals(listOf(HomeSection.Mixed::class, HomeSection.Artists::class, HomeSection.Collections::class, HomeSection.Videos::class), sections.map { it::class })
        assertEquals(1, (sections[2] as HomeSection.Collections).items.size)
    }

    @Test fun aShelfThatIsMostlySongsButNotOnlySongsKeepsItsOtherItems() {
        val items = (1..9).map { song("s$it") } + album("x")
        val section = HomeComposer.build(listOf(shelf("Mostly songs", items))).single()
        assertIs<HomeSection.Mixed>(section)
        assertEquals(items, section.items)
    }

    @Test fun songsAndVideosTogetherStayOneRowShelfWithEveryItem() {
        val items = listOf(song("a"), song("b"), song("c"), video("v1"))
        val section = HomeComposer.build(listOf(shelf("Songs and videos", items))).single()
        assertIs<HomeSection.SongRows>(section)
        assertEquals(listOf("a", "b", "c", "v1"), section.tracks.map { it.id })
    }

    @Test fun aServiceGridShelfIsDrawnAsAGridWithItsContentUntouched() {
        val items = (1..24).map { song("g$it") } + album("m")
        val sections = HomeComposer.build(listOf(CatalogShelf("Speed dial", items, grid = true), shelf("Song mixes", (1..5).map { song("m$it") })))
        assertEquals(items, assertIs<HomeSection.Grid>(sections.first()).items)
        assertEquals(listOf("Speed dial", "Song mixes"), sections.map { it.title })
    }

    @Test fun emptyShelvesAreSkippedButNothingElseIs() {
        assertEquals(listOf("Full"), HomeComposer.build(listOf(shelf("Empty", emptyList()), shelf("Full", listOf(song("a"))))).map { it.title })
    }

    @Test fun offlineOnlyIgnoresTheServiceAndBuildsOneDeduplicatedPlaylist() {
        val remote = listOf(shelf("Listen again", listOf("a", "b", "c").map(::song)))
        val saved = listOf(track("s"), track("s"), track("l"))
        val sections = HomeComposer.build(remote, saved, offlineOnly = true)
        assertEquals(listOf("s", "l"), assertIs<HomeSection.OfflineMusic>(sections.single()).tracks.map { it.id })
        assertTrue(sections.none { it.key.startsWith("remote:") })
    }

    @Test fun offlineOnlyKeepsASingleSavedTrackAndEmptyWhenNothingIsSaved() {
        assertIs<HomeSection.OfflineMusic>(HomeComposer.build(emptyList(), listOf(track("s1")), offlineOnly = true).single())
        assertTrue(HomeComposer.build(listOf(shelf("Listen again", listOf(song("a")))), emptyList(), offlineOnly = true).isEmpty())
    }
}
