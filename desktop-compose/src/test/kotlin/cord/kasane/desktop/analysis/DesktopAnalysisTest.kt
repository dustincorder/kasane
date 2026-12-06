package cord.kasane.desktop.analysis

import cord.kasane.music.analysis.AnalysisPriority
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopAnalysisTest {

    private fun ffmpegAvailable(): Boolean =
        runCatching { ProcessBuilder("ffmpeg", "-version").start().waitFor() == 0 }.getOrDefault(false)

    /** Render a tone WAV through ffmpeg itself — the test then exercises the real decode path. */
    private fun makeWav(dir: File, name: String = "tone.wav", freq: Double = 440.0, durSec: Double = 2.0): File {
        val out = File(dir, name)
        val ok = ProcessBuilder("ffmpeg", "-v", "error", "-y",
            "-f", "lavfi", "-i", "sine=frequency=$freq:duration=$durSec",
            out.absolutePath).start().waitFor() == 0
        check(ok) { "ffmpeg failed to render the fixture" }
        return out
    }

    @Test
    fun `streaming decode feeds blocks without materializing the whole track`() {
        if (!ffmpegAvailable()) return
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val wav = makeWav(dir, durSec = 2.0)
        val blocks = AtomicInteger(0)
        var total = 0
        val ok = DesktopAnalysis.streamDecodeFfmpeg(wav, { block ->
            blocks.incrementAndGet()
            assertTrue(block.size <= 4096, "block larger than the streaming quantum")
            total += block.size
        }, { false })
        assertTrue(ok, "decode of a valid wav must succeed")
        val expected = (2.0 * 22050).toInt()
        assertTrue(abs(total - expected) < 2048, "decoded sample count $total must match the duration ($expected)")
        assertTrue(blocks.get() >= 2, "several blocks expected for a 2s tone, got ${blocks.get()}")
    }

    @Test
    fun `cancellation aborts the decode`() {
        if (!ffmpegAvailable()) return
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val wav = makeWav(dir, durSec = 30.0)
        val blocks = AtomicInteger(0)
        val ok = DesktopAnalysis.streamDecodeFfmpeg(wav, { blocks.incrementAndGet() }, { blocks.get() >= 2 })
        assertFalse(ok, "cancelled decode must report failure")
        assertTrue(blocks.get() < 100, "decode must stop promptly after cancellation, got ${blocks.get()} blocks")
    }

    @Test
    fun `decode of garbage fails cleanly`() {
        if (!ffmpegAvailable()) return
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val junk = File(dir, "junk.bin").apply { writeBytes(ByteArray(2048) { it.toByte() }) }
        val ok = DesktopAnalysis.streamDecodeFfmpeg(junk, {}, { false })
        assertFalse(ok)
    }

    @Test
    fun `linux battery detection reads sysfs`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        assertFalse(DesktopAnalysis.linuxOnBattery(dir), "no entries = mains power")
        val bat = File(dir, "BAT0").apply { mkdirs() }
        File(bat, "type").writeText("Battery\n")
        File(bat, "status").writeText("Discharging\n")
        assertTrue(DesktopAnalysis.linuxOnBattery(dir))
        File(bat, "status").writeText("Charging\n")
        assertFalse(DesktopAnalysis.linuxOnBattery(dir))
        File(dir, "BAT0").deleteRecursively()
        val ac = File(dir, "AC").apply { mkdirs() }
        File(ac, "type").writeText("Mains\n")
        assertFalse(DesktopAnalysis.linuxOnBattery(dir))
    }

    @Test
    fun `orchestrator integration — analyze once, never reanalyze`() {
        if (!ffmpegAvailable()) return
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val wav = makeWav(dir, durSec = 1.5)
        val analysis = DesktopAnalysis(dir, cpuLoad = { 0.0 }, onBattery = { false })
        analysis.submit("tone", wav, AnalysisPriority.BACKGROUND)
        var waited = 0L
        while (analysis.analysisFor("tone") == null && waited < 15_000) {
            Thread.sleep(100); waited += 100
        }
        val result = analysis.analysisFor("tone")
        assertNotNull(result, "analysis must complete for a valid tone")
        assertTrue(result.durationSec > 1.0f, "duration must be in the right ballpark, got ${result.durationSec}")
        analysis.submit("tone", wav, AnalysisPriority.PLAYBACK)
        Thread.sleep(300)
        assertEquals(0, analysis.pendingCount, "cached track must never re-enter the queue")
        analysis.close()
    }

    @Test
    fun `system pressure pauses the worker, playback alone does not`() {
        // KI-74 closure contract: music playing never blocks analysis (the stream follower IS
        // the playing track's decode — network-paced, reniced). System-wide pressure does.
        if (!ffmpegAvailable()) return
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val wav = makeWav(dir, durSec = 3.0)
        var underPressure = true
        val analysis = DesktopAnalysis(dir, cpuLoad = { if (underPressure) 0.95 else 0.0 }, onBattery = { false })
        analysis.submit("tone2", wav)
        Thread.sleep(600)
        assertNull(analysis.analysisFor("tone2"), "analysis must not complete under system CPU pressure")
        underPressure = false
        var waited = 0L
        while (analysis.analysisFor("tone2") == null && waited < 15_000) {
            Thread.sleep(100); waited += 100
        }
        assertNotNull(analysis.analysisFor("tone2"), "analysis must proceed once pressure releases the worker")
        analysis.close()
    }
}
