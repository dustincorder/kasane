package cord.kasane.desktop

import cord.kasane.desktop.analysis.DesktopAnalysis
import cord.kasane.music.analysis.AnalysisPriority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Feeder wiring: analysis submit/complete/fail counts land in the shared bus, deduped. */
class DesktopBackgroundWorkTest {

    private lateinit var dir: File
    private lateinit var analysis: DesktopAnalysis
    private lateinit var scope: CoroutineScope

    @Before fun setUp() {
        dir = Files.createTempDirectory("bw-test").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // Counter wiring must not depend on host battery or CPU pressure during builds.
        analysis = DesktopAnalysis(dir, cpuLoad = { 0.0 }, onBattery = { false })
    }

    @After fun tearDown() {
        analysis.close()
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun wavFile(name: String, seconds: Float = 1f): File {
        // Minimal valid PCM wav so the ffmpeg decode succeeds if ffmpeg exists; analysis
        // failure paths are equally valid for the counter assertions (completed+failed = total).
        val rate = 8000; val n = (rate * seconds).toInt()
        val data = ByteArray(n * 2)
        val f = File(dir, name)
        f.outputStream().use { out ->
            out.write("RIFF".toByteArray()); out.write(intLE(36 + data.size)); out.write("WAVE".toByteArray())
            out.write("fmt ".toByteArray()); out.write(intLE(16)); out.write(shortLE(1)); out.write(shortLE(1))
            out.write(intLE(rate)); out.write(intLE(rate * 2)); out.write(shortLE(2)); out.write(shortLE(16))
            out.write("data".toByteArray()); out.write(intLE(data.size)); out.write(data)
        }
        return f
    }
    private fun intLE(v: Int) = byteArrayOf((v and 0xff).toByte(), ((v shr 8) and 0xff).toByte(), ((v shr 16) and 0xff).toByte(), ((v shr 24) and 0xff).toByte())
    private fun shortLE(v: Int) = byteArrayOf((v and 0xff).toByte(), ((v shr 8) and 0xff).toByte())

    @Test fun `submissions grow total exactly once per track and settle into completed or failed`() = runBlocking {
        val work = cord.kasane.desktop.backgroundwork.DesktopBackgroundWork(analysis, offlineStub(), scope)
        analysis.workEvents = work
        val a = wavFile("a.wav")
        // Duplicate submission of the same in-flight track must not inflate the denominator —
        // the reactive collection scan re-submits constantly.
        analysis.submit("t1", a, AnalysisPriority.BACKGROUND)
        analysis.submit("t1", a, AnalysisPriority.BACKGROUND)
        analysis.submit("t2", wavFile("b.wav"), AnalysisPriority.BACKGROUND)
        val s0 = work.bus.state.value
        assertEquals(2, s0.analysis.total)
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            val s = work.bus.state.value
            if (s.analysis.completed + s.analysis.failed >= 2) break
            delay(150)
        }
        val s = work.bus.state.value
        assertEquals("every submitted job settles exactly once", 2, s.analysis.completed + s.analysis.failed)
        assertTrue("analysis observed active during the run or already settled", s.analysis.total == 2)
        Unit
    }

    @Test fun `cached tracks never reach the bus at all`() = runBlocking {
        val work = cord.kasane.desktop.backgroundwork.DesktopBackgroundWork(analysis, offlineStub(), scope)
        analysis.workEvents = work
        val a = wavFile("c.wav")
        analysis.submit("t9", a, AnalysisPriority.BACKGROUND)
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            if (analysis.cache.has("t9")) break
            if (work.bus.state.value.analysis.failed >= 1) break
            delay(150)
        }
        val before = work.bus.state.value.analysis.total
        analysis.submit("t9", a, AnalysisPriority.BACKGROUND) // cached or settled — no recount
        delay(300)
        assertEquals(before, work.bus.state.value.analysis.total)
        Unit
    }

    /** The feeder only reads progress/records flows — a trivial subclass-free stub via the real
     *  constructor is heavy; instead construct with a scratch store the same way DesktopApp does. */
    private fun offlineStub(): cord.kasane.desktop.offline.DesktopOffline {
        val root = File(dir, "off").apply { mkdirs() }
        val client = okhttp3.OkHttpClient()
        val settings = cord.kasane.desktop.DesktopSettings(root)
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        return cord.kasane.desktop.offline.DesktopOffline(root, client, sc, settings,
            resolveForSave = { null })
    }
}
