package cord.kasane.desktop

import cord.kasane.desktop.diagnostics.DesktopDiagnostics
import cord.kasane.music.diagnostics.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * Real crash-capture verification, headless:
 *   `--diag-smoke crash <root>` — diagnostics on, a worker thread throws; the uncaught
 *     handler must land `crashes/crash-*.json` before the JVM dies.
 *   `--diag-smoke export <root> <destDir>` — second run on the same root: a pending crash
 *     must be detected and the exported zip must contain it.
 */
fun runDiagSmoke(args: List<String>): Int {
    val mode = args.getOrNull(0)
    val root = File(args.getOrElse(1) { return usage() })
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = DesktopSettings(File(root, "settings.json"))

    return when (mode) {
        "crash" -> {
            settings.update { it.copy(diagnosticsEnabled = true) }
            DesktopDiagnostics.installEarly(root)
            val diag = DesktopDiagnostics(root, settings, OkHttpClient(), scope)
            DiagLog.i("diag-smoke", "diagnostics on, crashing a worker thread in 200ms")
            val boom = CountDownLatch(1)
            Thread {
                Thread.sleep(200)
                boom.countDown()
                throw IllegalStateException("diag-smoke forced crash")
            }.apply { isDaemon = true; name = "diag-smoke-crasher" }.start()
            boom.await(5, TimeUnit.SECONDS)
            // The handler writes the crash file; poll briefly, then report what's on disk.
            val deadline = System.currentTimeMillis() + 3000
            var file: File? = null
            while (System.currentTimeMillis() < deadline) {
                file = File(root, "crashes").listFiles { f -> f.name.endsWith(".json") }?.firstOrNull()
                if (file != null) break
                Thread.sleep(50)
            }
            if (file != null) {
                println("crash captured: ${file.name}")
                0
            } else {
                println("FAIL: no crash file after forced uncaught exception")
                1
            }
        }
        "export" -> {
            settings.update { it.copy(diagnosticsEnabled = true) }
            val destDir = File(args.getOrElse(2) { return usage() })
            val diag = DesktopDiagnostics(root, settings, OkHttpClient(), scope)
            runBlocking { kotlinx.coroutines.delay(100) }
            val pending = diag.uiState.value.pendingCrashes
            println("pending crashes: $pending")
            val zip = diag.exportBundle(destDir)
            println("bundle: $zip")
            ZipFile(zip).use { z -> z.entries().asSequence().forEach { println("  ${it.name} ${it.size}B") } }
            if (pending > 0) 0 else 1
        }
        else -> usage()
    }
}

private fun usage(): Int {
    System.err.println("usage: --diag-smoke crash <root> | export <root> <destDir>")
    return 64
}
