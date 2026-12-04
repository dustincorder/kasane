package cord.kasane.music.scrobble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScrobblerTest {

    private class MemoryStore(var saved: List<ScrobbleTrack> = emptyList()) : ScrobbleQueueStore {
        override fun load() = saved
        override fun save(pending: List<ScrobbleTrack>) { saved = pending }
    }

    private class FakeSubmitter(var healthy: Boolean = true) : ScrobbleSubmitter {
        override val service = ScrobbleService.LISTENBRAINZ
        val nowPlayings = mutableListOf<ScrobbleTrack>()
        val batches = mutableListOf<List<ScrobbleTrack>>()
        override suspend fun nowPlaying(track: ScrobbleTrack) = nowPlayings.add(track).let { healthy }
        override suspend fun scrobble(tracks: List<ScrobbleTrack>) =
            if (healthy) { batches += tracks; true } else false
    }

    private fun track(sec: Int = 200) = ScrobbleTrack("Song", "Artist", durationSec = sec)
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private suspend fun settle() { delay(100) }

    // ---- the rule ---------------------------------------------------------------

    @Test fun `a short track never scrobbles`() {
        assertFalse(ScrobbleRule.counts(positionSec = 15.0, durationSec = 20.0))
        assertFalse(ScrobbleRule.counts(positionSec = 19.9, durationSec = 20.0))
    }

    @Test fun `half the track counts`() {
        assertTrue(ScrobbleRule.counts(100.0, 200.0))
        assertFalse(ScrobbleRule.counts(99.9, 200.0))
    }

    @Test fun `long tracks count at four minutes`() {
        assertTrue(ScrobbleRule.counts(240.0, 600.0))
        assertFalse(ScrobbleRule.counts(239.0, 600.0))
    }

    @Test fun `an unknown duration falls back to four minutes`() {
        assertFalse(ScrobbleRule.counts(100.0, 0.0))
        assertTrue(ScrobbleRule.counts(240.0, 0.0))
    }

    // ---- the pump ---------------------------------------------------------------

    @Test fun `nowPlaying fires on start and a completed listen flushes`() = runBlocking {
        val sub = FakeSubmitter()
        val scrobbler = Scrobbler(scope(), MemoryStore(), clock = { 1_000L })
        scrobbler.submitter = sub
        scrobbler.trackStarted(track(200))
        scrobbler.playbackProgress(50.0, 200.0)
        scrobbler.playbackProgress(100.0, 200.0)
        settle()
        assertEquals(1, sub.nowPlayings.size)
        assertEquals(1, sub.batches.size)
        assertEquals(1_000L, sub.batches[0][0].playedAtEpochSec)
        assertEquals(0, scrobbler.pendingCount())
    }

    @Test fun `a skip before the threshold queues nothing`() = runBlocking {
        val sub = FakeSubmitter()
        val scrobbler = Scrobbler(scope(), MemoryStore())
        scrobbler.submitter = sub
        scrobbler.trackStarted(track(200))
        scrobbler.playbackProgress(90.0, 200.0)
        scrobbler.trackStopped()
        scrobbler.playbackProgress(150.0, 200.0) // stray tick after the track ended
        settle()
        assertTrue(sub.batches.isEmpty())
        assertEquals(0, scrobbler.pendingCount())
    }

    @Test fun `the listen counts once even if progress keeps ticking`() = runBlocking {
        val sub = FakeSubmitter()
        val scrobbler = Scrobbler(scope(), MemoryStore())
        scrobbler.submitter = sub
        scrobbler.trackStarted(track(200))
        repeat(5) { scrobbler.playbackProgress(150.0 + it, 200.0) }
        settle()
        assertEquals(1, sub.batches.size)
    }

    @Test fun `failed submits stay queued and drain when the service recovers`() = runBlocking {
        val store = MemoryStore()
        val sub = FakeSubmitter(healthy = false)
        val scrobbler = Scrobbler(scope(), store, retryBaseMs = 50)
        scrobbler.submitter = sub
        scrobbler.trackStarted(track())
        scrobbler.playbackProgress(200.0, 200.0)
        settle()
        assertEquals(1, scrobbler.pendingCount())
        assertEquals(1, store.saved.size)
        sub.healthy = true
        scrobbler.scheduleFlush()
        settle()
        assertEquals(1, sub.batches.size)
        assertEquals(0, scrobbler.pendingCount())
        assertTrue(store.saved.isEmpty())
    }

    @Test fun `no submitter keeps the queue for later`() = runBlocking {
        val store = MemoryStore()
        val scrobbler = Scrobbler(scope(), store)
        scrobbler.trackStarted(track())
        scrobbler.playbackProgress(200.0, 200.0)
        settle()
        assertEquals(1, scrobbler.pendingCount())
        // A restarted scrobbler reloads what was persisted.
        val revived = Scrobbler(scope(), store)
        assertEquals(1, revived.pendingCount())
    }

    // ---- wire payloads (MockWebServer) -------------------------------------------

    @Test fun `listenBrainz submits playing_now then single listens with token auth`() = runBlocking {
        val server = okhttp3.mockwebserver.MockWebServer()
        repeat(2) { server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(200)) }
        server.start()
        val sub = ListenBrainzScrobbler(okhttp3.OkHttpClient(), "tok", server.url("/submit").toString())
        assertTrue(sub.nowPlaying(track(180)))
        assertTrue(sub.scrobble(listOf(track(180).copy(playedAtEpochSec = 1_700_000_000))))
        val np = server.takeRequest()
        assertEquals("Token tok", np.getHeader("Authorization"))
        val npBody = np.body.readUtf8()
        assertTrue(npBody.contains("\"playing_now\""))
        assertTrue(npBody.contains("\"track_name\":\"Song\""))
        assertTrue(npBody.contains("\"duration_ms\":180000"))
        val sc = server.takeRequest()
        val scBody = sc.body.readUtf8()
        assertTrue(scBody.contains("\"single\""))
        assertTrue(scBody.contains("\"listened_at\":1700000000"))
        server.shutdown()
    }

    @Test fun `lastFm posts a signed form with indexed scrobble params`() = runBlocking {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(200).setBody("""{"scrobbles":{}}"""))
        server.start()
        val sub = LastFmScrobbler(okhttp3.OkHttpClient(), "key", "secret", "sess",
            api = server.url("/2.0/").toString())
        assertTrue(sub.scrobble(listOf(ScrobbleTrack("T", "A", durationSec = 60, playedAtEpochSec = 42))))
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("method=track.scrobble"))
        assertTrue(body.contains("artist%5B0%5D=A") || body.contains("artist[0]=A"))
        assertTrue(body.contains("timestamp%5B0%5D=42") || body.contains("timestamp[0]=42"))
        assertTrue(body.contains("api_sig="))
        server.shutdown()
    }

    @Test fun `an error body fails the submit so the queue keeps it`() = runBlocking {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(200)
            .setBody("""{"error":10,"message":"Invalid API key"}"""))
        server.start()
        val sub = LastFmScrobbler(okhttp3.OkHttpClient(), "bad", "secret", "sess",
            api = server.url("/2.0/").toString())
        assertFalse(sub.nowPlaying(track()))
        server.shutdown()
    }

    // ---- Last.fm signature ------------------------------------------------------

    @Test fun `the api signature is md5 of sorted params plus the secret`() {
        val scrobbler = LastFmScrobbler(okhttp3.OkHttpClient(), "k", "s3cr3t", "sk")
        // sorted: a=1, b=2 → "a1b2" + "s3cr3t" — md5 of "a1b2s3cr3t"
        assertEquals("2b59629f76d5de5da33cd4d5d8310481",
            scrobbler.sign(mapOf("b" to "2", "a" to "1")))
    }

    // ---- config → submitter mapping ---------------------------------------------

    @Test fun `the config only builds a submitter when credentials are complete`() {
        val http = okhttp3.OkHttpClient()
        assertNull(ScrobbleConfig().submitter(http))
        assertNull(ScrobbleConfig(service = ScrobbleService.LASTFM, lastfmApiKey = "k").submitter(http))
        assertNull(ScrobbleConfig(service = ScrobbleService.LISTENBRAINZ).submitter(http))
        assertTrue(ScrobbleConfig(service = ScrobbleService.LISTENBRAINZ,
            listenBrainzToken = "t").submitter(http) is ListenBrainzScrobbler)
        assertTrue(ScrobbleConfig(service = ScrobbleService.LASTFM, lastfmApiKey = "k",
            lastfmApiSecret = "s", lastfmSessionKey = "sk").submitter(http) is LastFmScrobbler)
    }
}
