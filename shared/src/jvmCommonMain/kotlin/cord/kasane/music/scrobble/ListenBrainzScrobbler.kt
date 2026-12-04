package cord.kasane.music.scrobble

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * ListenBrainz `submit-listens`: one user token in the Authorization header,
 * `playing_now` for now-playing, `single` listens for scrobbles (≤1000 per call —
 * the queue never approaches it).
 */
class ListenBrainzScrobbler(
    private val http: OkHttpClient,
    private val userToken: String,
    private val api: String = API,
) : ScrobbleSubmitter {
    override val service = ScrobbleService.LISTENBRAINZ

    override suspend fun nowPlaying(track: ScrobbleTrack): Boolean =
        submit("playing_now", listOf(track))

    override suspend fun scrobble(tracks: List<ScrobbleTrack>): Boolean =
        submit("single", tracks)

    private suspend fun submit(listenType: String, tracks: List<ScrobbleTrack>): Boolean =
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject {
                put("listen_type", listenType)
                put("payload", buildJsonArray {
                    tracks.forEach { t ->
                        add(buildJsonObject {
                            if (listenType == "single") put("listened_at", t.playedAtEpochSec)
                            putJsonObject("track_metadata") {
                                put("artist_name", t.artist)
                                put("track_name", t.title)
                                t.album?.let { put("release_name", it) }
                                if (t.durationSec > 0) putJsonObject("additional_info") {
                                    put("duration_ms", t.durationSec * 1000)
                                }
                            }
                        })
                    }
                })
            }.toString()
            runCatching {
                http.newCall(Request.Builder().url(api)
                    .header("Authorization", "Token $userToken")
                    .post(payload.toRequestBody(JSON)).build()).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

    companion object {
        const val API = "https://api.listenbrainz.org/1/submit-listens"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val json = Json { ignoreUnknownKeys = true }

        /** `validate-token` — the Settings "check" for a pasted ListenBrainz user token. */
        suspend fun validateToken(http: OkHttpClient, userToken: String): Boolean =
            withContext(Dispatchers.IO) {
                runCatching {
                    http.newCall(Request.Builder()
                        .url("https://api.listenbrainz.org/1/validate-token")
                        .header("Authorization", "Token $userToken").get().build())
                        .execute().use { r ->
                            r.isSuccessful && (r.body?.string()?.let { text ->
                                json.parseToJsonElement(text).jsonObject["valid"]?.jsonPrimitive?.booleanOrNull
                            } == true)
                        }
                }.getOrDefault(false)
            }
    }
}
