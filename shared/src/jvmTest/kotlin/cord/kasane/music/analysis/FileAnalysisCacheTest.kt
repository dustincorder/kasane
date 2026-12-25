package cord.kasane.music.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FileAnalysisCacheTest {

    private fun sampleAnalysis(bpm: Float): TrackAnalysis {
        val sr = 22050
        val n = sr * 4
        val pcm = FloatArray(n) { i ->
            (0.3 * kotlin.math.sin(2.0 * kotlin.math.PI * 440.0 * i / sr)).toFloat()
        }
        val analyzer = StreamingAnalyzer(sr)
        analyzer.feed(pcm, 0, pcm.size)
        return analyzer.result().copy(bpm = bpm)
    }

    @Test fun `lazy load reads entries written by eager cache and updates sizeBytes`() {
        val dir = Files.createTempDirectory("kasane-cache-test").toFile()
        try {
            val expected = sampleAnalysis(128.0f)
            val writer = FileAnalysisCache(dir, eagerLoad = true)
            writer.put("track-a", expected, 1024L)
            assertTrue(writer.sizeBytes >= 1024L)

            val reader = FileAnalysisCache(dir, eagerLoad = false)
            val loaded = reader.get("track-a")
            assertNotNull(loaded)
            assertEquals(128.0f, loaded!!.bpm!!, 0.001f)
            assertEquals(writer.sizeBytes, reader.sizeBytes)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `concurrent get and put immediately after lazy construction do not deadlock or lose writes`() {
        val dir = Files.createTempDirectory("kasane-cache-race").toFile()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val base = sampleAnalysis(120.0f)
            val writer = FileAnalysisCache(dir, eagerLoad = true)
            for (i in 0 until 20) writer.put("seed-$i", base.copy(bpm = 100.0f + i), 256L)

            val cache = FileAnalysisCache(dir, eagerLoad = false)
            val start = CountDownLatch(1)
            val done = CountDownLatch(4)
            val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()

            repeat(2) { worker ->
                pool.submit {
                    try {
                        start.await()
                        for (i in 0 until 10) {
                            cache.put("new-$worker-$i", base.copy(bpm = 140.0f + worker * 10 + i), 256L)
                        }
                    } catch (t: Throwable) {
                        errors.add(t)
                    } finally {
                        done.countDown()
                    }
                }
            }
            repeat(2) {
                pool.submit {
                    try {
                        start.await()
                        for (i in 0 until 20) {
                            assertNotNull(cache.get("seed-$i"))
                        }
                        assertTrue(cache.sizeBytes > 0L)
                    } catch (t: Throwable) {
                        errors.add(t)
                    } finally {
                        done.countDown()
                    }
                }
            }

            start.countDown()
            assertTrue("timed out waiting for lazy cache workers", done.await(15, TimeUnit.SECONDS))
            assertTrue("unexpected errors: $errors", errors.isEmpty())
            assertNotNull(cache.get("new-0-9"))
            assertNotNull(cache.get("new-1-9"))
            assertNotNull(cache.get("seed-0"))
        } finally {
            pool.shutdownNow()
            dir.deleteRecursively()
        }
    }
}
