package cord.kasane.music.provider

import cord.kasane.music.io.readBounded
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/** Decode before publishing; never destroy a usable offline cover on a failed replacement. */
object ArtworkDownload {
    const val MAX_BYTES = 8 * 1024 * 1024
    fun save(http: OkHttpClient, url: String, dir: File, id: String, valid: (ByteArray) -> Boolean): File? {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        for (candidate in ArtworkSizing.candidates(url, 1200)) {
            val bytes = http.newCall(Request.Builder().url(candidate).build()).execute().use { r ->
                if (!r.isSuccessful) null
                else r.body?.takeIf { it.contentLength() <= MAX_BYTES }?.byteStream()?.use { it.readBounded(MAX_BYTES) }
            } ?: continue
            finish(bytes, dir, id, valid)?.let { return it }
        }
        return null
    }

    suspend fun saveCancellable(http: OkHttpClient, url: String, dir: File, id: String, valid: (ByteArray) -> Boolean): File? {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        for (candidate in ArtworkSizing.candidates(url, 1200)) {
            val bytes = http.newCall(Request.Builder().url(candidate).build()).awaitResponse().use { r ->
                if (!r.isSuccessful) null
                else r.body?.takeIf { it.contentLength() <= MAX_BYTES }?.byteStream()?.use { it.readBounded(MAX_BYTES) }
            } ?: continue
            finish(bytes, dir, id, valid)?.let { return it }
        }
        return null
    }

    private fun finish(bytes: ByteArray, dir: File, id: String, valid: (ByteArray) -> Boolean): File? {
        if (bytes.size > MAX_BYTES || !valid(bytes)) return null
        dir.mkdirs()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }
        val file = File(dir, "$id-$hash.img")
        if (!file.exists()) {
            val temp = File.createTempFile("art-", ".part", dir)
            try { temp.writeBytes(bytes); check(temp.renameTo(file)) } finally { temp.delete() }
        }
        return file
    }
}
