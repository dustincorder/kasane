package cord.kasane.music.automix

import cord.kasane.music.automix.SmartMixQueue.Slot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The contract that stops Smart Mix from ever eating the listener's own queue. */
class SmartMixQueueTest {
    private fun user(id: String) = Slot(id, system = false)
    private fun sys(id: String) = Slot(id, system = true)
    private val smart = AutomixSettings(mode = MixMode.SMART_MIX)

    @Test fun poolIsRemoteOnlineAndLocalOffline() {
        assertEquals(SmartMixQueue.Pool.REMOTE, SmartMixQueue.pool(networkUsable = true))
        assertEquals(SmartMixQueue.Pool.LOCAL, SmartMixQueue.pool(networkUsable = false))
    }

    @Test fun picksBecomeTheHeadOfTheSystemRegionAndTheRestKeepsItsOrder() {
        val upcoming = listOf(user("u1"), sys("r1"), sys("r2"), sys("r3"), user("u2"), sys("r4"), sys("r5"))
        val merged = SmartMixQueue.merge(upcoming, listOf("r4", "r2", "n1"), window = 3)
        assertEquals(listOf("u1", "u2", "r4", "r2", "n1", "r1", "r3", "r5"), merged.map { it.id })
        assertTrue(merged.drop(2).all { it.system })
    }

    @Test fun aHugeRadioIsRerankedAtItsHeadNotJustExtendedAtTheEnd() {
        val radio = (1..200).map { sys("r$it") }
        val merged = SmartMixQueue.merge(radio, listOf("r150", "r77", "r3", "r199", "r12", "r1"), window = SmartMixQueue.LOOKAHEAD)
        assertEquals(listOf("r150", "r77", "r3", "r199", "r12"), merged.take(5).map { it.id })
        assertEquals(200, merged.size)
        assertEquals(radio.map { it.id }.toSet(), merged.map { it.id }.toSet())
        assertEquals(listOf("r1", "r2"), merged.drop(5).take(2).map { it.id })
    }

    @Test fun userEntriesAreNeverDroppedDuplicatedOrReorderedAmongThemselves() {
        val upcoming = listOf(user("u1"), sys("x"), user("u2"), user("u3"))
        val merged = SmartMixQueue.merge(upcoming, listOf("u2", "n1", "n1", "n2"), window = 4)
        assertEquals(listOf("u1", "u2", "u3"), merged.filter { !it.system }.map { it.id })
        assertEquals(merged.map { it.id }.size, merged.map { it.id }.toSet().size)
        assertEquals(listOf("n1", "n2", "x"), merged.filter { it.system }.map { it.id })
    }

    @Test fun mergeIsIdempotentForTheSamePicks() {
        val once = SmartMixQueue.merge(listOf(user("u1"), sys("x"), sys("y")), listOf("y", "a"), window = 2)
        assertEquals(once, SmartMixQueue.merge(once, listOf("y", "a"), window = 2))
    }

    @Test fun anEmptyUpcomingQueueJustGetsThePicks() {
        assertEquals(listOf("a", "b"), SmartMixQueue.merge(emptyList(), listOf("a", "b")).map { it.id })
    }

    private fun apply(current: List<String>, edits: List<SmartMixQueue.Edit>): List<String> {
        val list = current.toMutableList()
        edits.forEach { e -> when (e) {
            is SmartMixQueue.Edit.Move -> list.add(e.to, list.removeAt(e.from))
            is SmartMixQueue.Edit.Insert -> list.add(e.at, e.id)
            is SmartMixQueue.Edit.Remove -> list.removeAt(e.at)
        } }
        return list
    }

    @Test fun editsTurnTheCurrentQueueIntoTheMergedOneOnEveryPlatform() {
        val current = listOf("u1", "r1", "r2", "r3", "u2", "r4", "r5")
        val upcoming = current.map { Slot(it, system = it.startsWith("r")) }
        val desired = SmartMixQueue.merge(upcoming, listOf("r4", "r2", "n1"), window = 3).map { it.id }
        assertEquals(desired, apply(current, SmartMixQueue.edits(current, desired)))
        assertTrue(SmartMixQueue.edits(desired, desired).isEmpty())
        val shuffled = (1..50).map { "t$it" }.shuffled(kotlin.random.Random(7))
        val target = (1..60).map { "t$it" }.shuffled(kotlin.random.Random(9)).drop(5)
        assertEquals(target, apply(shuffled, SmartMixQueue.edits(shuffled, target)))
    }

    @Test fun triggerChangesWithTheCurrentTrackOrTheSignatureOnly() {
        val sig = SmartMixQueue.signature(smart, null, false)
        assertEquals(SmartMixQueue.trigger("a", sig), SmartMixQueue.trigger("a", SmartMixQueue.signature(smart, null, false)))
        assertFalse(SmartMixQueue.trigger("a", sig) == SmartMixQueue.trigger("b", sig))
        assertFalse(SmartMixQueue.trigger("a", sig) == SmartMixQueue.trigger("a", SmartMixQueue.signature(smart, null, true)))
    }

    @Test fun signatureChangesWithSettingsAndMoodButNotWithAnalysisNoise() {
        val base = SmartMixQueue.signature(smart, null, false)
        assertEquals(base, SmartMixQueue.signature(smart.copy(), null, false))
        assertFalse(base == SmartMixQueue.signature(smart.copy(vibe = SmartMixVibe.CHILL), null, false))
        assertFalse(base == SmartMixQueue.signature(smart, null, true))
        assertFalse(base == SmartMixQueue.signature(smart.copy(crossfadeSec = 12.0), null, false))
    }

    @Test fun chainBuildsDistinctPicksFromTheGivenPoolOnly() {
        val pool = (1..8).map { MixTrack("c$it", artist = "A$it") }
        val picks = SmartMixQueue.chain(MixTrack("cur"), pool, smart, count = 5)
        assertEquals(5, picks.size)
        assertEquals(picks.size, picks.map { it.track.id }.toSet().size)
        assertTrue(picks.all { it.track.id in pool.map { c -> c.id } })
        assertTrue(SmartMixQueue.chain(MixTrack("cur"), emptyList(), smart, 5).isEmpty())
    }

    @Test fun chainIsDeterministicForTheSameInputs() {
        val pool = (1..8).map { MixTrack("c$it", artist = "A$it") }
        val a = SmartMixQueue.chain(MixTrack("cur"), pool, smart, 4, dayEpoch = 20_000).map { it.track.id }
        val b = SmartMixQueue.chain(MixTrack("cur"), pool, smart, 4, dayEpoch = 20_000).map { it.track.id }
        assertEquals(a, b)
    }

    @Test fun signatureReflectsFullMoodVectorAndChainPrefersArtistDiversity() {
        val m1 = cord.kasane.music.profile.MoodVector.of(
            cord.kasane.music.profile.Mood.ENERGETIC to 0.7f,
            cord.kasane.music.profile.Mood.EUPHORIC to 0.3f,
            confidence = 0.8f,
        )
        val m2 = cord.kasane.music.profile.MoodVector.of(
            cord.kasane.music.profile.Mood.ENERGETIC to 0.55f,
            cord.kasane.music.profile.Mood.AGGRESSIVE to 0.45f,
            confidence = 0.8f,
        )
        assertFalse(SmartMixQueue.signature(smart, m1, false) == SmartMixQueue.signature(smart, m2, false))

        val pool = listOf(
            MixTrack("s1", artist = "SameArtist"),
            MixTrack("s2", artist = "SameArtist"),
            MixTrack("d1", artist = "OtherArtist"),
            MixTrack("d2", artist = "ThirdArtist"),
        )
        val picks = SmartMixQueue.chain(MixTrack("cur", artist = "SameArtist"), pool, smart, count = 2)
        assertEquals(2, picks.size)
        assertTrue(picks.none { it.track.artist == "SameArtist" }, "should prefer distinct artists: $picks")
    }
}
