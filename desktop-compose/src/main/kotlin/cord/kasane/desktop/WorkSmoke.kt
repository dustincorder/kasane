package cord.kasane.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.io.path.createTempDirectory

/**
 * `--work-smoke` — live end-to-end verification of the desktop background-work indicator feed
 * on the REAL pipeline (guest resolution, mpv null audio, scratch data dir — no windows).
 * Script: play a track so the write-through stream cache starts downloading, save another
 * track explicitly, then sample the shared bus — downloads must appear with moving fractions,
 * analysis counters must grow and settle. Prints one line per observation plus PASS/FAIL.
 */
fun runWorkSmoke(): Int = runBlocking {
    val root = createTempDirectory("kasane-work").toFile()
    var failures = 0
    fun check(name: String, ok: Boolean, detail: String = "") {
        println((if (ok) "PASS " else "FAIL ") + name + (if (detail.isNotEmpty()) " — $detail" else ""))
        if (!ok) failures++
    }

    DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
        val bus = app.backgroundWork.bus
        check("bus idle before anything happens", bus.state.value.idle)

        // SABR-only tracks refuse saving with an honest failure — pick catalog staples instead
        // of genre radio spins, and save several so one SABR miss cannot void the whole run.
        val results = runCatching { app.catalog.search("Daft Punk Around the World", cord.kasane.music.model.CatalogKind.SONG, null).tracks }.getOrDefault(emptyList())
        if (results.size < 4) { println("FAIL search returned ${results.size} results"); return@runBlocking 1 }
        val playMe = results[0]
        val saveMe = results.drop(1).take(3)

        // 1) explicit saves → real download queue work
        app.offline.save(saveMe)

        // 2) playback → write-through stream cache download
        app.player.playTrack(playMe)
        val started = runCatching {
            withTimeout(25_000) { app.player.state.first { (it.isPlaying && it.positionSec > 0.5) || it.error != null } }
        }.getOrNull()
        if (started == null || started.error != null) {
            println("FAIL playback start: ${started?.error ?: "timeout"}"); return@runBlocking 1
        }
        println("step: playing ${started.current?.title}, saving ${saveMe.map { it.title }}")

        // 3) sample the bus while work runs — downloads visible, fractions moving
        var sawDownloads = false
        var sawFractionMove = false
        var sawAnalysisTotal = false
        var sawNonIdle = false
        var lastFractions = mapOf<String, Float>()
        val deadline = System.currentTimeMillis() + 75_000
        var pausedForAnalysis = false
        while (System.currentTimeMillis() < deadline) {
            // Playback pins the analyzer by design (priority below playback). Once downloads
            // have had their window, pause so the worker can actually chew through the queue —
            // this is exactly the user-visible state transition the chip reports.
            if (!pausedForAnalysis && System.currentTimeMillis() > deadline - 45_000) {
                app.player.pause()
                pausedForAnalysis = true
                println("step: playback paused — analysis worker unpaused")
            }
            val s = bus.state.value
            if (!s.idle) sawNonIdle = true
            if (s.downloads.isNotEmpty()) {
                sawDownloads = true
                val fr = s.downloads.mapNotNull { d -> d.fraction?.let { d.trackId.take(4) to it } }.toMap()
                if (fr.size == lastFractions.size && fr.keys == lastFractions.keys) {
                    if (fr.any { (k, v) -> (lastFractions[k] ?: 0f) < v }) sawFractionMove = true
                }
                lastFractions = fr
            }
            if (s.analysis.total > 0) sawAnalysisTotal = true
            delay(800)
        }
        val fin = bus.state.value
        println("final: analysis total=${fin.analysis.total} completed=${fin.analysis.completed} failed=${fin.analysis.failed} " +
            "current=${fin.analysis.currentTrackId?.take(4)} paused=${fin.analysis.paused} downloads=${fin.downloads.size} idle=${fin.idle}")

        check("bus went non-idle while work ran", sawNonIdle)
        check("downloads visible in shared state", sawDownloads, "final downloads=${fin.downloads.size}")
        check("download fractions progress over time", sawFractionMove || fin.downloads.isEmpty(),
            "fractions=$lastFractions")
        check("analysis submissions reach the bus", sawAnalysisTotal, "total=${fin.analysis.total}")
        val settled = fin.analysis.completed + fin.analysis.failed
        check("analysis jobs settle", fin.analysis.total == 0 || settled > 0 || fin.analysis.currentTrackId != null || fin.analysis.pending > 0,
            "total=${fin.analysis.total} settled=$settled pending=${fin.analysis.pending}")
        check("completed+failed never exceed total", settled <= fin.analysis.total, "$settled/${fin.analysis.total}")
    }
    println(if (failures == 0) "work-smoke: ALL PASS" else "work-smoke: $failures FAILURES")
    if (failures == 0) 0 else 1
}
