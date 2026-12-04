package cord.kasane.music.scrobble

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Generic webhook submitter: one JSON POST per event to a user-supplied URL. The simplest
 * possible contract for self-hosted collectors — documented in docs/MANUAL_ACCEPTANCE §6.5:
 *   {"type":"now-playing"|"scrobble","tracks":[{"artist","title","album","duration_ms","played_at"}]}
 * Optional bearer token in the Authorization header when the server wants one.
 */
class WebhookScrobbler(
    private val http: OkHttpClient,
    private val url: String,
    private val token: String = "",
) : ScrobbleSubmitter {
    override val service = ScrobbleService.CUSTOM

    override suspend fun nowPlaying(track: ScrobbleTrack): Boolean = post("now-playing", listOf(track))
    override suspend fun scrobble(tracks: List<ScrobbleTrack>): Boolean = post("scrobble", tracks)

    private suspend fun post(type: String, tracks: List<ScrobbleTrack>): Boolean = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("type", type)
            put("tracks", buildJsonArray {
                tracks.forEach { t ->
                    add(buildJsonObject {
                        put("artist", t.artist)
                        put("title", t.title)
                        t.album?.let { put("album", it) }
                        if (t.durationSec > 0) put("duration_ms", t.durationSec * 1000)
                        put("played_at", t.playedAtEpochSec)
                    })
                }
            })
        }.toString()
        runCatching {
            val builder = Request.Builder().url(url)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
            http.newCall(builder.build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }
}
