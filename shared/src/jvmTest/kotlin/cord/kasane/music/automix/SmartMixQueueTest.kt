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

    @Test fun replaceKeepsEveryUserEntryInOrderAndSwapsOnlySystemOnes() {
        val upcoming = listOf(user("u1"), sys("old1"), user("u2"), sys("old2"))
        val merged = SmartMixQueue.merge(upcoming, listOf("n1", "n2", "n3"), replace = true)
        assertEquals(listOf("u1", "u2", "n1", "n2", "n3"), merged.map { it.id })
        assertEquals(listOf(false, false, true, true, true), merged.map { it.system })
    }

    @Test fun aPickNeverDuplicatesAUserEntry() {
        val merged = SmartMixQueue.merge(listOf(user("u1")), listOf("u1", "n1"), replace = true)
        assertEquals(listOf("u1", "n1"), merged.map { it.id })
        assertEquals(listOf(false, true), merged.map { it.system })
    }

    @Test fun topUpKeepsWhatIsAlreadyAheadAndOnlyFillsTheLookahead() {
        val upcoming = listOf(user("u1"), sys("s1"), sys("s2"))
        val merged = SmartMixQueue.merge(upcoming, listOf("n1", "n2", "n3", "n4", "n5"), replace = false, lookahead = 4)
        assertEquals(listOf("u1", "s1", "s2", "n1", "n2"), merged.map { it.id })
        assertEquals(4, SmartMixQueue.systemAhead(merged))
    }

    @Test fun mergeIsIdempotentForTheSamePicks() {
        val once = SmartMixQueue.merge(listOf(user("u1"), sys("x")), listOf("a", "b"), replace = true)
        assertEquals(once, SmartMixQueue.merge(once, listOf("a", "b"), replace = true))
    }

    @Test fun anEmptyUpcomingQueueJustGetsThePicks() {
        assertEquals(listOf("a", "b"), SmartMixQueue.merge(emptyList(), listOf("a", "b"), replace = true).map { it.id })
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
}
