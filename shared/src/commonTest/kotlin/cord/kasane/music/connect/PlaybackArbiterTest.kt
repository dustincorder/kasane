package cord.kasane.music.connect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackArbiterTest {

    private fun arbiter(localId: String = "local-b") = PlaybackArbiter(localId)

    @Test
    fun idleEverywhereIsSoloWithNoActiveDevice() {
        val a = arbiter()
        assertNull(a.activeDeviceId())
        assertEquals(PlaybackRole.SOLO, a.localRole())
    }

    @Test
    fun localPlayingAloneMakesThisDevicePerformer() {
        val a = arbiter()
        a.localPlayback = "playing"
        assertEquals("local-b", a.activeDeviceId())
        assertEquals(PlaybackRole.PERFORMER, a.localRole())
    }

    @Test
    fun remotePlayingMakesThisDeviceListener() {
        val a = arbiter()
        a.updateRemote("remote-a", "playing", null)
        assertEquals("remote-a", a.activeDeviceId())
        assertEquals(PlaybackRole.LISTENER, a.localRole())
    }

    @Test
    fun localPlayIntentYieldsRemotePerformerBeforePlaying() {
        val a = arbiter()
        a.updateRemote("remote-a", "playing", null)
        val actions = a.onLocalPlayIntent(nowMs = 1000)
        assertEquals(2, actions.size)
        assertIs<ArbiterAction.YieldRemote>(actions[0])
        assertEquals("remote-a", (actions[0] as ArbiterAction.YieldRemote).deviceId)
        assertEquals("local-b", (actions[0] as ArbiterAction.YieldRemote).newActiveId)
        assertIs<ArbiterAction.PlayLocally>(actions[1])
        // The claim is ours immediately: broadcasts already name this device the performer.
        assertEquals("local-b", a.claimedActiveId)
    }

    @Test
    fun localPlayIntentWithoutRemotePerformerPlaysDirectly() {
        val a = arbiter()
        val actions = a.onLocalPlayIntent()
        assertEquals(listOf(ArbiterAction.PlayLocally), actions)
        assertEquals("local-b", a.claimedActiveId)
    }

    @Test
    fun claimedPerformerWinsOverAnotherPlayingDevice() {
        val a = arbiter()
        a.updateRemote("remote-a", "playing", null)
        a.onLocalPlayIntent(nowMs = 1000)
        a.localPlayback = "playing"
        // Remote still reports playing but our explicit claim wins.
        assertEquals("local-b", a.activeDeviceId(nowMs = 1000))
        assertTrue(!a.shouldLocalYield())
    }

    @Test
    fun remoteTakeoverClaimIsAdoptedWhenItPlays() {
        val a = arbiter()
        a.localPlayback = "playing"
        // Remote announces itself as performer and it actually plays.
        a.updateRemote("remote-a", "playing", "remote-a")
        assertEquals("remote-a", a.activeDeviceId())
        assertTrue(a.shouldLocalYield(), "remote performer must make local playback stop")
        assertEquals(PlaybackRole.LISTENER, a.localRole())
    }

    @Test
    fun conflictingPlayingStatesResolveBySmallestId() {
        val a = PlaybackArbiter("b-device")
        a.localPlayback = "playing"
        // Remote has the smaller id: it wins, local must yield.
        a.updateRemote("a-device", "playing", null)
        assertEquals("a-device", a.activeDeviceId())
        assertTrue(a.shouldLocalYield())
    }

    @Test
    fun conflictingPlayingStatesKeepLargerIdLocal() {
        val a = PlaybackArbiter("a-device")
        a.localPlayback = "playing"
        a.updateRemote("b-device", "playing", null)
        assertEquals("a-device", a.activeDeviceId())
        assertTrue(!a.shouldLocalYield())
    }

    @Test
    fun explicitYieldDemotesLocalToListener() {
        val a = arbiter()
        a.localPlayback = "paused"
        a.acceptRemoteClaim("remote-a", nowMs = 1000)
        // New performer is not yet reporting: the pending claim still names it.
        assertEquals("remote-a", a.activeDeviceId(nowMs = 1000))
        assertEquals(PlaybackRole.LISTENER, a.localRole())
    }

    @Test
    fun pendingClaimExpiresAfterGrace() {
        val a = arbiter()
        a.acceptRemoteClaim("remote-a", nowMs = 1000)
        assertEquals("remote-a", a.activeDeviceId(nowMs = 1000))
        // 31 s later the claimed performer never reported: drop the claim.
        assertNull(a.activeDeviceId(nowMs = 32_000))
    }

    @Test
    fun aPausedPerformerKeepsTheSourceRole() {
        val a = arbiter()
        a.updateRemote("remote-a", "playing", "remote-a")
        // The user pauses on the remote: it stays the accepted performer until an explicit switch.
        a.updateRemote("remote-a", "paused", "remote-a")
        assertEquals("remote-a", a.activeDeviceId())
        assertEquals(PlaybackRole.LISTENER, a.localRole())
        // Playing locally is still an explicit claim — it yields the paused source, not silently wins.
        val actions = a.onLocalPlayIntent(nowMs = 1000)
        assertIs<ArbiterAction.YieldRemote>(actions[0])
        assertEquals("remote-a", (actions[0] as ArbiterAction.YieldRemote).deviceId)
    }

    @Test
    fun claimIsDroppedWhenPerformerStops() {
        val a = arbiter()
        a.updateRemote("remote-a", "playing", "remote-a")
        for (stop in listOf("idle", "ended", "error")) {
            a.updateRemote("remote-a", "playing", "remote-a")
            a.updateRemote("remote-a", stop, null)
            assertNull(a.activeDeviceId(), "claim must be released on $stop")
            assertEquals(PlaybackRole.SOLO, a.localRole())
        }
    }

    @Test
    fun removingRemoteDropsItsClaim() {
        val a = arbiter()
        a.updateRemote("remote-a", "playing", "remote-a")
        a.removeRemote("remote-a")
        assertNull(a.activeDeviceId())
    }

    @Test
    fun bufferingCountsAsPlaying() {
        val a = arbiter()
        a.updateRemote("remote-a", "buffering", null)
        assertEquals("remote-a", a.activeDeviceId())
        a.localPlayback = "buffering"
        assertTrue(PlaybackArbiter.plays("buffering"))
    }

    @Test
    fun takeoverClaimSurvivesStaleLocalState() {
        // The phone was idle when it accepted a takeover: its claim must hold as pending
        // until the first post-claim publish, not die on the stale "idle".
        val a = arbiter()
        a.updateRemote("remote-a", "playing", "remote-a")
        a.claimLocal(nowMs = 1000)
        assertEquals("local-b", a.activeDeviceId(nowMs = 1000))
        assertEquals(PlaybackRole.PERFORMER, a.localRole())
        // The publish lands: the fresh report confirms the claim.
        a.localPlayback = "playing"
        assertEquals("local-b", a.activeDeviceId(nowMs = 1000))
    }

    @Test
    fun selfClaimIsNotAdoptedAwayByPeersStaleFrames() {
        // PC→phone transfer: the old performer's state frames still say
        // "playing, activeId=me" until its pause lands — they must not steal
        // the phone's takeover claim.
        val a = arbiter()
        a.updateRemote("pc", "playing", "pc")
        a.claimLocal(nowMs = 1000)
        // In-flight pre-ack frames from the old performer keep arriving.
        a.updateRemote("pc", "playing", "pc")
        a.updateRemote("pc", "playing", "pc")
        assertEquals("local-b", a.activeDeviceId(nowMs = 1000))
        assertTrue(!a.shouldLocalYield(), "the takeover device must not yield back to the source")
        // The source pauses and names us active: the claim stands, the handover completes.
        a.localPlayback = "playing"
        a.updateRemote("pc", "paused", "local-b")
        assertEquals("local-b", a.activeDeviceId(nowMs = 1000))
    }

    @Test
    fun acceptedRemoteClaimWaitsForAPostClaimReport() {
        // The push side: the target's last report before the takeover was "idle" —
        // a claim must not be evaluated on evidence that predates it.
        val a = arbiter()
        a.updateRemote("remote-a", "idle", null)
        a.acceptRemoteClaim("remote-a", nowMs = 1000)
        assertEquals("remote-a", a.activeDeviceId(nowMs = 1000))
        // The target starts and reports: the fresh report holds the claim.
        a.updateRemote("remote-a", "playing", "remote-a")
        assertEquals("remote-a", a.activeDeviceId(nowMs = 1000))
    }

    @Test
    fun pendingRemoteClaimDropsOnAFreshNotHeldReport() {
        val a = arbiter()
        a.updateRemote("remote-a", "idle", null)
        a.acceptRemoteClaim("remote-a", nowMs = 1000)
        // The target's first post-claim report says it never started: release it.
        a.updateRemote("remote-a", "idle", null)
        assertNull(a.activeDeviceId(nowMs = 1001))
    }

    @Test
    fun pendingRemoteClaimDropsAfterGraceWithoutAReport() {
        val a = arbiter()
        a.updateRemote("remote-a", "idle", null)
        a.acceptRemoteClaim("remote-a", nowMs = 1000)
        assertNull(a.activeDeviceId(nowMs = 32_000))
    }

    @Test
    fun adoptedClaimStillMovesWhenThePerformerYieldsToAThirdDevice() {
        // Observer convergence: we claim B; B transfers to C and reports it —
        // a held peer claim still displaces a remote (non-self) claim.
        val a = arbiter()
        a.updateRemote("b", "playing", "b")
        a.updateRemote("c", "playing", "c")
        a.updateRemote("b", "paused", "c")
        assertEquals("c", a.activeDeviceId())
        assertEquals(PlaybackRole.LISTENER, a.localRole())
    }

    @Test
    fun takeoverSequenceNeverHasTwoPerformers() {
        // Simulate: remote performs → we intend to play → remote is yielded → remote reports paused+activeId=us.
        val a = arbiter()
        a.updateRemote("remote-a", "playing", null)
        a.onLocalPlayIntent(nowMs = 1000)
        a.localPlayback = "playing"
        // Remote confirms our claim while finishing its pause.
        a.updateRemote("remote-a", "paused", "local-b")
        assertEquals("local-b", a.activeDeviceId(nowMs = 1000))
        assertEquals(PlaybackRole.PERFORMER, a.localRole())
        assertTrue(!a.shouldLocalYield())
    }
}
