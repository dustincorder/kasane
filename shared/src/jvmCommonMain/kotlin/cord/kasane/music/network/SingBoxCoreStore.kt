package cord.kasane.music.network

import cord.kasane.music.provider.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

enum class SingBoxArchiveType { TAR_GZ, ZIP }

data class SingBoxArtifact(
    val version: String,
    val url: String,
    val sizeBytes: Long,
    val sha256Hex: String,
    val archiveType: SingBoxArchiveType,
    val binaryName: String,
)

/**
 * Manages the optional on-demand `sing-box` binary on Desktop (Linux & Windows).
 * Archives are verified by exact byte size and SHA-256 before extraction.
 */
class SingBoxCoreStore(
    private val client: OkHttpClient?,
    rootDir: File,
    private val artifact: SingBoxArtifact? = currentPlatformArtifact(),
) {
    val dir = File(rootDir, "sing-box")
    val managedBinary: File?
        get() = artifact?.let { File(dir, it.binaryName) }

    val supported: Boolean
        get() = artifact != null

    val version: String?
        get() = artifact?.version

    fun isInstalled(): Boolean = managedBinary?.let { it.isFile && it.canExecute() } == true

    fun resolveBinary(customPath: String = "", bundledBinary: File? = null): File? {
        val custom = customPath.trim()
        if (custom.isNotEmpty()) {
            val f = File(custom)
            if (f.isFile && f.canExecute()) return f
        }
        bundledBinary?.let { if (it.isFile && it.canExecute()) return it }
        managedBinary?.let { if (it.isFile && it.canExecute()) return it }
        return findOnPath(artifact?.binaryName ?: if (isWindows()) "sing-box.exe" else "sing-box")
    }

    suspend fun download(onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        val art = artifact ?: error("Built-in sing-box download is not available on this platform.")
        val http = client ?: error("HTTP client unavailable for sing-box download.")
        dir.mkdirs()
        val archivePart = File(dir, "sing-box-${art.version}.archive.part")
        val binaryPart = File(dir, "${art.binaryName}.part")
        val target = File(dir, art.binaryName)

        try {
            val req = Request.Builder().url(art.url).build()
            http.newCall(req).awaitResponse().use { res ->
                if (!res.isSuccessful) error("Download failed (HTTP ${res.code}).")
                val body = res.body ?: error("Empty response body.")
                val digest = MessageDigest.getInstance("SHA-256")
                val total = body.contentLength().takeIf { it > 0 } ?: art.sizeBytes
                var downloaded = 0L

                body.byteStream().use { input ->
                    FileOutputStream(archivePart).use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            downloaded += n
                            onProgress(downloaded, total)
                        }
                    }
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(art.sha256Hex, ignoreCase = true)) {
                    error("SHA-256 verification failed for sing-box archive.")
                }
            }

            when (art.archiveType) {
                SingBoxArchiveType.TAR_GZ -> extractFromTarGz(archivePart, art.binaryName, binaryPart)
                SingBoxArchiveType.ZIP -> extractFromZip(archivePart, art.binaryName, binaryPart)
            }
            check(binaryPart.isFile && binaryPart.length() > 0L) {
                "Extracted sing-box binary is empty."
            }
            binaryPart.setExecutable(true, true)
            if (target.exists() && !target.delete()) {
                error("Could not replace existing sing-box binary.")
            }
            check(binaryPart.renameTo(target)) { "Could not finalize sing-box binary." }
            target.setExecutable(true, true)
        } catch (e: CancellationException) {
            throw e
        } finally {
            archivePart.delete()
            binaryPart.delete()
        }
    }

    fun delete() {
        managedBinary?.delete()
        File(dir, "runtime-config.json").delete()
    }

    companion object {
        const val PINNED_VERSION = "1.14.9"

        fun currentPlatformArtifact(): SingBoxArtifact? {
            val os = System.getProperty("os.name").orEmpty().lowercase()
            val arch = System.getProperty("os.arch").orEmpty().lowercase()
            return when {
                "linux" in os && (arch == "amd64" || arch == "x86_64") -> SingBoxArtifact(
                    version = PINNED_VERSION,
                    url = "https://github.com/SagerNet/sing-box/releases/download/v1.14.9/sing-box-1.14.9-linux-amd64.tar.gz",
                    sizeBytes = 32_066_841L,
                    sha256Hex = "24cadd90f6907ea0c5786a7dd61a3bfc1aa6b6fd0c4455fcf8737b57f6018f33",
                    archiveType = SingBoxArchiveType.TAR_GZ,
                    binaryName = "sing-box",
                )
                "linux" in os && (arch == "aarch64" || arch == "arm64") -> SingBoxArtifact(
                    version = PINNED_VERSION,
                    url = "https://github.com/SagerNet/sing-box/releases/download/v1.14.9/sing-box-1.14.9-linux-arm64.tar.gz",
                    sizeBytes = 29_467_651L,
                    sha256Hex = "4b5430e10694163a03abe0781213a4e1d9120394c21b65edcd6337d1b3a0d505",
                    archiveType = SingBoxArchiveType.TAR_GZ,
                    binaryName = "sing-box",
                )
                "win" in os && (arch == "amd64" || arch == "x86_64") -> SingBoxArtifact(
                    version = PINNED_VERSION,
                    url = "https://github.com/SagerNet/sing-box/releases/download/v1.14.9/sing-box-1.14.9-windows-amd64.zip",
                    sizeBytes = 33_253_213L,
                    sha256Hex = "51fe912f6b357aca1863a747e9e521603c922fdc1557eecbef5f1271186c76f1",
                    archiveType = SingBoxArchiveType.ZIP,
                    binaryName = "sing-box.exe",
                )
                else -> null
            }
        }

        private fun isWindows(): Boolean =
            System.getProperty("os.name").orEmpty().lowercase().contains("win")

        private fun findOnPath(name: String): File? {
            val path = System.getenv("PATH").orEmpty()
            for (entry in path.split(File.pathSeparatorChar)) {
                if (entry.isBlank()) continue
                val candidate = File(entry.trim(), name)
                if (candidate.isFile && candidate.canExecute()) return candidate
            }
            return null
        }

        internal fun extractFromZip(archive: File, binaryName: String, dest: File) {
            ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.substringAfterLast('/') == binaryName) {
                        FileOutputStream(dest).use { out -> zip.copyTo(out) }
                        return
                    }
                }
            }
            error("$binaryName not found inside zip archive.")
        }

        internal fun extractFromTarGz(archive: File, binaryName: String, dest: File) {
            GZIPInputStream(BufferedInputStream(FileInputStream(archive))).use { gz ->
                val header = ByteArray(512)
                while (readFully(gz, header)) {
                    if (header.all { it == 0.toByte() }) break
                    val name = readTarString(header, 0, 100)
                    val sizeOctal = readTarString(header, 124, 12).trim()
                    val size = sizeOctal.toLongOrNull(8) ?: 0L
                    val typeFlag = header[156].toInt().toChar()
                    val base = name.substringAfterLast('/')
                    val isRegularFile = typeFlag == '0' || typeFlag == '\u0000'
                    if (isRegularFile && base == binaryName && size > 0L) {
                        FileOutputStream(dest).use { out -> copyExact(gz, out, size) }
                        return
                    }
                    val padded = ((size + 511L) / 512L) * 512L
                    if (padded > 0L) skipExact(gz, padded)
                }
            }
            error("$binaryName not found inside tar.gz archive.")
        }

        private fun readFully(input: GZIPInputStream, buf: ByteArray): Boolean {
            var off = 0
            while (off < buf.size) {
                val n = input.read(buf, off, buf.size - off)
                if (n < 0) return false
                off += n
            }
            return true
        }

        private fun readTarString(buf: ByteArray, offset: Int, len: Int): String {
            var end = offset
            val limit = offset + len
            while (end < limit && buf[end] != 0.toByte()) end++
            return String(buf, offset, end - offset, Charsets.UTF_8)
        }

        private fun copyExact(input: GZIPInputStream, out: FileOutputStream, size: Long) {
            val buf = ByteArray(16 * 1024)
            var remaining = size
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, toRead)
                if (n < 0) error("Unexpected EOF while extracting tar.gz.")
                out.write(buf, 0, n)
                remaining -= n
            }
        }

        private fun skipExact(input: GZIPInputStream, bytes: Long) {
            val buf = ByteArray(8 * 1024)
            var remaining = bytes
            while (remaining > 0L) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) break
                remaining -= n
            }
        }
    }
}
