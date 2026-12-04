package cord.kasane.music.recommend

import cord.kasane.music.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecommendationEngineTest {
    private val now = 1_000_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private fun track(id: String, artist: String = "A", album: String? = null) =
        Track(id, "T$id", artist, album)

    private fun signal(id: String, plays: Int = 0, skips: Int = 0, ageDays: Long = 0,
                       addedDaysAgo: Long = 0, liked: Boolean = false) =
        id to TrackSignal(id, plays, skips,
            if (plays + skips > 0 || ageDays > 0) now - ageDays * day else 0,
            if (addedDaysAgo > 0) now - addedDaysAgo * day else 0, liked)

    @Test fun `more plays score higher`() {
        val few = RecommendationEngine.score(signal("x", plays = 2).second, now)
        val many = RecommendationEngine.score(signal("y", plays = 10).second, now)
        assertTrue(many > few, "10 plays should outscore 2")
    }

    @Test fun `skip rate drags the score down`() {
        val clean = RecommendationEngine.score(signal("x", plays = 8, skips = 0).second, now)
        val skipped = RecommendationEngine.score(signal("y", plays = 8, skips = 8).second, now)
        assertTrue(clean > skipped, "skipped track should lose to a clean one")
        assertEquals(0f, RecommendationEngine.score(signal("z", plays = 0, skips = 5).second, now),
            "skip-only track scores nothing")
    }

    @Test fun `liked boosts and recency decays`() {
        val liked = RecommendationEngine.score(signal("x", plays = 4, liked = true).second, now)
        val plain = RecommendationEngine.score(signal("y", plays = 4).second, now)
        assertTrue(liked > plain)
        val fresh = RecommendationEngine.score(signal("a", plays = 6, ageDays = 1).second, now)
        val stale = RecommendationEngine.score(signal("b", plays = 6, ageDays = 60).second, now)
        assertTrue(fresh > stale, "a stale habit decays")
    }

    @Test fun `similarity honours artist then album`() {
        val a = track("1", "Кино", "Звезда")
        assertTrue(RecommendationEngine.similarity(a, track("2", "Кино", "Звезда")) >
            RecommendationEngine.similarity(a, track("3", "Кино", "Другой")))
        assertEquals(0f, RecommendationEngine.similarity(a, track("4", "Кино", "Звезда") .copy(id = "1")))
        assertEquals(0f, RecommendationEngine.similarity(a, track("5", "Другой")))
    }

    @Test fun `aggregates order correctly`() {
        val tracks = listOf(track("new"), track("rotated"), track("recent"), track("old"))
        val signals = mapOf(
            signal("rotated", plays = 20, ageDays = 2, addedDaysAgo = 100),
            signal("recent", plays = 1, ageDays = 0, addedDaysAgo = 50),
            signal("old", plays = 4, ageDays = 90, addedDaysAgo = 200),
            signal("new", addedDaysAgo = 1),
        )
        assertEquals(listOf("rotated", "recent", "old"), RecommendationEngine.heavyRotation(tracks, signals, now, 5).map { it.id })
        assertEquals("recent", RecommendationEngine.recentlyPlayed(tracks, signals, 5).first().id)
        assertEquals("new", RecommendationEngine.recentlyAdded(tracks, signals, 5).first().id)
    }

    @Test fun `personal mix interleaves staples with similar discoveries`() {
        val loved = (1..6).map { track("loved$it", "Кино", "Звезда") }
        val neighbours = (1..6).map { track("disc$it", "Кино", "Звезда") }
        val other = (1..6).map { track("other$it", "Никто") }
        val tracks = loved + neighbours + other
        val signals = loved.mapIndexed { i, t -> signal(t.id, plays = 10 - i, ageDays = 1) }.toMap()
        val mix = RecommendationEngine.personalMix(tracks, signals, now, 12)
        assertTrue(mix.isNotEmpty())
        assertTrue(mix.count { it.id.startsWith("loved") } >= 4, "staples dominate")
        assertTrue(mix.any { it.id.startsWith("disc") }, "similar unplayed tracks get discovered")
        assertTrue(mix.none { it.id.startsWith("other") }, "unrelated unplayed music stays out")
        assertEquals(mix.size, mix.distinctBy { it.id }.size, "no repeats")
    }

    @Test fun `personal mix is empty without habits`() {
        val tracks = (1..5).map { track("t$it") }
        assertTrue(RecommendationEngine.personalMix(tracks, emptyMap(), now, 10).isEmpty())
    }

    @Test fun `local radio seeds first and ranks similar tracks`() {
        val seed = track("seed", "Кино", "Звезда")
        val sameAlbum = track("same", "Кино", "Звезда")
        val sameArtist = track("artist", "Кино", "Другое")
        val skipped = track("skipme", "Кино", "Звезда")
        val foreign = track("foreign", "Никто")
        val tracks = listOf(seed, sameAlbum, sameArtist, skipped, foreign)
        val signals = mapOf(
            signal("same", plays = 3, ageDays = 1),
            signal("skipme", plays = 1, skips = 9, ageDays = 1),
        )
        val radio = RecommendationEngine.localRadio(seed, tracks, signals, now, 4)
        assertEquals("seed", radio.first().id)
        assertTrue("same" in radio.map { it.id })
        assertTrue("foreign" !in radio.map { it.id }, "no similarity, no habit — stays out")
        assertTrue(radio.indexOfFirst { it.id == "same" } < radio.indexOfFirst { it.id == "skipme" } + 1 || "skipme" !in radio.map { it.id },
            "heavily skipped neighbour must not outrank the loved one")
    }
}
