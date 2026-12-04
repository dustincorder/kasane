package cord.kasane.music.scrobble

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebhookScrobblerTest {
    private val track = ScrobbleTrack(title = "Title", artist = "Artist", album = "Album", durationSec = 210, playedAtEpochSec = 1_700_000_000L)

    @Test fun `webhook posts the documented json contract`() = MockWebServer().use { server ->
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(200).setBody("{}"))
        server.start()
        val hook = WebhookScrobbler(OkHttpClient(), server.url("/hook").toString(), "tok")
        assertTrue(runBlocking { hook.scrobble(listOf(track)) })
        val recorded = server.takeRequest()
        assertEquals("Bearer tok", recorded.getHeader("Authorization"))
        val body = recorded.body.readUtf8()
        assertTrue("\"type\":\"scrobble\"" in body)
        assertTrue("\"artist\":\"Artist\"" in body && "\"title\":\"Title\"" in body)
        assertTrue("\"album\":\"Album\"" in body && "\"duration_ms\":210000" in body)
        assertTrue("\"played_at\":1700000000" in body)
    }

    @Test fun `webhook now-playing is a distinct type`() = MockWebServer().use { server ->
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(200).setBody("{}"))
        server.start()
        val hook = WebhookScrobbler(OkHttpClient(), server.url("/hook").toString())
        assertTrue(runBlocking { hook.nowPlaying(track) })
        assertTrue("\"type\":\"now-playing\"" in server.takeRequest().body.readUtf8())
    }

    @Test fun `custom listenbrainz endpoint takes the lb shape against a self-hosted base`() = MockWebServer().use { server ->
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(200).setBody("{\"status\":\"ok\"}"))
        server.start()
        val config = ScrobbleConfig(service = ScrobbleService.CUSTOM,
            customUrl = server.url("/apis/listenbrainz").toString(), customType = "listenbrainz", customToken = "maloja-key")
        val submitter = config.submitter(OkHttpClient()) ?: error("submitter missing")
        assertTrue(runBlocking { submitter.scrobble(listOf(track)) })
        val recorded = server.takeRequest()
        assertEquals("/apis/listenbrainz/1/submit-listens", recorded.path)
        assertEquals("Token maloja-key", recorded.getHeader("Authorization"))
        assertTrue("\"listen_type\":\"single\"" in recorded.body.readUtf8())
    }

    @Test fun `custom endpoint is off without an url`() {
        val config = ScrobbleConfig(service = ScrobbleService.CUSTOM, customUrl = "")
        assertEquals(null, config.submitter(OkHttpClient()))
    }
}
