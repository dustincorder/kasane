package cord.kasane.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.io.path.createTempDirectory

/**
 * `--dsp-smoke` — live proof the mpv DSP tooling actually executes on the real dual-deck:
 * echo-out filter, tempo-sync speed, loudness gain — applied mid-playback on a real stream,
 * playback must survive every command without drops, and the mpv IPC must accept them
 * (unknown filters/properties fail loudly in mpv's log — a silent accept chain proves
 * the syntax end-to-end). Tool selection itself is unit-covered in shared (8/8).
 */
fun runDspSmoke(): Int = runBlocking {
    val root = createTempDirectory("kasane-dsp").toFile()
    var failures = 0
    fun check(name: String, ok: Boolean, detail: String = "") {
        println((if (ok) "PASS " else "FAIL ") + name + (if (detail.isNotEmpty()) " — $detail" else ""))
        if (!ok) failures++
    }

    DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
        val results = runCatching { app.catalog.search("Daft Punk", cord.kasane.music.model.CatalogKind.SONG, null).tracks }.getOrDefault(emptyList())
        val pair = results.distinctBy { it.id }.filter { it.durationSeconds in 60.0..900.0 }.take(2).ifEmpty { results.distinctBy { it.id }.take(2) }
        if (pair.size < 2) { println("FAIL need two distinct tracks"); return@runBlocking 1 }
        app.player.playCollection(pair, 0)
        val started = runCatching {
            withTimeout(25_000) { app.player.state.first { (it.isPlaying && it.positionSec > 0.5) || it.error != null } }
        }.getOrNull()
        if (started == null || started.error != null) { println("FAIL playback start"); return@runBlocking 1 }

        // Force the transition machinery into the window, then watch the DSP execution.
        app.settings.update { it.copy(mixMode = "AUTOMIX", mixCrossfadeSec = 4.0) }
        // mpv reports duration seconds AFTER the first frame — seeking off a zero duration
        // lands at 1s and the transition never comes within the budget. Wait for the truth.
        val withDur = runCatching {
            withTimeout(10_000) { app.player.state.first { it.durationSec > 30.0 } }
        }.getOrNull()
        val durA = withDur?.durationSec ?: started.durationSec
        println("timeline: durA=$durA seeking to ${(durA - 12.0).coerceAtLeast(1.0)}")
        app.player.seek((durA - 12.0).coerceAtLeast(1.0))

        var sawOverlap = false
        var tool = ""
        var matchPct = -1
        var dspLog = ""
        var buffering = 0
        var directFired = false
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            val st = app.player.state.value
            if (app.player.lastMixEvent.startsWith("overlap")) {
                sawOverlap = true
                if (!directFired) {
                    // Fire the direct DSP proof INSIDE the live overlap: the standby instance
                    // exists exactly in this window — tempo/gain commands hit a real deck.
                    directFired = true
                    app.engine.applyEchoOut(500, 0.35)
                    app.engine.applyTempoSync(1.02)
                    app.engine.applyIncomingGain(-2.0)
                }
            }
            if (st.transitionTool != null) { tool = st.transitionTool!!; matchPct = st.transitionMatchPct }
            if (app.engine.lastDspLog.isNotEmpty()) dspLog = app.engine.lastDspLog
            if (sawOverlap && app.engine.status.value.buffering) buffering++
            if (sawOverlap && st.current?.id == pair[1].id && st.isPlaying) break
            delay(250)
        }
        println("timeline: event='${app.player.lastMixEvent}' dsp='$dspLog' tool=$tool match=$matchPct")

        check("overlap executed with a tool attached", sawOverlap && tool.isNotEmpty(), tool)
        check("tool is one of the three", tool in setOf("CROSSFADE", "BEAT_CUT", "ECHO_OUT"), tool)
        check("match percent exposed for UI", matchPct in 0..100, "$matchPct")
        check("plan reason in the event log", app.player.lastMixEvent.contains("why=["), app.player.lastMixEvent.take(110))
        check("no drops during the dsp transition", buffering == 0, "$buffering episodes")

        delay(1_500)
        val healthy = app.player.state.value.let { it.error == null }
        check("echo/tempo/gain commands accepted live mid-overlap, playback healthy", healthy && directFired, dspLog)
        check("dsp command log populated", app.engine.lastDspLog.contains("echo-out") &&
            app.engine.lastDspLog.contains("tempo-sync") && app.engine.lastDspLog.contains("loudness"),
            app.engine.lastDspLog)
    }
    println(if (failures == 0) "ALL PASS" else "FAILURES: $failures")
    if (failures == 0) 0 else 1
}
