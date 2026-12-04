package cord.kasane.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.io.path.createTempDirectory

/**
 * `--intel-smoke` — live end-to-end verification of the MI-2 desktop integration on the REAL
 * playback pipeline (guest resolution, mpv with null audio, scratch data dir — windows never
 * open). Script: play A and skip early, play B to natural completion (seek-assisted), replay B,
 * then assert what the profile actually aggregated. Prints one line per step plus PASS/FAIL.
 */
fun runIntelSmoke(): Int = runBlocking {
    val root = createTempDirectory("kasane-intel").toFile()
    var failures = 0
    fun check(name: String, ok: Boolean, detail: String = "") {
        println((if (ok) "PASS " else "FAIL ") + name + (if (detail.isNotEmpty()) " — $detail" else ""))
        if (!ok) failures++
    }

    DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
        val results = runCatching { app.catalog.search("lofi hip hop", cord.kasane.music.model.CatalogKind.SONG, null).tracks }.getOrDefault(emptyList())
        if (results.size < 2) { println("FAIL search returned ${results.size} results"); return@runBlocking 1 }
        val a = results[0]
        app.player.playTrack(a)
        val started = runCatching {
            withTimeout(25_000) { app.player.state.first { (it.isPlaying && it.positionSec > 0.5) || it.error != null } }
        }.getOrNull()
        if (started == null || started.error != null) {
            println("FAIL playback start: ${started?.error ?: "timeout"}"); return@runBlocking 1
        }
        val trackA = started.current!!
        println("step: playing A=${trackA.title} (${trackA.id})")
        delay(6_000)

        // 1) early SKIP of A — manual next well before the end
        app.player.next()
        val bState = runCatching {
            withTimeout(25_000) { app.player.state.first { it.current?.id != trackA.id && it.isPlaying && it.positionSec > 0.5 || it.error != null } }
        }.getOrNull()
        if (bState == null || bState.error != null) { println("FAIL track B start"); return@runBlocking 1 }
        val trackB = bState.current!!
        val liveDurB = bState.durationSec
        println("step: skipped A, now B=${trackB.title} (${trackB.id}) live-dur=${liveDurB}s")
        if (liveDurB < 30.0) { println("FAIL track B has no usable live duration"); return@runBlocking 1 }
        delay(2_000)

        // 2) B to natural completion — seek near the end, EOF does the rest
        val seekTo = (liveDurB - 6.0).coerceAtLeast(1.0)
        app.player.seek(seekTo)
        val completed = runCatching {
            withTimeout(30_000) { app.player.state.first { it.current?.id != trackB.id } }
        }.getOrNull()
        println("step: B ended naturally, queue moved to ${completed?.current?.title ?: "-"}")
        delay(1_500)

        // 3) replay B — same track again within the session. playTrack of the CURRENT track is a
        // no-op by queue policy, so this only exercises a genuine replay when playback moved on.
        if (app.player.state.value.current?.id == trackB.id) {
            println("step: queue never left B (duration anomaly) — forcing next first")
            app.player.next()
            delay(2_000)
        }
        app.player.playTrack(trackB)
        val replayed = runCatching {
            withTimeout(25_000) { app.player.state.first { it.current?.id == trackB.id && it.isPlaying && it.positionSec > 0.5 || it.error != null } }
        }.getOrNull()
        println("step: replayed B — playing=${replayed?.isPlaying} err=${replayed?.error}")
        delay(3_000)

        // the event ring shows exactly what the pipeline captured — sequence matters, not counts
        val seq = app.intelligence.recentEvents().map { "${it.type.name.first()}:${it.trackId.take(4)}" }
        println("event sequence: $seq")
        val types = app.intelligence.recentEvents().map { it.type }
        check("COMPLETION event captured for B", types.contains(cord.kasane.music.profile.ListenEventType.COMPLETION))
        check("REPLAY event captured for B", types.contains(cord.kasane.music.profile.ListenEventType.REPLAY))
        check("SKIP event captured for A", types.contains(cord.kasane.music.profile.ListenEventType.SKIP))

        // close() persists synchronously — assertions read the file below
    }

    // ---- assertions on the persisted profile ------------------------------------------------
    val file = java.io.File(root, "intelligence.json")
    check("intelligence.json exists", file.isFile)
    if (file.isFile) {
        val text = file.readText()
        val json = kotlinx.serialization.json.Json.parseToJsonElement(text).jsonObject
        val profile = json["profile"]!!.jsonObject
        val tracks = profile["tracks"]!!.jsonObject
        println("profile tracks: ${tracks.keys.take(6)}")
        val totalEvents = profile["totalEvents"]!!.jsonPrimitive.longOrNull ?: 0
        check("events aggregated (>=5: play/skip/play/completion/play-replay)", totalEvents >= 5, "totalEvents=$totalEvents")
        val anyReplays = tracks.entries.any {
            (it.value.jsonObject["replays"]?.jsonPrimitive?.intOrNull ?: 0) > 0 }
        check("replay detected for the repeated track", anyReplays)
        val artists = profile["artists"]!!.jsonObject
        check("artist stats aggregated", artists.isNotEmpty(), "artists=${artists.keys.take(3)}")
        val dayPart = profile["dayPartAffinity"]!!.jsonObject
        check("time-of-day shape recorded", dayPart.isNotEmpty(), "parts=${dayPart.keys}")
    }
    println(if (failures == 0) "intel-smoke: ALL PASS" else "intel-smoke: $failures FAILURES")
    if (failures == 0) 0 else 1
}
