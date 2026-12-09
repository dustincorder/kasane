package cord.kasane.music.analysis

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Calibration probe, off unless KASANE_CORPUS_DIR is set: decodes real tracks (first 100 s) and prints raw features. */
class RealCorpusProbe {
    @Test fun printFeatures() {
        val dir = System.getenv("KASANE_CORPUS_DIR"); assumeTrue(dir != null)
        val files = File(dir!!).listFiles()!!.filter { it.isFile && !it.name.endsWith(".part") }.sortedBy { it.name }
        val step = maxOf(1, files.size / (System.getenv("KASANE_CORPUS_N")?.toInt() ?: 40))
        files.filterIndexed { i, _ -> i % step == 0 }.forEach { f ->
            val p = ProcessBuilder("ffmpeg", "-v", "quiet", "-t", "100", "-i", f.path, "-ac", "1", "-ar", "22050", "-f", "f32le", "-").start()
            val bytes = p.inputStream.readBytes(); p.waitFor()
            if (bytes.size < 22050 * 4 * 20) return@forEach
            val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val pcm = FloatArray(fb.remaining()); fb.get(pcm)
            val a = StreamingAnalyzer(22050)
            var pos = 0
            while (pos < pcm.size) { val len = minOf(4096, pcm.size - pos); a.feed(pcm, pos, len); pos += len }
            val r = a.result(); val d = a.debugFeatures()
            println("CORPUS ${f.name.take(18)} bpm=${r.bpm?.let { "%.1f".format(it) }} dance=${"%.2f".format(r.danceability)} " +
                d.entries.joinToString(" ") { "${it.key}=${"%.3f".format(it.value)}" })
        }
    }
}
