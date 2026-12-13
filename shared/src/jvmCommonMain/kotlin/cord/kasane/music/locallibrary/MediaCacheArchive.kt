package cord.kasane.music.locallibrary

import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Read only the database and Media3 spans, never extract paths supplied by the archive. */
class MediaCacheArchive(input: InputStream, private val dir: File) {
    private val chunks = mutableMapOf<Int, MutableList<Pair<Long, File>>>()
    var uid: String? = null
        private set
    val count get() = chunks.size

    init {
        val span = Regex("""download/(?:\d+/)?(\d+)\.(\d+)\.\d+\.v3\.exo""")
        val marker = Regex("""download/([a-f0-9]{1,16})\.uid""")
        val database = Regex("""(?:song|exoplayer_internal)\.db(?:-wal)?""")
        val buffer = ByteArray(65536)
        var remaining = 32L shl 30
        ZipInputStream(input.buffered()).use { zip ->
            var entries = 0
            while (true) {
                val name = zip.nextEntry?.name ?: break
                require(++entries <= 100_000)
                marker.matchEntire(name)?.let { require(uid == null); uid = it.groupValues[1] }
                val match = span.matchEntire(name)
                val target = when {
                    database.matches(name) -> File(dir, name).also { require(it.createNewFile()) }
                    match != null -> File.createTempFile("span", ".part", dir).also {
                        chunks.getOrPut(match.groupValues[1].toInt()) { mutableListOf() }
                            .add(match.groupValues[2].toLong() to it)
                    }
                    else -> null
                }
                var size = 0L
                val out = target?.outputStream()
                out.use {
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        size += n
                        remaining -= n
                        require(remaining >= 0 && size <= (512L shl 20))
                        if (out != null) {
                            if (size % (4L shl 20) < n) require(dir.usableSpace > (64L shl 20))
                            out.write(buffer, 0, n)
                        }
                    }
                }
            }
        }
    }

    fun complete(id: Int, length: Long): File? {
        val parts = chunks[id]?.sortedBy { it.first } ?: return null
        var end = 0L
        for ((offset, file) in parts) {
            if (offset != end || file.length() == 0L) return null
            end += file.length()
        }
        if (end != length || end > (512L shl 20)) return null
        val result = parts.first().second
        if (parts.size > 1) result.outputStreamForAppend().use { out ->
            for ((_, file) in parts.drop(1)) {
                file.inputStream().use { it.copyTo(out) }
                file.delete()
            }
        }
        return result
    }

    private fun File.outputStreamForAppend() = java.io.FileOutputStream(this, true)
}
