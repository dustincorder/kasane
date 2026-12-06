package cord.kasane.music.io

import java.io.InputStream
import java.io.ByteArrayOutputStream

/** Works on API26 as well as desktop; reads one excess byte to detect an oversized file. */
fun InputStream.readBounded(limit: Int): ByteArray {
    require(limit in 0..Int.MAX_VALUE - 1)
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (output.size() <= limit) {
        val count = read(buffer, 0, minOf(buffer.size, limit + 1 - output.size()))
        if (count < 0) break
        if (count == 0) continue
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
