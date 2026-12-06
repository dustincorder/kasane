package cord.kasane.music.profile

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recorder state machine against synthetic transition sequences — no player needed. */
class ListeningRecorderTest {

    private fun harness(): Pair<ListeningRecorder, MutableList<ListeningEvent>> {
        val events = mutableListOf<ListeningEvent>()
        val r = ListeningRecorder(emit = { events += it }, nowMs = { 1_000_000L })
        return r to events
    }

    @Test fun `natural end yields completion at full duration`() {
        val (r, events) = harness()
        r.trackStarted("t1", "artist", 200_000)
        r.transitionAway(200_000, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, "t2")
        val completion = events.last { it.trackId == "t1" && it.type != ListenEventType.PLAY }
        assertEquals(ListenEventType.COMPLETION, completion.type)
        assertEquals(200_000, completion.positionMs)
    }

    @Test fun `manual seek away yields skip with position`() {
        val (r, events) = harness()
        r.trackStarted("t1", "artist", 200_000)
        r.transitionAway(30_000, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, "t2")
        val skip = events.last { it.type == ListenEventType.SKIP }
        assertEquals(30_000, skip.positionMs)
        assertTrue("30s of 200s is an early skip", skip.skipEarly)
    }

    @Test fun `same item restarting naturally is a replay`() {
        val (r, events) = harness()
        r.trackStarted("t1", "artist", 200_000)
        r.transitionAway(200_000, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, "t1")
        assertEquals(ListenEventType.REPLAY, events.last { it.type != ListenEventType.PLAY }.type)
    }

    @Test fun `playlist-changed near end infers completion (radio-fill mutation)`() {
        val (r, events) = harness()
        r.trackStarted("t1", "artist", 200_000)
        events.clear()
        r.transitionAway(190_000, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, "t2")
        assertEquals(ListenEventType.COMPLETION, events.last().type)
    }

    @Test fun `playlist-changed early infers skip`() {
        val (r, events) = harness()
        r.trackStarted("t1", "artist", 200_000)
        events.clear()
        r.transitionAway(30_000, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, "t2")
        assertEquals(ListenEventType.SKIP, events.last().type)
    }

    @Test fun `playlist reshuffle produces no event`() {
        val (r, events) = harness()
        r.trackStarted("t1", "artist", 200_000)
        events.clear()
        r.transitionAway(2_000, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, "t2")
        assertTrue("first seconds are ambiguous — honest nothing", events.isEmpty())
    }

    @Test fun `play event emitted on start with duration`() {
        val (r, events) = harness()
        r.trackStarted("t1", "artist", 200_000)
        assertEquals(ListenEventType.PLAY, events.first().type)
        assertEquals("t1", events.first().trackId)
        assertEquals(200_000, events.first().durationMs)
    }

    @Test fun `session id groups events`() {
        val (r, events) = harness()
        r.trackStarted("t1", "artist", 200_000)
        r.transitionAway(200_000, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, "t2")
        val sessions = events.map { it.sessionId }.toSet()
        assertEquals("one session for close events", 1, sessions.size)
        assertTrue(sessions.first().isNotEmpty())
    }

    @Test fun `profile aggregates a realistic sequence end to end`() {
        // integration-flavored: events flow into a real profile — skip hurts, completion helps
        val events = mutableListOf<ListeningEvent>()
        val r = ListeningRecorder(emit = { events += it }, nowMs = { 1_000_000L })
        r.trackStarted("loved", "artist", 200_000)
        r.transitionAway(200_000, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, "hated")
        r.trackStarted("hated", "artist", 200_000)
        r.transitionAway(10_000, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, "loved")
        var profile = ListenerProfile()
        events.forEach { profile = profile.record(it) }
        assertTrue(profile.trackAffinity("loved", 1_000_000) > 0)
        assertTrue(profile.trackAffinity("hated", 1_000_000) < 0)
        assertEquals(1.0, profile.skipRate("hated"), 0.01)
    }
    @Test fun `planned overlap handoff is completion rather than negative skip feedback`() {
        val (recorder, events) = harness()
        recorder.trackStarted("outgoing", "artist", 200_000)
        recorder.transitionAway(160_000, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, "incoming", automaticMix = true)
        assertEquals(ListenEventType.COMPLETION, events.last().type)
        assertTrue(events.none { it.type == ListenEventType.SKIP })
    }

}
