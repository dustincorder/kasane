package cord.kasane.desktop.ui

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
 * feed untouched; Kasane's own recommender exists only offline. These tests exist so nobody re-adds a local stand-in for a
 * shelf the service did not send.
 */
class HomeComposerTest {
    private fun song(id: String) = CatalogItem(id, CatalogKind.SONG, "S$id", "Artist")
    private fun album(id: String) = CatalogItem(id, CatalogKind.ALBUM, "A$id", "Artist")
    private fun track(id: String, artist: String = "Artist") = Track(id, "S$id", artist)
    private fun shelf(title: String, items: List<CatalogItem>) = CatalogShelf(title, items)
    private fun sig(id: String, plays: Int = 0, skips: Int = 0, last: Long = 0, added: Long = 0, liked: Boolean = false) =
        id to cord.kasane.music.recommend.TrackSignal(id, plays, skips, last, added, liked)

    @Test fun onlineHomeKeepsEveryShelfInServiceOrderWithAllItems() {
        val remote = listOf(
            shelf("Music videos for you", (1..3).map { CatalogItem("v$it", CatalogKind.VIDEO, "V$it", "A") }),
            shelf("Listen again", listOf("a", "b", "c").map(::song)),
            shelf("Song mixes", listOf("a", "e", "f", "g").map(::song)),
            shelf("Long shelf", (1..40).map { song("l$it") }),
            shelf("Albums for you", listOf(album("x"), album("y"))))
        val sections = HomeComposer.build(remote)
        assertEquals(remote.map { it.title }, sections.map { it.title })
        assertEquals(listOf("a", "e", "f", "g"), sections.filterIsInstance<DesktopHomeSection.TrackRows>().single { it.title == "Song mixes" }.tracks.map { it.id })
        assertEquals(40, sections.filterIsInstance<DesktopHomeSection.TrackRows>().single { it.title == "Long shelf" }.tracks.size)
    }

    @Test fun anAbsentShelfIsNeverFabricatedFromLocalData() {
        // Local history, habits and saved music exist, but online Home takes none of them as input.
        val sections = HomeComposer.build(listOf(shelf("Song mixes", (1..5).map { song("m$it") })), saved = (1..4).map { track("s$it") })
        assertEquals(listOf("Song mixes"), sections.map { it.title })
        assertTrue(sections.none { it.title.equals("Listen again", true) || it.title.equals("Quick picks", true) || it is DesktopHomeSection.SavedOffline })
    }

    @Test fun onlineHomeWithoutRemoteShelvesIsEmptyNotLocal() {
        assertTrue(HomeComposer.build(emptyList(), saved = (1..4).map { track("s$it") }).isEmpty())
    }

    @Test fun mixedShelvesStayCardsAndSongShelvesStayRows() {
        val sections = HomeComposer.build(listOf(
            shelf("Mixed", listOf(song("a"), song("b"), album("m"), album("n"))),
            shelf("Songs", (1..3).map { song("s$it") }),
            shelf("One album", listOf(album("z")))))
        assertEquals(listOf(DesktopHomeSection.Cards::class, DesktopHomeSection.TrackRows::class, DesktopHomeSection.Cards::class), sections.map { it::class })
        assertEquals(4, (sections[0] as DesktopHomeSection.Cards).items.size)
    }

    @Test fun aServiceGridShelfIsDrawnAsAGridWithItsContentUntouched() {
        val items = (1..24).map { song("g$it") } + album("m")
        val sections = HomeComposer.build(listOf(CatalogShelf("Speed dial", items, grid = true), shelf("Song mixes", (1..5).map { song("m$it") })))
        assertEquals(items, assertIs<DesktopHomeSection.Grid>(sections.first()).items)
    }

    @Test fun emptyShelvesAreSkippedButNothingElseIs() {
        assertEquals(listOf("Full"), HomeComposer.build(listOf(shelf("Empty", emptyList()), shelf("Full", listOf(song("a"))))).map { it.title })
    }

    @Test fun offlineOnlyIgnoresTheServiceAndShowsSavedMusic() {
        val sections = HomeComposer.build(listOf(shelf("Picks", (1..5).map { song("p$it") })), saved = (1..5).map { track("s$it") }, offlineOnly = true)
        assertEquals(listOf("saved"), sections.map { it.key })
        assertIs<DesktopHomeSection.SavedOffline>(sections.single())
    }

    @Test fun offlineOnlyKeepsASingleSavedTrack() {
        assertIs<DesktopHomeSection.SavedOffline>(HomeComposer.build(emptyList(), saved = listOf(track("s1")), offlineOnly = true).single())
    }

    @Test fun offlineHomeDeduplicatesTracksAndReturnsEmptyWhenNone() {
        val dup = listOf(track("s1"), track("s1"), track("s2"))
        val single = assertIs<DesktopHomeSection.SavedOffline>(HomeComposer.build(emptyList(), saved = dup, offlineOnly = true).single())
        assertEquals(listOf("s1", "s2"), single.tracks.map { it.id })
        assertTrue(HomeComposer.build(emptyList(), saved = emptyList(), offlineOnly = true).isEmpty())
    }
}
