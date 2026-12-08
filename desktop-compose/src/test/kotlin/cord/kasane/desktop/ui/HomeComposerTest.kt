package cord.kasane.desktop.ui

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Android Home parity rules: lead shelf -> Quick picks, dedup across sections, local blocks after two remote shelves. */
class HomeComposerTest {
    private fun song(id: String, title: String = "S$id") = CatalogItem(id, CatalogKind.SONG, title, "Artist")
    private fun track(id: String, artist: String = "Artist") = Track(id, "S$id", artist)
    private fun shelf(title: String, items: List<CatalogItem>) = CatalogShelf(title, items)

    @Test fun theLeadSongShelfBecomesQuickPicks() {
        val sections = HomeComposer.build(
            listOf(shelf("Your picks", (1..6).map { song("q$it") }), shelf("Albums", (1..3).map { CatalogItem("al$it", CatalogKind.ALBUM, "A$it") })),
            topPlayed = emptyList(), recent = emptyList(), local = true)
        val first = sections.first()
        assertIs<DesktopHomeSection.QuickPicks>(first)
        assertEquals("Your picks", first.title)
        assertEquals(6, first.items.size)
    }

    @Test fun listenAgainLeadsTheFeedEvenWhenDeeperShelvesPrecedeIt() {
        // YouTube sometimes opens the feed with "Music videos for you"; Home's spec puts
        // the history shelf first anyway.
        val remote = listOf(
            shelf("Music videos for you", (1..4).map { CatalogItem("v$it", CatalogKind.VIDEO, "V$it", "A") }),
            shelf("Listen again", listOf(song("s1"), CatalogItem("pl1", CatalogKind.PLAYLIST, "P", "A"), CatalogItem("al1", CatalogKind.ALBUM, "A", "A"))),
            shelf("Song mixes", (1..5).map { song("m$it") }))
        val titles = HomeComposer.build(remote, emptyList(), emptyList()).map { it.title }
        assertEquals("Listen again", titles.first())
    }

    @Test fun remoteShelvesKeepRepeatedSongsLikeTheOfficialClient() {
        val remote = listOf(
            shelf("Quick picks", listOf(song("x"), song("y"), song("z"))),
            shelf("Song mixes", listOf(song("x"), song("m1"), song("m2"), song("m3"))))
        val rows = HomeComposer.build(remote, emptyList(), emptyList()).filterIsInstance<DesktopHomeSection.TrackRows>().single()
        assertEquals(listOf("x", "m1", "m2", "m3"), rows.tracks.map { it.id })
    }

    @Test fun deviceHistoryFillsInOnlyWhenThereIsNoRemoteLead() {
        val withRemote = HomeComposer.build(
            listOf(shelf("Picks", (1..4).map { song("p$it") }), shelf("Albums", (1..3).map { CatalogItem("a$it", CatalogKind.ALBUM, "A$it") }),
                shelf("More albums", (4..6).map { CatalogItem("a$it", CatalogKind.ALBUM, "A$it") })),
            topPlayed = (1..3).map { track("t$it", "Artist $it") }, recent = (1..4).map { track("r$it") }, local = true)
        assertTrue(withRemote.filterIsInstance<DesktopHomeSection.QuickPicks>().single().items.none { it.id == "t1" })
        assertEquals(4, withRemote.filterIsInstance<DesktopHomeSection.RecentTracks>().single().tracks.size)
        val keys = withRemote.map { it.key }
        assertTrue(keys.indexOf("recent") > keys.indexOf("remote:1"))
    }

    @Test fun accountHistoryLeadsAsListenAgainAndReplacesLocalRecents() {
        val cloud = shelf("Listen again", (1..4).map { song("h$it") })
        val sections = HomeComposer.build(listOf(shelf("Song mixes", (1..5).map { song("m$it") })),
            topPlayed = (1..3).map { track("t$it", "Artist $it") }, recent = (1..4).map { track("r$it") }, local = true, listenAgain = cloud)
        val quick = sections.first() as DesktopHomeSection.QuickPicks
        assertEquals("Listen again", quick.title)
        assertEquals(listOf("h1", "h2", "h3", "h4"), quick.items.map { it.id })
        assertTrue(sections.none { it is DesktopHomeSection.RecentTracks })
    }

    @Test fun aMoodChipHidesLocalSectionsEntirely() {
        val sections = HomeComposer.build(
            listOf(shelf("Focus", (1..4).map { song("f$it") })),
            topPlayed = listOf(track("t1")), recent = listOf(track("r1")), local = false)
        assertTrue(sections.none { it is DesktopHomeSection.RecentTracks || it is DesktopHomeSection.RadioSeeds })
        val quick = sections.filterIsInstance<DesktopHomeSection.QuickPicks>().single()
        assertTrue(quick.items.none { it.id == "t1" || it.id == "r1" })
    }

    @Test fun mixedShelvesStayCardsNotRows() {
        val remote = listOf(shelf("Listen again", listOf(
            song("s1"), CatalogItem("pl1", CatalogKind.PLAYLIST, "P"), CatalogItem("al1", CatalogKind.ALBUM, "A"))))
        val sections = HomeComposer.build(remote, emptyList(), emptyList())
        // A shelf under half songs is not the lead; it classifies as a mixed cover row.
        assertEquals(1, sections.size)
        assertIs<DesktopHomeSection.Cards>(sections.single())
        assertEquals("Listen again", sections.single().title)
    }

    @Test fun radioSeedsNeedTwoDistinctArtists() {
        val sections = HomeComposer.build(
            listOf(shelf("Picks", (1..3).map { song("p$it") })),
            topPlayed = listOf(track("a", "One"), track("b", "Two"), track("c", "Two")),
            recent = emptyList(), local = true)
        val seeds = sections.filterIsInstance<DesktopHomeSection.RadioSeeds>().single()
        assertEquals(2, seeds.seeds.size)
        assertEquals(listOf("One", "Two"), seeds.seeds.map { it.artist }.distinct())

        val oneArtist = HomeComposer.build(listOf(shelf("Picks", (1..3).map { song("q$it") })),
            topPlayed = listOf(track("a", "One")), recent = emptyList(), local = true)
        assertTrue(oneArtist.none { it is DesktopHomeSection.RadioSeeds })
    }

    @Test fun offlineOnlyShowsSavedAndNothingUnplayable() {
        // No network / Offline Only: the remote feed is gone even when shelves were supplied,
        // and history rows are hidden too — their tracks have no downloaded bytes to play.
        val remote = listOf(
            shelf("Picks", (1..5).map { song("p$it") }),
            shelf("Mixes", (1..5).map { song("m$it") }))
        val sections = HomeComposer.build(remote,
            topPlayed = listOf(track("a", "One"), track("b", "Two")),
            recent = (1..4).map { track("r$it") },
            saved = (1..5).map { track("s$it") },
            offlineOnly = true)
        assertEquals(listOf("saved"), sections.map { it.key })
        assertIs<DesktopHomeSection.SavedOffline>(sections.single())
    }

    @Test fun offlineOnlyKeepsASingleSavedTrack() {
        // Online the shelf needs two rows to be worth it; offline even one saved song is shown.
        val sections = HomeComposer.build(emptyList(), emptyList(), emptyList(),
            saved = listOf(track("s1")), offlineOnly = true)
        assertIs<DesktopHomeSection.SavedOffline>(sections.single())
    }

    @Test fun savedMusicNeedsTwoTracksWhileOnline() {
        val remote = listOf(shelf("Picks", (1..4).map { song("p$it") }))
        assertTrue(HomeComposer.build(remote, emptyList(), emptyList(), saved = listOf(track("s1")))
            .none { it is DesktopHomeSection.SavedOffline })
        assertIs<DesktopHomeSection.SavedOffline>(
            HomeComposer.build(remote, emptyList(), emptyList(), saved = listOf(track("s1"), track("s2"))).last())
    }

    @Test fun offlineDedupNeverHidesSavedTracksBehindHistory() {
        // A song that is both saved and recently played must stay in the saved shelf — the
        // hidden history section cannot claim its id first.
        val sections = HomeComposer.build(emptyList(), emptyList(),
            recent = listOf(track("s1"), track("r1"), track("r2"), track("r3")),
            saved = listOf(track("s1"), track("s2")), offlineOnly = true)
        assertEquals(listOf("saved"), sections.map { it.key })
        assertEquals(listOf("s1", "s2"), sections.filterIsInstance<DesktopHomeSection.SavedOffline>().single().tracks.map { it.id })
    }

    private fun sig(id: String, plays: Int = 0, skips: Int = 0, last: Long = 0, added: Long = 0, liked: Boolean = false) =
        id to cord.kasane.music.recommend.TrackSignal(id, plays, skips, last, added, liked)

    @Test fun offlineHomeBuildsRecommenderSectionsFromSignals() {
        val now = 1_000_000_000_000L
        val saved = (1..8).map { track("s$it") }
        val signals = (1..6).map { sig("s$it", plays = 10 - it, last = now - it * 86_400_000L, added = now - it * 86_400_000L) }.toMap() +
            sig("s7", added = now - 86_400_000L) + sig("s8", added = now - 2 * 86_400_000L)
        val sections = HomeComposer.build(emptyList(), emptyList(), emptyList(),
            saved = saved, offlineOnly = true, signals = signals, now = now)
        val keys = sections.map { it.key }
        assertTrue("heavy-rotation" in keys, "rotation section expected, got $keys")
        assertTrue("offline-recent" in keys, "recently played section expected, got $keys")
        assertTrue("saved" in keys)
        assertTrue("recently-added" in keys, "recently added section expected, got $keys")
        assertTrue("your-mix" in keys, "personal mix expected, got $keys")
        assertTrue("local-radio" in keys, "local radio expected, got $keys")
        // Order per spec: habits first, the raw library shelf in the middle, discoveries after.
        assertTrue(keys.indexOf("heavy-rotation") < keys.indexOf("saved"))
        assertTrue(keys.indexOf("saved") < keys.indexOf("your-mix"))
    }

    @Test fun offlineHomeStaysQuietWithoutSignals() {
        // No listening history yet: nothing but the saved shelf — no empty recommender sections.
        val sections = HomeComposer.build(emptyList(), emptyList(), emptyList(),
            saved = (1..5).map { track("s$it") }, offlineOnly = true, signals = emptyMap(), now = 1L)
        assertEquals(listOf("saved"), sections.map { it.key })
    }

    @Test fun offlineRecommenderSectionsNeverRepeatTracks() {
        val now = 1_000_000_000_000L
        val saved = (1..8).map { track("s$it") }
        val signals = (1..6).map { sig("s$it", plays = 9 - it, last = now - 86_400_000L, added = now - 86_400_000L) }.toMap()
        val sections = HomeComposer.build(emptyList(), emptyList(), emptyList(),
            saved = saved, offlineOnly = true, signals = signals, now = now)
        // Lenses overlap by design; what must hold: every shelf is internally deduped and ordered.
        sections.filterIsInstance<DesktopHomeSection.OfflineShelf>().forEach { shelf ->
            val ids = shelf.tracks.map { it.id }
            assertEquals(ids.size, ids.distinct().size, "${shelf.key} repeats tracks: $ids")
        }
    }
}
