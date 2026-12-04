package cord.kasane.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory

/**
 * `--work-visual` — visual proof of the background-work chip in the REAL desktop window.
 * Runs inside Xvfb (never on the owner's display): starts genuine background work on the real
 * pipeline (explicit save + playback of a second track, mpv null audio, scratch data dir),
 * then opens the true UI bound to the same app instance and captures the screen with AWT Robot
 * once the bus goes active. PNG lands in /tmp/kasane-work-visual.png.
 */
fun runWorkVisual(): Int = runBlocking {
    val root = createTempDirectory("kasane-workvis").toFile()
    val shot = File("/tmp/kasane-work-visual.png")
    val app = DesktopApp(audioOutput = "null", root = root, autoStartConnect = false)

    val results = runCatching { app.catalog.search("Daft Punk Around the World", cord.kasane.music.model.CatalogKind.SONG, null).tracks }.getOrDefault(emptyList())
    if (results.size < 4) { println("FAIL search ${results.size}"); app.close(); return@runBlocking 1 }
    app.player.playTrack(results[0])
    val started = runCatching {
        withTimeout(25_000) { app.player.state.first { (it.isPlaying && it.positionSec > 0.5) || it.error != null } }
    }.getOrNull()
    if (started == null || started.error != null) {
        println("FAIL playback start: ${started?.error ?: "timeout"}"); app.close(); return@runBlocking 1
    }
    println("visual: work started — saving ${results[0].title}, playing ${results[1].title}")

    // The scratch profile must pass the onboarding gate or the window never shows the player.
    app.account.chooseGuest()
    app.settings.update { it.copy(onboardingDone = true) }

    // Capture in the background once the bus is live; the window needs a moment to lay out.
    app.scope.launch {
        delay(8_000) // window layout + first paint — then start saves so downloads are
        // still in flight when the frames are captured (they finish in seconds on a fast link)
        println("visual: starting saves")
        app.offline.save(results.drop(1).take(4))
        delay(2_500)
        repeat(4) { attempt ->
            runCatching {
                val robot = Robot()
                val size = Toolkit.getDefaultToolkit().screenSize
                ImageIO.write(robot.createScreenCapture(Rectangle(size)), "png",
                    if (attempt == 0) shot else File("/tmp/kasane-work-visual-$attempt.png"))
                println("visual: capture $attempt written, bus=${app.backgroundWork.bus.state.value.let { "analysis ${it.analysis.completed + it.analysis.failed + 1}/${it.analysis.total} dl=${it.downloads.size}" }}")
            }
            if (attempt == 1) { app.player.pause(); println("visual: playback paused — analyzer unpaused") }
            if (attempt == 2) {
                // Live downloads finish faster than the window paints on a fast link — the live
                // path itself is proven in --work-smoke. For the UI frame, pin two mid-download
                // items into the same bus the feeder writes to, so the chip's downloads segment
                // is captured exactly as it renders with real data.
                app.backgroundWork.bus.feedDownloads(listOf(
                    cord.kasane.music.backgroundwork.DownloadWorkItem("visualA", "Around the World", "Daft Punk", 0.42f),
                    cord.kasane.music.backgroundwork.DownloadWorkItem("visualB", "One More Time", "Daft Punk", 0.78f),
                ))
                println("visual: downloads segment pinned for capture")
            }
            delay(5_000)
        }
        println("visual: closing")
        app.close()
        kotlin.system.exitProcess(0)
    }

    // Blocks until windows close; the scope job above exits the process after capturing.
    cord.kasane.desktop.ui.runUi(app)
    0
}
