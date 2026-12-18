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
        val bytes = http.newCall(Request.Builder().url(ArtworkSizing.sized(url, 1200)).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val body = r.body ?: return null
            if (body.contentLength() > MAX_BYTES) return null
            body.byteStream().use { it.readBounded(MAX_BYTES) }
        }
        return finish(bytes, dir, id, valid)
    }

    suspend fun saveCancellable(http: OkHttpClient, url: String, dir: File, id: String, valid: (ByteArray) -> Boolean): File? {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        val bytes = http.newCall(Request.Builder().url(ArtworkSizing.sized(url, 1200)).build()).awaitResponse().use { r ->
            if (!r.isSuccessful) return null
            val body = r.body ?: return null
            if (body.contentLength() > MAX_BYTES) return null
            body.byteStream().use { it.readBounded(MAX_BYTES) }
        }
        return finish(bytes, dir, id, valid)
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
