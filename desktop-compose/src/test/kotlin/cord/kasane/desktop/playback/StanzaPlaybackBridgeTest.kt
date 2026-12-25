package cord.kasane.desktop.playback

import cord.kasane.music.model.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StanzaPlaybackBridgeTest {
    private val client = OkHttpClient()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    @Test fun stateAndControlsRoundTripOnLoopback() {
        var playing = false
        var posMs = 12_340L
        var speed = 1.0
        var loaded: Track? = Track("dQw4w9WgXcQ", "Bed Chem", "Sabrina Carpenter", durationSeconds = 171.0)
        StanzaPlaybackBridge(
            port = 0,
            stateProvider = {
                StanzaBridgeState(
                    trackId = loaded?.id,
                    title = loaded?.title,
                    artist = loaded?.artist,
                    durationMs = ((loaded?.durationSeconds ?: 0.0) * 1000).toLong(),
                    positionMs = posMs,
                    isPlaying = playing,
                    speed = speed,
                )
            },
            onPlay = { playing = true },
            onPause = { playing = false },
            onToggle = { playing = !playing },
            onSeekMs = { posMs = it },
            onSpeed = { speed = it },
            onLoad = { loaded = it; posMs = 0L; playing = true },
        ).use { bridge ->
            bridge.start()
            val base = "http://127.0.0.1:${bridge.boundPort}"

            val initial = client.newCall(Request.Builder().url("$base/v1/state").build()).execute().use { r ->
                assertEquals(200, r.code)
                Json.parseToJsonElement(r.body!!.string()).jsonObject
            }
            assertEquals("dQw4w9WgXcQ", initial["trackId"]!!.jsonPrimitive.content)
            assertEquals(12_340L, initial["positionMs"]!!.jsonPrimitive.long)

            val afterSeek = client.newCall(
                Request.Builder().url("$base/v1/control")
                    .post("""{"action":"seek","positionMs":45000}""".toRequestBody(jsonType)).build(),
            ).execute().use { r ->
                assertEquals(200, r.code)
                Json.parseToJsonElement(r.body!!.string()).jsonObject
            }
            assertEquals(45_000L, afterSeek["positionMs"]!!.jsonPrimitive.long)

            val afterSpeed = client.newCall(
                Request.Builder().url("$base/v1/control")
                    .post("""{"action":"speed","speed":0.75}""".toRequestBody(jsonType)).build(),
            ).execute().use { r ->
                assertEquals(200, r.code)
                Json.parseToJsonElement(r.body!!.string()).jsonObject
            }
            assertEquals(0.75, afterSpeed["speed"]!!.jsonPrimitive.double)

            val afterLoad = client.newCall(
                Request.Builder().url("$base/v1/control")
                    .post("""{"action":"load","trackId":"kasane00001","title":"New","artist":"Art","durationMs":90000}""".toRequestBody(jsonType)).build(),
            ).execute().use { r ->
                assertEquals(200, r.code)
                Json.parseToJsonElement(r.body!!.string()).jsonObject
            }
            assertEquals("kasane00001", afterLoad["trackId"]!!.jsonPrimitive.content)
            assertTrue(afterLoad["isPlaying"]!!.jsonPrimitive.boolean)
        }
    }

    @Test fun rejectsNonLoopbackOriginAndInvalidTrackId() {
        StanzaPlaybackBridge(
            port = 0,
            stateProvider = { StanzaBridgeState() },
            onPlay = {},
            onPause = {},
            onToggle = {},
            onSeekMs = {},
            onSpeed = {},
            onLoad = {},
        ).use { bridge ->
            bridge.start()
            val base = "http://127.0.0.1:${bridge.boundPort}"

            val forbidden = client.newCall(
                Request.Builder().url("$base/v1/state")
                    .header("Origin", "https://evil.example").build(),
            ).execute().use { it.code }
            assertEquals(403, forbidden)

            val badLoad = client.newCall(
                Request.Builder().url("$base/v1/control")
                    .post("""{"action":"load","trackId":"bad"}""".toRequestBody(jsonType)).build(),
            ).execute().use { it.code }
            assertEquals(400, badLoad)
        }
    }
}
