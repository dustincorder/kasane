package cord.kasane.music.playback

import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.SecureRandom

/**
 * Tells YouTube Music that a play counted, so it lands in the signed-in account's history on every device.
 * Sends the two `playbackTracking` pings (playback, then watchtime) with one client playback nonce and the
 * account's signed-in headers; without them YouTube accepts the request but attributes it to nobody.
 * Guests never report. Network calls are blocking; call from an IO dispatcher.
 */
class WatchReporter(
    private val client: OkHttpClient,
    private val signedInHeaders: () -> Map<String, String>?,
    private val tracking: suspend (videoId: String) -> Pair<String?, String?>,
    private val log: (String) -> Unit = {},
) {
    /** True when both pings were accepted. */
    suspend fun report(videoId: String, positionSec: Double, durationSec: Double, itag: Int = 0): Boolean {
        val headers = signedInHeaders() ?: return false
        val (playbackUrl, watchtimeUrl) = runCatching { tracking(videoId) }.getOrElse { log("watch-report tracking failed: ${it.javaClass.simpleName}"); return false }
        val cpn = nonce()
        var ok = playbackUrl != null || watchtimeUrl != null
        for ((name, template, watch) in listOf(Triple("playback", playbackUrl, false), Triple("watchtime", watchtimeUrl, true))) {
            template ?: continue
            val url = WatchReport.url(template, positionSec, durationSec, fmt = itag, cpn = cpn, watchtime = watch, client = "WEB_REMIX") ?: continue
            val request = Request.Builder().url(url).get().apply {
                header("User-Agent", USER_AGENT)
                header("Origin", "https://music.youtube.com")
                header("Referer", "https://music.youtube.com/")
                headers.forEach { (k, v) -> header(k, v) }
            }.build()
            val code = runCatching { client.newCall(request).execute().use { it.code } }.getOrDefault(-1)
            log("watch-report $name status=$code")
            if (code !in 200..299) ok = false
        }
        return ok
    }

    private fun nonce(): String = buildString { repeat(16) { append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]) } }

    private companion object {
        const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        const val USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        val RANDOM = SecureRandom()
    }
}
