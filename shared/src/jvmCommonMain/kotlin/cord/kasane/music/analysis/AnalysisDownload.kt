package cord.kasane.music.analysis

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Ephemeral bounded look-ahead input. Never persisted, logged, or added to Saved music. */
class AnalysisDownload(private val client: OkHttpClient, private val directory: File) {
    class Source(val url: String, val userAgent: String? = null)
    fun decode(source: Source, cancelled: () -> Boolean, decoder: (File) -> Boolean): Boolean {
        if (cancelled()) return false
        directory.mkdirs()
        val file = File.createTempFile("lookahead-", ".audio", directory)
        try {
            val request = Request.Builder().url(source.url).apply {
                source.userAgent?.let { header("User-Agent", it) }
            }.build()
            val call = client.newCall(request)
            call.timeout().timeout(45, TimeUnit.SECONDS)
            call.execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                val expected = body.contentLength()
                if (expected > MAX_BYTES) return false
                var bytes = 0L
                body.byteStream().use { input -> file.outputStream().use { output ->
                    val block = ByteArray(32768)
                    while (true) {
                        if (cancelled()) { call.cancel(); return false }
                        val n = input.read(block)
                        if (n < 0) break
                        bytes += n
                        if (bytes > MAX_BYTES) { call.cancel(); return false }
                        output.write(block, 0, n)
                    }
                } }
                if (bytes == 0L || (expected >= 0 && bytes != expected)) return false
            }
            return !cancelled() && decoder(file)
        } catch (_: Exception) {
            return false // no exception message: it may contain a signed URL
        } finally { file.delete() }
    }
    companion object { const val MAX_BYTES = 32L * 1024 * 1024 }
}
