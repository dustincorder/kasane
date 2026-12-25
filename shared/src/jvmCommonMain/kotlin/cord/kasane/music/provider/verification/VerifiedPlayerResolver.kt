package cord.kasane.music.provider.verification

import cord.kasane.music.provider.ClientProfile
import cord.kasane.music.provider.ResolvedAudioStream
import cord.kasane.music.provider.StreamResponse
import cord.kasane.music.provider.awaitResponse
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** A browser engine that has loaded `kasane-verifier.js`. */
interface VerificationRuntime {
    suspend fun call(method: String, args: JSONArray): Any?

    /** User-Agent of the engine that answers the BotGuard challenge; sent with its Create/GenerateIT requests. */
    val userAgent: String
}

/**
 * Where the verification engine stands; a cold start (browser boot, player-script download)
 * takes tens of seconds, so UI distinguishes "preparing" from "broken". Implementations
 * publish it as a StateFlow; callers may wait for READY before enabling actions.
 */
enum class VerificationReadiness {
    /** No engine running — nothing requested yet or it idled out. */
    IDLE,
    /** Helper/browser is booting or replaying saved runtime state. */
    STARTING,
    /** Answering calls. */
    READY,
    /** The engine could not start (missing WebKitGTK, display, ...); retries may still succeed. */
    UNAVAILABLE,
}

/** Outcome of a verified resolve; platforms map it onto their own stream types. */
sealed interface VerifiedResult {
    class Verified(val audio: ResolvedAudioStream, val clientProfile: String) : VerifiedResult {
        override fun toString() = "Verified(client=$clientProfile, url=[redacted])"
    }
    class Unavailable(val reason: String, val code: String) : VerifiedResult
}

class VerificationException(message: String) : java.io.IOException("YouTube playback verification failed: $message")

/**
 * Anonymous WEB_REMIX playback with a legitimate, video-bound BotGuard proof and
 * the official player-script URL transform. Mirrors
 * `crates/kasane-providers/src/verification.rs` on Linux.
 */
class VerifiedPlayerResolver(
    private val client: OkHttpClient,
    private val runtime: VerificationRuntime,
    private val youtubeBase: String = "https://www.youtube.com",
    private val musicBase: String = "https://music.youtube.com",
    private val now: () -> Long = System::currentTimeMillis,
    /** Signed-in request headers (cookie + SAPISIDHASH), or null when browsing as a guest. */
    private val accountHeaders: () -> Map<String, String>? = { null },
    /** The session's one client identity: same version, region and User-Agent as the catalog requests. */
    private val profile: ClientProfile = ClientProfile.DESKTOP_LINUX,
) {
    private val lock = Mutex()
    private var protocolChecked = false
    private var integrityExpiresAt = 0L
    private var playerId: String? = null
    private var signatureTimestamp = 0L
    private var playerLoadedAt = 0L

    suspend fun resolve(videoId: String): VerifiedResult = withContext(Dispatchers.IO) {
        try {
            lock.withLock {
                try {
                    resolveLocked(videoId, null)
                } catch (e: UnplayableException) {
                    // Age-restricted and account-only tracks: repeat the verified
                    // request with the signed-in session instead of failing.
                    val headers = accountHeaders()
                    if (e.status !in ACCOUNT_STATUSES || headers == null) throw e
                    resolveLocked(videoId, headers)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: UnplayableException) {
            VerifiedResult.Unavailable(e.message.orEmpty(), e.status)
        } catch (e: java.io.IOException) {
            VerifiedResult.Unavailable(e.message ?: "YouTube playback verification failed.", "VERIFICATION_FAILED")
        } catch (e: org.json.JSONException) {
            VerifiedResult.Unavailable("YouTube playback verification failed: invalid response", "VERIFICATION_FAILED")
        }
    }

    private suspend fun resolveLocked(videoId: String, account: Map<String, String>?): VerifiedResult {
        if (!protocolChecked) {
            if ((runtime.call("protocol", JSONArray()) as? Number)?.toInt() != PROTOCOL) throw VerificationException("verification runtime version mismatch")
            protocolChecked = true
        }
        val sts = ensurePlayer()
        ensureIntegrity()
        val root = post("$musicBase/youtubei/v1/player?prettyPrint=false", JSONObject()
            .put("videoId", videoId)
            .put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB_REMIX")
                .put("clientVersion", profile.clientVersion).put("hl", "en").put("gl", profile.region)
                .put("userAgent", profile.userAgent).put("platform", profile.platform).put("osName", profile.osName)))
            .put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject().put("signatureTimestamp", sts))),
            mapOf("X-YouTube-Client-Name" to ClientProfile.WEB_REMIX_CLIENT_ID, "X-YouTube-Client-Version" to profile.clientVersion,
                "Origin" to "https://music.youtube.com", "User-Agent" to profile.userAgent) +
                account.orEmpty(),
            "player") as JSONObject
        val format = selectAudioFormat(root, videoId)
        val n = format.url.queryParameter("n")
        val prepared = if (n == null && format.signature == null) JSONObject() else
            runtime.call("decipher", JSONArray().put(n ?: JSONObject.NULL).put(format.signatureParam).put(format.signature ?: JSONObject.NULL)) as? JSONObject
                ?: throw VerificationException("player script returned no result")
        val token = (runtime.call("mint", JSONArray().put(videoId)) as? String)?.takeIf { it.isNotEmpty() }
            ?: throw VerificationException("BotGuard returned no proof")
        val url = applyVerification(format, prepared, token)
        val expires = url.queryParameter("expire")?.toLongOrNull()?.times(1000) ?: (now() + 5 * 60 * 60 * 1000)
        val (stats, watchtime) = StreamResponse.playbackTracking(root)
        return VerifiedResult.Verified(ResolvedAudioStream(url.toString(), format.itag, format.mimeType, expires, format.contentLength,
            playbackStatsUrl = stats, watchtimeUrl = watchtime), PROFILE)
    }

    private suspend fun ensurePlayer(): Long {
        if (playerId != null && now() - playerLoadedAt < PLAYER_REFRESH_MS) return signatureTimestamp
        val id = playerId(get("$youtubeBase/iframe_api", 1L shl 20)) ?: throw VerificationException("player version not found")
        if (id == playerId) { playerLoadedAt = now(); return signatureTimestamp }
        val source = get("$youtubeBase/s/player/$id/player_es6.vflset/en_US/base.js", MAX_PLAYER_JS_BYTES)
        val sts = signatureTimestamp(source) ?: throw VerificationException("player script is not supported")
        runtime.call("loadPlayer", JSONArray().put(source))
        playerId = id; signatureTimestamp = sts; playerLoadedAt = now()
        return sts
    }

    private suspend fun ensureIntegrity() {
        if (now() < integrityExpiresAt) return
        integrityExpiresAt = 0L
        val challenge = waa("Create", JSONArray().put(REQUEST_KEY))
        val snapshot = (runtime.call("attest", JSONArray().put(challenge)) as? String)?.takeIf { it.isNotEmpty() }
            ?: throw VerificationException("BotGuard produced no response")
        val issued = waa("GenerateIT", JSONArray().put(REQUEST_KEY).put(snapshot)) as? JSONArray
            ?: throw VerificationException("integrity token was not issued")
        val token = issued.optString(0).takeIf { it.isNotEmpty() && !issued.isNull(0) }
            ?: throw VerificationException("integrity token was not issued")
        val ttlSeconds = issued.optLong(1)
        if (ttlSeconds * 1000 <= INTEGRITY_MARGIN_MS) throw VerificationException("integrity token expires too soon")
        runtime.call("integrity", JSONArray().put(token))
        integrityExpiresAt = now() + ttlSeconds * 1000 - INTEGRITY_MARGIN_MS
    }

    private suspend fun waa(method: String, body: JSONArray): Any = post("$youtubeBase/api/jnn/v1/$method", body,
        mapOf("User-Agent" to runtime.userAgent, "X-Goog-Api-Key" to WAA_API_KEY, "X-User-Agent" to "grpc-web-javascript/0.1"), "BotGuard $method",
        "application/json+protobuf")

    private suspend fun post(url: String, body: Any, headers: Map<String, String>, what: String, type: String = "application/json"): Any {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
            .post(body.toString().toRequestBody(type.toMediaType())).build()
        var lastError: java.io.IOException? = null
        var text: String? = null
        for (attempt in 0..1) {
            try {
                text = client.newCall(request).awaitResponse().use { response ->
                    if (!response.isSuccessful) throw VerificationException("$what returned HTTP ${response.code}")
                    response.body?.string() ?: throw VerificationException("empty $what response")
                }
                break
            } catch (e: VerificationException) { throw e
            } catch (e: java.io.IOException) {
                kotlin.coroutines.coroutineContext.ensureActive()
                lastError = e
                if (attempt == 0 && e.message?.contains("Offline Only", ignoreCase = true) != true) {
                    kotlinx.coroutines.delay(250)
                    continue
                }
                throw VerificationException("could not reach YouTube ($what: ${e.javaClass.simpleName})")
            }
        }
        return org.json.JSONTokener(text ?: throw VerificationException("could not reach YouTube ($what: ${lastError?.javaClass?.simpleName ?: "IOException"})")).nextValue()
    }

    private suspend fun get(url: String, limit: Long): String {
        val request = Request.Builder().url(url).build()
        for (attempt in 0..1) {
            try {
                return client.newCall(request).awaitResponse().use { response ->
                    if (!response.isSuccessful) throw VerificationException("YouTube player download returned HTTP ${response.code}")
                    val source = response.body?.source() ?: throw VerificationException("empty YouTube player")
                    source.request(limit + 1)
                    if (source.buffer.size > limit) throw VerificationException("YouTube player is too large")
                    source.readUtf8()
                }
            } catch (e: VerificationException) { throw e
            } catch (e: java.io.IOException) {
                kotlin.coroutines.coroutineContext.ensureActive()
                if (attempt == 0 && e.message?.contains("Offline Only", ignoreCase = true) != true) {
                    kotlinx.coroutines.delay(250)
                    continue
                }
                throw VerificationException("could not download the YouTube player (${e.javaClass.simpleName})")
            }
        }
        throw VerificationException("could not download the YouTube player (IOException)")
    }

    private val ACCOUNT_STATUSES = setOf("LOGIN_REQUIRED", "AGE_CHECK_REQUIRED", "AGE_VERIFICATION_REQUIRED")

    class UnplayableException(val status: String, reason: String) : Exception("Unplayable ($status): $reason")

    class AudioFormat(val url: okhttp3.HttpUrl, val signature: String?, val signatureParam: String, val mimeType: String, val contentLength: Long, val itag: Int = AUDIO_ITAG)

    companion object {
        const val PROFILE = "WEB_REMIX_VERIFIED"
        const val PROTOCOL = 1
        const val WEB_REMIX_VERSION = ClientProfile.WEB_REMIX_VERSION
        private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        private const val WAA_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
        private const val AUDIO_ITAG = 140
        private val AUDIO_ITAGS = listOf(140, 139, 251, 250, 249)
        private const val PLAYER_REFRESH_MS = 6L * 60 * 60 * 1000
        private const val INTEGRITY_MARGIN_MS = 10L * 60 * 1000
        private const val MAX_PLAYER_JS_BYTES = 8L * 1024 * 1024

        fun playerId(iframeApi: String): String? {
            val match = Regex("""player\\?/([0-9a-fA-F]{8})\\?/""").find(iframeApi) ?: return null
            return match.groupValues[1]
        }

        fun signatureTimestamp(source: String): Long? =
            Regex("""signatureTimestamp["']?\s*[:=]\s*(\d+)""").find(source)?.groupValues?.get(1)?.toLongOrNull()

        fun selectAudioFormat(root: JSONObject, videoId: String): AudioFormat {
            val returned = root.optJSONObject("videoDetails")?.optString("videoId").orEmpty()
            if (returned.isNotEmpty() && returned != videoId) throw VerificationException("player returned a different video")
            val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
            if (status != "OK") throw UnplayableException(status.ifEmpty { "UNKNOWN" },
                root.optJSONObject("playabilityStatus")?.optString("reason").orEmpty().ifEmpty { "no reason given" })
            val formats = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: JSONArray()
            val all = (0 until formats.length()).map { formats.getJSONObject(it) }
                .filter { it.optString("mimeType").startsWith("audio/") }
            val format = AUDIO_ITAGS.firstNotNullOfOrNull { itag -> all.firstOrNull { it.optInt("itag") == itag } }
                ?: throw VerificationException("no supported audio format in the player response")
            val direct = format.optString("url").takeIf { it.isNotEmpty() }
            var signature: String? = null
            var signatureParam = "sig"
            val raw = direct ?: run {
                val cipher = (format.optString("signatureCipher").ifEmpty { format.optString("cipher") }).takeIf { it.isNotEmpty() }
                    ?: throw VerificationException("audio format has no URL")
                val fields = "https://cipher.invalid/?$cipher".toHttpUrl()
                signature = fields.queryParameter("s") ?: throw VerificationException("invalid signature cipher")
                signatureParam = fields.queryParameter("sp") ?: "signature"
                fields.queryParameter("url") ?: throw VerificationException("invalid signature cipher")
            }
            val url = raw.toHttpUrlOrNull() ?: throw VerificationException("invalid audio URL")
            if (!url.isHttps || !url.host.endsWith(".googlevideo.com")) throw VerificationException("unexpected audio host")
            return AudioFormat(url, signature, signatureParam,
                format.optString("mimeType").substringBefore(';').trim().ifEmpty { "audio/mp4" },
                format.optString("contentLength").toLongOrNull() ?: -1L, format.optInt("itag"))
        }

        internal fun applyVerification(format: AudioFormat, prepared: JSONObject, token: String): okhttp3.HttpUrl {
            val builder = format.url.newBuilder()
            if (format.signature != null) {
                val sig = prepared.optString("sig").takeIf { it.isNotEmpty() && !prepared.isNull("sig") }
                    ?: throw VerificationException("player script did not produce a signature")
                builder.setQueryParameter(format.signatureParam, sig)
            }
            if (format.url.queryParameter("n") != null) {
                val n = prepared.optString("n").takeIf { it.isNotEmpty() && !prepared.isNull("n") }
                    ?: throw VerificationException("player script did not transform the URL")
                builder.setQueryParameter("n", n)
            }
            return builder.setQueryParameter("pot", token).build()
        }
    }
}
