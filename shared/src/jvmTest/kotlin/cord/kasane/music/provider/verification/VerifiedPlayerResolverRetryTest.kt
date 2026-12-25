package cord.kasane.music.provider.verification

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VerifiedPlayerResolverRetryTest {
    private val videoId = "abcdefghij1"

    private fun stubRuntime() = object : VerificationRuntime {
        override val userAgent = "TestUA/1.0"
        override suspend fun call(method: String, args: JSONArray): Any? = when (method) {
            "protocol" -> VerifiedPlayerResolver.PROTOCOL
            "loadPlayer" -> null
            "attest" -> "snapshot-ok"
            "integrity" -> null
            "decipher" -> JSONObject()
            "mint" -> "potoken-ok"
            else -> null
        }
    }

    private fun jsonResponse(request: okhttp3.Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    private fun validPlayerJson(): String = JSONObject()
        .put("videoDetails", JSONObject().put("videoId", videoId))
        .put("playabilityStatus", JSONObject().put("status", "OK"))
        .put("streamingData", JSONObject().put("adaptiveFormats", JSONArray().put(
            JSONObject()
                .put("itag", 140)
                .put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"")
                .put("contentLength", "123456")
                .put("url", "https://rr1---sn-test.googlevideo.com/videoplayback?expire=9999999999")
        )))
        .toString()

    @Test fun `transient IOException on player POST retries once and succeeds`() = runTest {
        val playerAttempts = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when {
                req.url.encodedPath == "/iframe_api" ->
                    jsonResponse(req, 200, "https://www.youtube.com/s/player/abcdef12/player_es6.vflset/en_US/base.js")
                req.url.encodedPath.endsWith("/base.js") ->
                    jsonResponse(req, 200, "var x={signatureTimestamp:20001};")
                req.url.encodedPath.endsWith("/Create") ->
                    jsonResponse(req, 200, "[\"challenge\"]")
                req.url.encodedPath.endsWith("/GenerateIT") ->
                    jsonResponse(req, 200, "[\"itoken\",3600]")
                req.url.encodedPath == "/youtubei/v1/player" -> {
                    if (playerAttempts.incrementAndGet() == 1) {
                        throw SocketTimeoutException("read timed out")
                    }
                    jsonResponse(req, 200, validPlayerJson())
                }
                else -> jsonResponse(req, 404, "{}")
            }
        }.build()

        val resolver = VerifiedPlayerResolver(client, stubRuntime())
        val result = resolver.resolve(videoId)
        assertIs<VerifiedResult.Verified>(result)
        assertEquals(2, playerAttempts.get())
    }

    @Test fun `HTTP 403 on player POST does not retry`() = runTest {
        val playerAttempts = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when {
                req.url.encodedPath == "/iframe_api" ->
                    jsonResponse(req, 200, "https://www.youtube.com/s/player/abcdef12/player_es6.vflset/en_US/base.js")
                req.url.encodedPath.endsWith("/base.js") ->
                    jsonResponse(req, 200, "var x={signatureTimestamp:20001};")
                req.url.encodedPath.endsWith("/Create") ->
                    jsonResponse(req, 200, "[\"challenge\"]")
                req.url.encodedPath.endsWith("/GenerateIT") ->
                    jsonResponse(req, 200, "[\"itoken\",3600]")
                req.url.encodedPath == "/youtubei/v1/player" -> {
                    playerAttempts.incrementAndGet()
                    jsonResponse(req, 403, "{}")
                }
                else -> jsonResponse(req, 404, "{}")
            }
        }.build()

        val resolver = VerifiedPlayerResolver(client, stubRuntime())
        val result = resolver.resolve(videoId)
        assertIs<VerifiedResult.Unavailable>(result)
        assertEquals(1, playerAttempts.get())
        assertTrue(result.reason.contains("HTTP 403"))
    }
}
