package cord.kasane.music

import cord.kasane.music.playback.WatchReporter
import cord.kasane.music.provider.StreamResponse
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchReporterTest {
    /** The shape captured from a real WEB_REMIX player response (2026-12-08): nested objects with baseUrl + headers. */
    private val realShape = JSONObject("""{"playbackTracking":{
        "videostatsPlaybackUrl":{"baseUrl":"https://s.youtube.com/api/stats/playback?cl=1&docid=abc&ei=e&ns=yt&plid=p&el=detailpage&len=211","headers":[{"headerType":"USER_AUTH"}]},
        "videostatsWatchtimeUrl":{"baseUrl":"https://s.youtube.com/api/stats/watchtime?cl=1&docid=abc&ei=e&ns=yt&plid=p&el=detailpage&len=211","headers":[{"headerType":"USER_AUTH"}]},
        "ptrackingUrl":{"baseUrl":"https://www.youtube.com/ptracking?x=1"}}}""")

    @Test fun parsesTheNestedEndpointsYouTubeActuallySends() {
        val (playback, watchtime) = StreamResponse.playbackTracking(realShape)
        assertTrue(playback!!.startsWith("https://s.youtube.com/api/stats/playback?"))
        assertTrue(watchtime!!.startsWith("https://s.youtube.com/api/stats/watchtime?"))
        assertEquals(null to null, StreamResponse.playbackTracking(JSONObject("{}")))
    }

    @Test fun reportsBothPingsSignedInWithOneNonce() {
        val seen = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            seen += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(204).message("ok").body("".toByteArray().toResponseBody()).build()
        }).build()
        val ok = kotlinx.coroutines.runBlocking {
            WatchReporter(client, { mapOf("Cookie" to "SAPISID=x", "Authorization" to "SAPISIDHASH 1_2") },
                { StreamResponse.playbackTracking(realShape) }, "UA-under-test").report("abcdefghijk", 31.6, 211.0, itag = 251)
        }
        assertTrue(ok)
        assertEquals(listOf("/api/stats/playback", "/api/stats/watchtime"), seen.map { it.url.encodedPath })
        val nonces = seen.map { it.url.queryParameter("cpn") }
        assertTrue(nonces[0]!!.length == 16 && nonces[0] == nonces[1])
        seen.forEach {
            assertEquals("UA-under-test", it.header("User-Agent")); assertEquals("SAPISIDHASH 1_2", it.header("Authorization")); assertEquals("2", it.url.queryParameter("ver"))
            assertEquals("31.600", it.url.queryParameter("cmt")); assertEquals("251", it.url.queryParameter("fmt"))
        }
        assertEquals("0", seen[1].url.queryParameter("st")); assertEquals("31.600", seen[1].url.queryParameter("et"))
        assertNull(seen[0].url.queryParameter("st"))
    }

    @Test fun guestsNeverReport() {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { calls++; throw AssertionError("must not call") }).build()
        assertFalse(kotlinx.coroutines.runBlocking { WatchReporter(client, { null }, { error("not asked") }, "UA").report("abcdefghijk", 40.0, 200.0) })
        assertEquals(0, calls)
    }
}
