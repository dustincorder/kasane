package cord.kasane.music

import cord.kasane.music.data.PlayStat
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.HistoryEntity
import cord.kasane.music.model.Track
import cord.kasane.music.ui.HomeComposer
import cord.kasane.music.ui.HomeSection
import org.junit.Assert.*
import org.junit.Test

class HomeComposerTest {
    private fun song(id: String) = CatalogItem(id, CatalogKind.SONG, "Song $id", "Artist $id")
    private fun album(id: String) = CatalogItem(id, CatalogKind.ALBUM, "Album $id", "Artist")
    private fun artist(id: String) = CatalogItem(id, CatalogKind.ARTIST, "Artist $id")
    private fun stat(id: String, plays: Int, artist: String = "Artist $id") = PlayStat(id, "Song $id", artist, null, null, plays, plays.toLong())
    private fun play(id: String, at: Long) = HistoryEntity(trackId = id, title = "Song $id", artist = "Artist $id", playedAt = at)
    private fun songIds(sections: List<HomeSection>) = sections.flatMap { s ->
        when (s) {
            is HomeSection.QuickPicks -> s.tracks.map { it.id }; is HomeSection.SongRows -> s.tracks.map { it.id }
            is HomeSection.RecentTracks -> s.tracks.map { it.id }; is HomeSection.SavedOffline -> s.tracks.map { it.id }
            else -> emptyList()
        }
    }

    @Test fun remoteShelvesKeepTheirSongsLikeTheOfficialClientDoes() {
        // The official feed repeats a song across shelves; hiding it would gut "Song mixes" below its minimum.
        val remote = listOf(CatalogShelf("Listen again", listOf("a", "b", "c", "d").map(::song)),
            CatalogShelf("Song mixes", listOf("a", "e", "f", "g").map(::song)))
        val sections = HomeComposer.build(remote, emptyList(), emptyList(), emptyList(), offlineOnly = false)
        val mixes = sections.filterIsInstance<HomeSection.SongRows>().single { it.title == "Song mixes" }
        assertEquals(listOf("a", "e", "f", "g"), mixes.tracks.map { it.id })
    }

    @Test fun deviceHabitsNeverMixIntoARemoteLeadShelf() {
        val remote = listOf(CatalogShelf("Quick picks", listOf("a", "b", "c").map(::song)))
        val top = listOf(stat("t1", 6), stat("t2", 4))
        val picks = HomeComposer.build(remote, top, emptyList(), emptyList(), false).first() as HomeSection.QuickPicks
        assertEquals(listOf("a", "b", "c"), picks.tracks.map { it.id })
        val many = HomeComposer.build(listOf(CatalogShelf("Quick picks", (1..30).map { song("s$it") })), emptyList(), emptyList(), emptyList(), false).first() as HomeSection.QuickPicks
        assertEquals(HomeComposer.PAGE_SIZE, many.tracks.size)
    }

    @Test fun accountHistoryLeadsHomeAsListenAgainAndReplacesLocalRecents() {
        val cloud = CatalogShelf("Listen again", listOf("h1", "h2", "h3", "h4").map(::song))
        val remote = listOf(CatalogShelf("Song mixes", (1..5).map { song("m$it") }))
        val history = (1..4).map { play("local$it", it.toLong()) }
        val sections = HomeComposer.build(remote, listOf(stat("t1", 6), stat("t2", 5)), history, emptyList(), false, listenAgain = cloud)
        val grid = sections.first() as HomeSection.QuickPicks
        assertEquals("Listen again", grid.title)
        assertEquals(listOf("h1", "h2", "h3", "h4"), grid.tracks.map { it.id })
        assertTrue("local recents must not shadow account history", sections.none { it is HomeSection.RecentTracks })
    }

    @Test fun aRemoteListenAgainShelfWinsOverTheHistoryDerivedOne() {
        val cloud = CatalogShelf("Listen again", listOf("h1", "h2", "h3").map(::song))
        val remote = listOf(CatalogShelf("Listen again", listOf("r1", "r2", "r3").map(::song)))
        val grid = HomeComposer.build(remote, emptyList(), emptyList(), emptyList(), false, listenAgain = cloud).first() as HomeSection.QuickPicks
        assertEquals(listOf("r1", "r2", "r3"), grid.tracks.map { it.id })
    }

    @Test fun withoutRemoteDataQuickPicksComeFromThisDevice() {
        val top = (1..4).map { stat("t$it", 10 - it) }
        val picks = HomeComposer.build(emptyList(), top, emptyList(), emptyList(), false).first() as HomeSection.QuickPicks
        assertEquals(4, picks.tracks.size)
        assertTrue(HomeComposer.build(emptyList(), top.take(2), emptyList(), emptyList(), false).none { it is HomeSection.QuickPicks })
    }

    @Test fun emptyHistoryFallsBackToTheYoutubeMusicFeedOnly() {
        val remote = listOf(CatalogShelf("Quick picks", listOf("a", "b", "c").map(::song)),
            CatalogShelf("Albums for you", listOf("m", "n").map(::album), moreBrowseId = "FEmore"), CatalogShelf("Artists", listOf("p", "q").map(::artist)))
        val sections = HomeComposer.build(remote, emptyList(), emptyList(), emptyList(), false)
        assertEquals(listOf(HomeSection.QuickPicks::class, HomeSection.Collections::class, HomeSection.Artists::class), sections.map { it::class })
        assertEquals("FEmore", (sections[1] as HomeSection.Collections).more)
        assertTrue(HomeComposer.build(emptyList(), emptyList(), emptyList(), emptyList(), false).isEmpty())
    }

    @Test fun moodFilteredHomeShowsOnlyTheRemoteFeedForThatMood() {
        val remote = listOf(CatalogShelf("Energize", listOf("a", "b", "c").map(::song)), CatalogShelf("Albums", listOf("m", "n").map(::album)))
        val sections = HomeComposer.build(remote, listOf(stat("x", 9), stat("y", 8)), listOf(play("h", 1), play("i", 2), play("j", 3)), listOf(Track("s", "Saved", "A")), false, local = false)
        assertTrue(sections.none { it is HomeSection.RecentTracks || it is HomeSection.RadioSeeds || it is HomeSection.SavedOffline })
        assertEquals(listOf("a", "b", "c"), (sections.first() as HomeSection.QuickPicks).tracks.map { it.id })
    }

    @Test fun offlineOnlyShowsLocalMusicAndNoRemoteShelves() {
        val remote = listOf(CatalogShelf("Quick picks", listOf("a", "b", "c").map(::song)))
        val sections = HomeComposer.build(remote, emptyList(), listOf(play("h", 1), play("i", 2), play("j", 3)), listOf(Track("s", "Saved", "A")), offlineOnly = true)
        assertTrue(sections.first() is HomeSection.SavedOffline)
        assertTrue(sections.none { it is HomeSection.SongRows || it is HomeSection.Collections || it is HomeSection.RadioSeeds })
    }

    @Test fun radioSeedsUseDistinctArtistsAndSmallShelvesAreDropped() {
        val top = listOf(stat("a", 9, "Same"), stat("b", 8, "Same"), stat("c", 7, "Other"), stat("d", 6, "Third"))
        val sections = HomeComposer.build(listOf(CatalogShelf("Tiny", listOf(album("z")))), top, emptyList(), emptyList(), false)
        val radio = sections.filterIsInstance<HomeSection.RadioSeeds>().single()
        assertEquals(radio.seeds.size, radio.seeds.map { it.artist }.toSet().size)
        assertTrue(sections.none { it.title == "Tiny" })
    }

    @Test fun videosKeepTheirOwnSectionAndUntitledShelvesAreSkipped() {
        val videos = listOf("v1", "v2", "v3").map { CatalogItem(it, CatalogKind.VIDEO, "Video $it") }
        val sections = HomeComposer.build(listOf(CatalogShelf("Music videos", videos), CatalogShelf("", listOf("m", "n").map(::album))),
            emptyList(), emptyList(), emptyList(), false)
        assertEquals(1, sections.size); assertTrue(sections.single() is HomeSection.Videos)
    }
}

class HomeOrderingTest {
    private fun song(id: String) = CatalogItem(id, CatalogKind.SONG, "Song $id", "A")
    private fun album(id: String) = CatalogItem(id, CatalogKind.ALBUM, "Album $id", "A")
    private fun video(id: String) = CatalogItem(id, CatalogKind.VIDEO, "Video $id", "A")

    @Test fun youtubeMusicsOrderIsPreservedAndLocalSectionsDoNotBuryIt() {
        val remote = listOf(
            CatalogShelf("Listen again", listOf(song("a"), song("b"), album("m"), album("n"), song("c"))),
            CatalogShelf("Quick picks", listOf("q1", "q2", "q3").map(::song)),
            CatalogShelf("Albums for you", listOf(album("x"), album("y"))),
            CatalogShelf("Music videos for you", listOf(video("v1"), video("v2"))))
        val history = (1..4).map { HistoryEntity(trackId = "h$it", title = "H$it", artist = "X", playedAt = it.toLong()) }
        val titles = HomeComposer.build(remote, emptyList(), history, emptyList(), false).map { it.title }
        assertEquals(listOf("Listen again", "Quick picks", "Recently played", "Albums for you", "Music videos for you"), titles)
    }

    @Test fun theFeedsLeadShelfBecomesTheCoverGridEvenWithMixedKinds() {
        // "Listen again" mixes songs and collections; YouTube Music draws its own lead block as square
        // covers, and so does Home — the albums keep their place in the grid.
        val shelf = CatalogShelf("Listen again", listOf(song("a"), song("b"), album("m"), album("n"), song("c")))
        val sections = HomeComposer.build(listOf(shelf), emptyList(), emptyList(), emptyList(), false)
        val grid = sections.single() as HomeSection.QuickPicks
        assertEquals(5, grid.items.size)
    }

    @Test fun aDeepAllSongShelfStaysDenseRowsNotTheGrid() {
        // Regression: the first all-song shelf used to steal the grid layout wherever it sat in the feed,
        // which drew "Song mixes" as covers and "Listen again" as rows — the wrong way round.
        val remote = listOf(
            CatalogShelf("Listen again", listOf(song("a"), song("b"), album("m"), song("c"))),
            CatalogShelf("Song mixes", (1..10).map { song("m$it") }))
        val sections = HomeComposer.build(remote, emptyList(), emptyList(), emptyList(), false)
        assertTrue(sections[0] is HomeSection.QuickPicks)
        assertTrue(sections[1] is HomeSection.SongRows)
        assertEquals("Song mixes", sections[1].title)
    }

    @Test fun aMixedShelfDeeperInTheFeedKeepsEachItemsOwnShape() {
        val lead = CatalogShelf("Quick picks", listOf(song("a"), song("b"), song("c")))
        val deep = CatalogShelf("Picked for you", listOf(song("d"), song("e"), album("m"), album("n"), song("f")))
        val sections = HomeComposer.build(listOf(lead, deep), emptyList(), emptyList(), emptyList(), false)
        val mixed = sections.last() as HomeSection.Mixed
        assertEquals(5, mixed.items.size)
    }

    @Test fun listenAgainLeadsTheFeedEvenWhenDeeperShelvesPrecedeIt() {
        // YouTube sometimes opens the feed with "Music videos for you"; Home's spec puts
        // the history shelf first anyway.
        val remote = listOf(
            CatalogShelf("Music videos for you", listOf(video("v1"), video("v2"), video("v3"), video("v4"))),
            CatalogShelf("Listen again", listOf(song("s1"), album("al1"), song("s2"))),
            CatalogShelf("Song mixes", (1..5).map { song("m$it") }))
        val titles = HomeComposer.build(remote, emptyList(), emptyList(), emptyList(), false).map { it.title }
        assertEquals("Listen again", titles.first())
    }

    @Test fun switchingMoodNeverReusesTheMainFeed() {
        val main = listOf(CatalogShelf("Quick picks", listOf("a", "b", "c").map(::song)))
        val mood = listOf(CatalogShelf("Energize", listOf("e1", "e2", "e3").map(::song)))
        val stats = listOf(PlayStat("t1", "T", "Ar", null, null, 9, 1), PlayStat("t2", "T2", "Ar2", null, null, 8, 1), PlayStat("t3", "T3", "Ar3", null, null, 7, 1))
        val moodSections = HomeComposer.build(mood, stats, emptyList(), emptyList(), false, local = false)
        val ids = moodSections.flatMap { (it as? HomeSection.QuickPicks)?.tracks.orEmpty() }.map { it.id }
        assertEquals(listOf("e1", "e2", "e3"), ids)
        assertTrue(ids.none { it in setOf("a", "b", "c", "t1") })
        assertEquals(listOf("a", "b", "c"), (HomeComposer.build(main, stats, emptyList(), emptyList(), false).first() as HomeSection.QuickPicks).tracks.map { it.id })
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
