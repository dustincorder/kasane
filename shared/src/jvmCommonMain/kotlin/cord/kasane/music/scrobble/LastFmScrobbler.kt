package cord.kasane.music.scrobble

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest

/**
 * Last.fm AudioScrobbler 2.0 (ws.audioscrobbler.com): signed form POSTs —
 * `track.updateNowPlaying` / `track.scrobble` (≤50 per call) under a session from
 * `auth.getMobileSession`. [apiKey]/[apiSecret] come from the user's registered API account,
 * never hard-coded.
 */
class LastFmScrobbler(
    private val http: OkHttpClient,
    private val apiKey: String,
    private val apiSecret: String,
    private val sessionKey: String,
    private val api: String = API,
) : ScrobbleSubmitter {
    override val service = ScrobbleService.LASTFM

    override suspend fun nowPlaying(track: ScrobbleTrack): Boolean = call(buildMap {
        put("method", "track.updateNowPlaying")
        put("artist", track.artist); put("track", track.title)
        track.album?.let { put("album", it) }
        if (track.durationSec > 0) put("duration", track.durationSec.toString())
    })

    override suspend fun scrobble(tracks: List<ScrobbleTrack>): Boolean =
        tracks.chunked(MAX_PER_CALL).all { batch ->
            call(buildMap {
                put("method", "track.scrobble")
                batch.forEachIndexed { i, t ->
                    put("artist[$i]", t.artist); put("track[$i]", t.title)
                    put("timestamp[$i]", t.playedAtEpochSec.toString())
                    t.album?.let { put("album[$i]", it) }
                    if (t.durationSec > 0) put("duration[$i]", t.durationSec.toString())
                }
            })
        }

    /** Signed API call: success = HTTP 200 without an error body. */
    private suspend fun call(params: Map<String, String>): Boolean = withContext(Dispatchers.IO) {
        val signed = params + mapOf("api_key" to apiKey, "sk" to sessionKey, "format" to "json")
        val body = FormBody.Builder().apply {
            signed.forEach { (k, v) -> add(k, v) }
            add("api_sig", sign(signed - "format"))
        }.build()
        val request = Request.Builder().url(api).post(body).build()
        runCatching {
            http.newCall(request).execute().use { r ->
                r.isSuccessful && r.body?.string()?.contains("\"error\"") != true
            }
        }.getOrDefault(false)
    }

    /**
     * Session validity probe. Last.fm validates required parameters BEFORE auth, so an
     * empty-params call can't tell a dead session from a live one — the probe must send
     * syntactically valid dummy params. Auth errors then surface as 9 (dead session),
     * 10 (bad API key) or 4 (auth failed). The success path writes a now-playing entry
     * for a clearly-marked nonexistent track — transient by design (now-playing never
     * enters the scrobble history and expires within minutes), and it only happens when
     * the user explicitly asks for the test. Network failure is the third state.
     */
    suspend fun probe(): ProbeResult = withContext(Dispatchers.IO) {
        val params = mapOf("method" to "track.updateNowPlaying",
            "artist" to "Kasane connection test", "track" to "probe - not a real track")
        val signed = params + mapOf("api_key" to apiKey, "sk" to sessionKey, "format" to "json")
        val body = FormBody.Builder().apply {
            signed.forEach { (k, v) -> add(k, v) }
            add("api_sig", sign(signed - "format"))
        }.build()
        runCatching {
            http.newCall(Request.Builder().url(api).post(body).build()).execute().use { r ->
                val text = r.body?.string().orEmpty()
                when (Regex("\"error\":(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()) {
                    9, 10, 4 -> ProbeResult.SESSION_INVALID
                    // lfm status ok carries no error code — the session genuinely works
                    null -> if (text.contains("nowplaying")) ProbeResult.VALID else ProbeResult.SESSION_INVALID
                    else -> ProbeResult.SESSION_INVALID
                }
            }
        }.getOrDefault(ProbeResult.UNREACHABLE)
    }

    enum class ProbeResult { VALID, SESSION_INVALID, UNREACHABLE }

    /** api_sig = MD5 of sorted name+value pairs (no delimiters) + the shared secret. */
    internal fun sign(params: Map<String, String>): String {
        val material = params.toSortedMap().entries.joinToString("") { (k, v) -> k + v } + apiSecret
        return MessageDigest.getInstance("MD5").digest(material.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val API = "https://ws.audioscrobbler.com/2.0/"
        const val MAX_PER_CALL = 50
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Username/password → a session key (`auth.getMobileSession`). Returns the key, or null on
         * bad credentials/network. The password crosses only inside this HTTPS POST.
         */
        suspend fun signIn(http: OkHttpClient, apiKey: String, apiSecret: String,
            username: String, password: String): String? = withContext(Dispatchers.IO) {
            val params = sortedMapOf(
                "method" to "auth.getMobileSession", "username" to username,
                "password" to password, "api_key" to apiKey)
            val material = params.entries.joinToString("") { (k, v) -> k + v } + apiSecret
            val sig = MessageDigest.getInstance("MD5").digest(material.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val body = FormBody.Builder().apply {
                params.forEach { (k, v) -> add(k, v) }
                add("api_sig", sig); add("format", "json")
            }.build()
            runCatching {
                http.newCall(Request.Builder().url(API).post(body).build()).execute().use { r ->
                    if (!r.isSuccessful) return@use null
                    r.body?.string()?.let { text ->
                        json.parseToJsonElement(text).jsonObject["session"]
                            ?.jsonObject?.get("key")?.jsonPrimitive?.content
                    }
                }
            }.getOrNull()
        }
    }
}
