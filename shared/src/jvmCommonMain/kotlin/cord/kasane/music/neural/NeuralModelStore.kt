package cord.kasane.music.neural

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Downloads, verifies, enables/disables and deletes one [NeuralModelPack] in a private directory. Nothing is installed unless
 * every file matches its pinned size and SHA-256; a failed download leaves no partial files behind. Reading an installed pack
 * needs no network, so Offline Only is unaffected. Downloading is an explicit user action, never automatic.
 */
class NeuralModelStore(private val client: OkHttpClient, private val root: File, val pack: NeuralModelPack = NeuralModelPack.ESSENTIA_DISCOGS_EFFNET) {
    private val dir get() = File(root, "${pack.id}")
    private val enabledFlag get() = File(dir, ".enabled")

    fun fileOf(file: NeuralModelFile) = File(dir, file.name)
    fun isInstalled(): Boolean = pack.files.all { fileOf(it).let { f -> f.isFile && f.length() == it.sizeBytes } }
    fun isEnabled(): Boolean = isInstalled() && enabledFlag.exists()
    fun setEnabled(enabled: Boolean) { if (enabled && isInstalled()) enabledFlag.createNewFile() else enabledFlag.delete() }
    fun installedBytes(): Long = if (dir.isDirectory) dir.listFiles().orEmpty().filter { it.isFile }.sumOf { it.length() } else 0L

    /** Re-checks every installed file against its checksum (about 20.8 MB for Discogs-EffNet). */
    suspend fun verifyInstalled(): Boolean = withContext(Dispatchers.IO) { isInstalled() && pack.files.all { sha256(fileOf(it)) == it.sha256 } }

    /** Downloads every file; throws [IOException] (and installs nothing) on a network error, size or checksum mismatch. */
    suspend fun download(onProgress: (doneBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        val staging = File(root, "${pack.id}.part").apply { deleteRecursively(); mkdirs() }
        try {
            var done = 0L
            for (file in pack.files) {
                val target = File(staging, file.name)
                client.newCall(Request.Builder().url(file.url).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("${file.name}: HTTP ${response.code}")
                    val body = response.body ?: throw IOException("${file.name}: empty response")
                    target.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer); if (n < 0) break
                                out.write(buffer, 0, n); done += n; onProgress(done, pack.totalBytes)
                                if (target.length() > file.sizeBytes) throw IOException("${file.name}: larger than expected")
                            }
                        }
                    }
                }
                if (target.length() != file.sizeBytes) throw IOException("${file.name}: size ${target.length()} != ${file.sizeBytes}")
                if (sha256(target) != file.sha256) throw IOException("${file.name}: checksum mismatch")
            }
            dir.deleteRecursively()
            if (!staging.renameTo(dir)) throw IOException("could not install the model pack")
        } finally { staging.deleteRecursively() }
    }

    /** Removes the weights and the enabled flag; cached neural results are the cache's business (keyed by pack version). */
    fun delete() { dir.deleteRecursively(); File(root, "${pack.id}.part").deleteRecursively() }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(64 * 1024); while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
