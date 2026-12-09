package cord.kasane.desktop

import cord.kasane.music.model.CatalogKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.io.path.createTempDirectory

/**
 * `--automix-record QUERY_A QUERY_B [fadeSec] [leadSec]`: plays two real songs (guest, no account) through the real mpv pair and
 * the real audio output so an external recorder (pw-record/parec on the output) captures what is actually heard. Output
 * goes wherever PULSE_SINK points. Prints wall-clock epoch-ms marks for the events so the recording can be aligned.
 * Not a pass/fail check: judge the recording (see scripts/analyze_transition.py).
 */
fun runAutomixRecord(args: List<String>): Int = runBlocking {
    val queryA = args.getOrNull(0) ?: return@runBlocking 2
    val queryB = args.getOrNull(1) ?: return@runBlocking 2
    val fade = args.getOrNull(2)?.toDoubleOrNull() ?: 8.0
    val lead = args.getOrNull(3)?.toDoubleOrNull() ?: 75.0
    fun mark(text: String) = println("rec: t=${System.currentTimeMillis()} $text")
    DesktopApp(audioOutput = System.getenv("KASANE_REC_OUTPUT") ?: error("set KASANE_REC_OUTPUT=pulse@pulse/<isolated sink>"), root = createTempDirectory("kasane-rec").toFile(), autoStartConnect = false).use { app ->
        app.settings.update { it.copy(mixMode = "AUTOMIX", mixCrossfadeSec = fade, mixOnlineCandidates = false) }
        suspend fun pick(query: String) = app.catalog.search(query, CatalogKind.SONG, null).tracks
            .firstOrNull { it.durationSeconds == 0.0 || it.durationSeconds in 120.0..420.0 } ?: error("no song for $query")
        val a = pick(queryA); val b = pick(queryB)
        mark("A=${a.title} / ${a.artist} dur=${a.durationSeconds} B=${b.title} / ${b.artist} dur=${b.durationSeconds} fade=$fade")
        app.player.playCollection(listOf(a, b), 0)
        val started = withTimeout(40_000) { app.player.state.first { (it.isPlaying && it.positionSec > 0.5) || it.error != null } }
        if (started.error != null) { mark("FAIL ${started.error}"); return@runBlocking 1 }
        // Silent until the caller has verified that every mpv stream sits on the isolated sink and touches the go-file.
        app.player.setVolume(0f)
        val go = java.io.File(System.getenv("KASANE_REC_GO") ?: "/tmp/kasane-rec-go")
        mark("A loaded, muted; waiting for ${go.path}")
        withTimeout(120_000) { while (!go.exists()) delay(200) }
        app.player.setVolume(0.35f)
        mark("A playing dur=${started.durationSec}")
        // Let the analysis follow the real playback for a while, then jump close to the transition.
        delay(25_000)
        mark("analysis A cached=${(app.analysis.analysisFor(a.id) != null)}")
        app.player.seek((started.durationSec - lead).coerceAtLeast(5.0))
        mark("seek to ${started.durationSec - lead}")
        var lastEvent = ""
        val end = System.currentTimeMillis() + (lead + 60) * 1000
        var sawB = -1L
        while (System.currentTimeMillis() < end) {
            val ev = app.player.lastMixEvent
            if (ev != lastEvent) { lastEvent = ev; mark("event $ev") }
            val st = app.player.state.value
            if (st.current?.id == b.id && sawB < 0) { sawB = System.currentTimeMillis(); mark("B is current; tool=${st.transitionTool} match=${st.transitionMatchPct} bAnalysis=${(app.analysis.analysisFor(b.id) != null)}") }
            if (sawB > 0 && System.currentTimeMillis() - sawB > 25_000) break
            delay(200)
        }
        mark("done; log='${app.engine.lastDspLog}' ramp='${app.engine.lastRampLog.take(160)}'")
    }
    0
}
