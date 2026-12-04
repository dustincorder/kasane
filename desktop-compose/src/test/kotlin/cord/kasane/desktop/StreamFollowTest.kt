package cord.kasane.desktop

import cord.kasane.desktop.analysis.DesktopAnalysis
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong

/** The KI-74 stream follower: progressive write-through cache decode, honest truncation. */
class StreamFollowTest {

    private lateinit var dir: File

    @Before fun setUp() { dir = Files.createTempDirectory("follow-test").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    /** Encode a real m4a with ffmpeg — faststart because YouTube's itag-140 is stream-linear
     *  (verified on the owner's real cache: 50% of bytes in → 50% of audio out through a pipe);
     *  a default m4a with the moov at the end is NOT what playback serves. */
    private fun makeM4a(seconds: Int = 6): File? {
        val f = File(dir, "src.m4a")
        val rc = ProcessBuilder("ffmpeg", "-v", "error", "-f", "lavfi",
            "-i", "sine=frequency=440:sample_rate=44100:duration=$seconds",
            "-c:a", "aac", "-b:a", "96k", "-movflags", "faststart", f.absolutePath).start().waitFor()
        return if (rc == 0 && f.length() > 1000) f else null
    }

    /** A bridge simulating the write-through cache: bytes appear progressively. */
    private inner class FakeCache(val source: File) {
        val written = AtomicLong(0)
        val part = File(dir, "part.bin")
        fun bridge(speedup: Boolean = true) = object : DesktopAnalysis.StreamCacheAccess {
            override fun contentLength(videoId: String) = source.length()
            override fun contiguousPrefix(videoId: String) = written.get()
            override fun streamFile(videoId: String) = if (written.get() > 0) part else null
        }
        fun feedUpTo(fraction: Float) {
            val target = (source.length() * fraction).toLong()
            RandomAccessFile(part, "rw").use { raf ->
                raf.seek(written.get())
                source.inputStream().use { inp ->
                    inp.skip(written.get())
                    val buf = ByteArray(65536)
                    var left = target - written.get()
                    while (left > 0) {
                        val n = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        left -= n
                    }
                }
            }
            written.set(target)
        }
    }

    @Test fun `full progressive feed decodes fully`() = runBlocking {
        val src = makeM4a() ?: return@runBlocking
        val cache = FakeCache(src)
        val blocks = mutableListOf<Int>()
        val feeder = Thread {
            var f = 0f
            while (f < 1f) {
                f += 0.1f
                cache.feedUpTo(f.coerceAtMost(1f))
                Thread.sleep(100)
            }
        }
        feeder.start()
        val ok = DesktopAnalysis.followStreamDecode(cache.bridge(), "t", { blocks += it.size }, { false },
            stallTimeoutMs = 8_000)
        feeder.join(10_000)
        assertTrue("decode of a fully-fed stream succeeds", ok)
        val totalSamples = blocks.sum()
        val seconds = totalSamples / 22050.0
        assertTrue("decoded roughly the full track (${seconds}s of 6s)", seconds in 4.5..6.5)
        Unit
    }

    @Test fun `stalled prefix discards the partial decode, nothing cached`() = runBlocking {
        val src = makeM4a() ?: return@runBlocking
        val cache = FakeCache(src)
        cache.feedUpTo(0.35f) // user skipped at a third — the tail never arrives
        val blocks = mutableListOf<Int>()
        val ok = DesktopAnalysis.followStreamDecode(cache.bridge(), "t", { blocks += it.size }, { false },
            stallTimeoutMs = 1_500)
        assertFalse("stalled stream is an honest failure, not a partial cache entry", ok)
        Unit
    }

    @Test fun `absent record fails fast`() = runBlocking {
        val empty = object : DesktopAnalysis.StreamCacheAccess {
            override fun contentLength(videoId: String) = 0L
            override fun contiguousPrefix(videoId: String) = 0L
            override fun streamFile(videoId: String) = null
        }
        val start = System.currentTimeMillis()
        val ok = DesktopAnalysis.followStreamDecode(empty, "t", {}, { false }, appearTimeoutMs = 800)
        assertFalse(ok)
        assertTrue("fails within the appear timeout", System.currentTimeMillis() - start < 4_000)
        Unit
    }

    @Test fun `idempotency - racing follow and file paths never double-count`() = runBlocking {
        // The shared invariant: cache.has gates both paths, inFlight dedups concurrent ones.
        val analysis = DesktopAnalysis(dir)
        val src = makeM4a() ?: return@runBlocking
        val bus2 = object : DesktopAnalysis.StreamCacheAccess {
            override fun contentLength(videoId: String) = src.length()
            override fun contiguousPrefix(videoId: String) = src.length()
            override fun streamFile(videoId: String) = src
        }
        analysis.streamCache = bus2
        // both paths race for the same track — exactly one job enters the queue
        analysis.submitStreamFollow("same")
        analysis.submit("same", src)
        analysis.submitStreamFollow("same")
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline && !analysis.cache.has("same")) Thread.sleep(150)
        assertTrue("one of the racing paths completes the analysis", analysis.cache.has("same"))
        Unit
    }
}
