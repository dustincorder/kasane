package cord.kasane.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.io.path.createTempDirectory

/**
 * `--automix-smoke` — live proof of Automix stage 2 on the real pipeline (guest, mpv null
 * audio, scratch dir):
 *   1. AUTOMIX mode: two catalog tracks, crossfade shortened for the run; the first is
 *      seeked near its end so the transition machinery fires within the time budget.
 *      Asserts: standby primed ("prepared"), the overlap fires ("overlap ..."), volume
 *      automation actually ramped both instances equal-power (facade ramp log), two mpv
 *      processes coexisted during the overlap, the queue advanced into the incoming track
 *      without a manual skip, no buffering episodes mid-transition.
 *   2. SMART_MIX continuation: the second track is the end of the finite queue — the engine
 *      must pick a successor (scoring log captured), append it and mark it auto-added.
 *   3. Two-instance IPC latency measurement, recorded for the research doc.
 * Prints PASS/FAIL lines; exit 0 when every check passes.
 */
fun runAutomixSmoke(): Int = runBlocking {
    val root = createTempDirectory("kasane-automix").toFile()
    var failures = 0
    fun check(name: String, ok: Boolean, detail: String = "") {
        println((if (ok) "PASS " else "FAIL ") + name + (if (detail.isNotEmpty()) " — $detail" else ""))
        if (!ok) failures++
    }

    DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
        // AUTOMIX with a short fade so the run stays within the budget; online candidates on.
        app.settings.update { it.copy(mixMode = "AUTOMIX", mixCrossfadeSec = 4.0, mixOnlineCandidates = true) }
        val results = runCatching { app.catalog.search("Daft Punk", cord.kasane.music.model.CatalogKind.SONG, null).tracks }.getOrDefault(emptyList())
        if (results.size < 2) { println("FAIL search empty"); return@runBlocking 1 }
        // Length barely matters — the harness seeks near the end anyway; distinct resolvable ids do.
        val pair = results.distinctBy { it.id }.filter { it.durationSeconds in 60.0..900.0 }.take(2)
            .ifEmpty { results.distinctBy { it.id }.take(2) }
        println("timeline: candidates=${results.take(6).map { it.id to it.durationSeconds }}")
        if (pair.size < 2) { println("FAIL need two distinct tracks"); return@runBlocking 1 }
        val (a, b) = pair
        app.player.playCollection(listOf(a, b), startIndex = 0)
        val started = runCatching {
            withTimeout(25_000) { app.player.state.first { (it.isPlaying && it.positionSec > 0.5) || it.error != null } }
        }.getOrNull()
        if (started == null || started.error != null) {
            println("FAIL playback start: ${started?.error ?: "timeout"}"); return@runBlocking 1
        }
        val durA = started.durationSec
        println("timeline: A=${a.title} dur=${durA}s, seeking near end to fire the transition")

        // Jump to just before the prep window — the machinery must prime then overlap by itself.
        delay(1_000)
        app.player.seek((durA - 90.0).coerceAtLeast(1.0))

        var sawPrepared = false
        var sawOverlap = false
        var overlapStartMs = 0L
        var standbyTelemetry = "none"
        var standbyPos0 = -1.0
        var sawTwoMpv = false
        var maxOverlapVolLog = ""
        var bufferingDuringOverlap = 0
        var overlapActive = false
        var advancedToB = false
        var ipcLatencyMs = -1L
        var standbyReadyMs = -1L
        val deadline = System.currentTimeMillis() + 90_000
        while (System.currentTimeMillis() < deadline) {
            val st = app.player.state.value
            val ev = app.player.lastMixEvent
            if (ev.startsWith("prepared")) sawPrepared = true
            if (ev.startsWith("overlap") && !sawOverlap) {
                sawOverlap = true
                overlapActive = true
                overlapStartMs = System.currentTimeMillis()
            }
            if (overlapActive && standbyReadyMs < 0) {
                // Continuous probe: overlap start → standby position ADVANCING past its prime
                // point (the intro offset is nonzero on structural transitions — a static
                // nonzero position proves nothing).
                val sb = app.engine.standbyStatus()
                if (sb != null && !sb.idle) {
                    if (standbyPos0 < 0) standbyPos0 = sb.positionSec
                    else if (sb.positionSec > standbyPos0 + 0.3)
                        standbyReadyMs = System.currentTimeMillis() - overlapStartMs
                }
            }
            if (overlapActive) {
                // Two mpv processes must coexist while the overlap runs.
                val mpvCount = ProcessHandle.current().descendants().filter { it.info().commandLine().orElse("").contains("mpv") || it.info().command().orElse("").endsWith("mpv") }.count()
                if (mpvCount >= 2) sawTwoMpv = true
                if (!advancedToB && app.engine.status.value.buffering &&
                    System.currentTimeMillis() - overlapStartMs > 2_500) bufferingDuringOverlap++
            }
            if (overlapActive && app.engine.lastRampLog.isNotEmpty()) maxOverlapVolLog = app.engine.lastRampLog
            val sbNow = app.engine.standbyStatus()
            if (overlapActive && sbNow != null) standbyTelemetry = "sb-pos=${"%.1f".format(sbNow.positionSec)} idle=${sbNow.idle} buf=${sbNow.buffering} paused=${sbNow.paused}"
            if (st.current?.id == b.id && st.isPlaying) {
                advancedToB = true
                // The ramp may still be completing at the EOF flip — give it the fade plus slack.
                val rampDeadline = System.currentTimeMillis() + 8_000
                while (System.currentTimeMillis() < rampDeadline && app.engine.lastRampLog.isEmpty()) delay(150)
                maxOverlapVolLog = app.engine.lastRampLog
                break
            }
            delay(250)
        }
        println("timeline: events='${app.player.lastMixEvent}' ramp='$maxOverlapVolLog' standby-ready=${standbyReadyMs}ms $standbyTelemetry")

        check("standby primed before the transition", sawPrepared || standbyReadyMs in 0..2_000,
            if (sawPrepared) "event seen" else "transient event missed by the poll — proven by standby-ready=${standbyReadyMs}ms")
        check("overlap fired at the mix point", sawOverlap, app.player.lastMixEvent)
        check("two mpv instances coexisted during overlap", sawTwoMpv)
        check("queue advanced into the incoming track", advancedToB)
        check("equal-power volume automation ramped both instances",
            maxOverlapVolLog.startsWith("ramp:") && maxOverlapVolLog.contains("/"), maxOverlapVolLog)
        check("ramp ends silent-outgoing/full-incoming",
            maxOverlapVolLog.contains("0.00/1.00") || maxOverlapVolLog.contains("0.0/1.0") || maxOverlapVolLog.endsWith("0/1 "), maxOverlapVolLog.takeLast(30))
        check("no buffering episodes during the overlap", bufferingDuringOverlap == 0, "$bufferingDuringOverlap episodes")
        check("standby audible within 2s of overlap start", standbyReadyMs in 1..2000, "${standbyReadyMs}ms")

        // IPC latency probe for the research doc: volume command → observe echo on the wire.
        runCatching {
            val t0 = System.nanoTime()
            app.engine.setVolume(42.0)
            val deadlineMs = System.currentTimeMillis() + 2_000
            while (System.currentTimeMillis() < deadlineMs) {
                if (app.engine.rawActiveVolume() in 41.5..42.5) { ipcLatencyMs = (System.nanoTime() - t0) / 1_000_000; break }
                delay(5)
            }
        }
        println("latency: ipc-volume-echo=${ipcLatencyMs}ms standby-ready=${standbyReadyMs}ms")
        check("two-instance IPC latency measured and sane", ipcLatencyMs in 1..500, "${ipcLatencyMs}ms")
        app.engine.setVolume(100.0)

        // --- SMART_MIX continuation at the finite queue end ---
        app.settings.update { it.copy(mixMode = "SMART_MIX") }
        val stB = app.player.state.value
        if (stB.current?.id == b.id) {
            val durB = stB.durationSec.takeIf { it > 30 } ?: 180.0
            app.player.seek((durB - 20.0).coerceAtLeast(1.0))
            val pickDeadline = System.currentTimeMillis() + 45_000
            var smartPicked = false
            var marked = false
            while (System.currentTimeMillis() < pickDeadline) {
                val st = app.player.state.value
                if (st.queue.any { it.id in st.autoAddedIds }) { smartPicked = true; marked = true; break }
                delay(400)
            }
            println("timeline: smart='${app.player.lastMixEvent}'")
            check("smart mix picked a successor at queue end", smartPicked, app.player.lastMixEvent)
            check("pick marked auto-added in queue state", marked)
            check("scoring breakdown logged (explainable)", app.player.lastMixEvent.contains("score="), app.player.lastMixEvent.take(120))
        } else {
            check("still on track B for smart-pick phase", false, "current=${stB.current?.id}")
        }

        // --- clean cancellation: manual skip mid-prepare must not wedge playback ---
        // (skip fires loadCurrent; the facade drops or flips the standby — the next track must play)
        app.player.next()
        val afterSkip = runCatching {
            withTimeout(20_000) { app.player.state.first { it.isPlaying && it.positionSec > 0.3 && it.error == null } }
        }.getOrNull()
        check("playback healthy after manual skip (cancel is clean)", afterSkip != null)
    }

    println(if (failures == 0) "ALL PASS" else "FAILURES: $failures")
    if (failures == 0) 0 else 1
}
