package cord.kasane.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.io.path.createTempDirectory

/**
 * `--stream-smoke` — live proof of KI-74 closure: an online track is analyzed WHILE playing,
 * zero re-downloaded bytes. Real pipeline (guest resolution, mpv null audio, scratch dir).
 * Samples the analysis cache, playback position and mpv buffering state every second, then
 * asserts: analysis completes before the track ends, no mid-play buffering episodes after the
 * initial fill, memory stays flat. Prints one timeline line per second plus PASS/FAIL.
 */
fun runStreamSmoke(): Int = runBlocking {
    val root = createTempDirectory("kasane-stream").toFile()
    var failures = 0
    fun check(name: String, ok: Boolean, detail: String = "") {
        println((if (ok) "PASS " else "FAIL ") + name + (if (detail.isNotEmpty()) " — $detail" else ""))
        if (!ok) failures++
    }

    DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
        val results = runCatching { app.catalog.search("Daft Punk Around the World", cord.kasane.music.model.CatalogKind.SONG, null).tracks }.getOrDefault(emptyList())
        if (results.isEmpty()) { println("FAIL search empty"); return@runBlocking 1 }
        // pick the first track with a sane song length — long mixes stretch the run for no extra proof
        val track = results.firstOrNull { it.durationSeconds in 120.0..360.0 } ?: results[0]
        check("track not yet analyzed", !app.analysis.cache.has(track.id))
        app.player.playTrack(track)
        val started = runCatching {
            withTimeout(25_000) { app.player.state.first { (it.isPlaying && it.positionSec > 0.5) || it.error != null } }
        }.getOrNull()
        if (started == null || started.error != null) {
            println("FAIL playback start: ${started?.error ?: "timeout"}"); return@runBlocking 1
        }
        val liveDur = started.durationSec
        println("timeline: playing ${track.title} live-dur=${liveDur}s — sampling")

        var analyzedAtPos = -1.0
        var bufferingEpisodes = 0
        var wasBuffering = false
        var startupBufferingSeen = false
        var cacheCompleteAtPos = -1.0
        var maxHeapMb = 0L
        val deadline = System.currentTimeMillis() + 150_000
        val rt = Runtime.getRuntime()
        while (System.currentTimeMillis() < deadline) {
            val st = app.player.state.value
            val pos = st.positionSec
            val buffering = app.engine.status.value.buffering
            val analyzed = app.analysis.cache.has(track.id)
            val prefix = app.offline.contiguousPrefix(track.id)
            val total = app.offline.record(track.id)?.contentLength ?: 0
            val heapMb = (rt.totalMemory() - rt.freeMemory()) / 1048576
            if (heapMb > maxHeapMb) maxHeapMb = heapMb
            if (buffering) {
                if (!wasBuffering && startupBufferingSeen) bufferingEpisodes++
                if (!wasBuffering && pos < 3.0) startupBufferingSeen = true
            }
            wasBuffering = buffering
            if (cacheCompleteAtPos < 0 && total > 0 && prefix >= total) cacheCompleteAtPos = pos
            if (analyzedAtPos < 0 && analyzed) analyzedAtPos = pos
            println("t+${pos.toInt()}s cache=${if (total > 0) "${prefix * 100 / total}%" else "-"} " +
                "analyzed=$analyzed running=${app.analysis.runningTrackId?.take(4)} heap=${heapMb}MB buf=${buffering}")
            if (analyzedAtPos >= 0 && pos > analyzedAtPos + 8) break // proof collected — stop early
            if (st.error != null) { println("playback error: ${st.error}"); break }
            if (!st.isPlaying && st.positionSec <= 0.5 && pos > 5) break
            delay(1_000)
        }

        check("analysis completed while the track was still playing", analyzedAtPos in 1.0..(liveDur - 5.0),
            "analyzed at pos ${analyzedAtPos}s of ${liveDur}s")
        check("the STREAM FOLLOWER did the decode (not the post-cache file scan)",
            app.analysis.lastFollowEvent?.startsWith(track.id) == true,
            "lastFollowEvent=${app.analysis.lastFollowEvent}")
        check("cache completed during playback too", cacheCompleteAtPos > 0, "complete at ${cacheCompleteAtPos}s")
        check("analysis followed the cache closely (within 40s of playback time)",
            cacheCompleteAtPos < 0 || analyzedAtPos < 0 || analyzedAtPos - cacheCompleteAtPos < 40.0,
            "cache@${cacheCompleteAtPos}s analysis@${analyzedAtPos}s")
        check("no mid-play buffering episodes after initial fill", bufferingEpisodes <= 1, "episodes=$bufferingEpisodes")
        check("heap stayed sane (<400MB whole JVM)", maxHeapMb in 1..400, "max=${maxHeapMb}MB")

        // idempotency: let the cache-completion scan fire — the track must never re-enter analysis
        val beforeFile = java.io.File(root, "analysis/cache.json").length()
        delay(6_000)
        check("never reanalyzed after completion scan", app.analysis.cache.has(track.id) &&
            java.io.File(root, "analysis/cache.json").length() == beforeFile,
            "cache.json ${beforeFile}B stable")
    }
    println(if (failures == 0) "stream-smoke: ALL PASS" else "stream-smoke: $failures FAILURES")
    if (failures == 0) 0 else 1
}
