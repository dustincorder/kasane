package cord.kasane.desktop

import cord.kasane.music.model.CatalogKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * `--smoke [query]`: the real end-to-end flow without a window or sound
 * (mpv `--ao=null`): Home shelves, search, stream resolution, decoding,
 * position advance, next track. Prints facts only, never URLs.
 */
fun runSmoke(query: String): Int = DesktopApp(audioOutput = "null", root = kotlin.io.path.createTempDirectory("kasane-smoke").toFile(), autoStartConnect = false).use { app ->
    runBlocking {
        val home = app.catalog.home(null)
        println("home: ${home.shelves.size} shelves, first: ${home.shelves.take(3).joinToString { "\"${it.title}\" (${it.items.size})" }}")
        val results = app.catalog.search(query, CatalogKind.SONG, null).tracks
        println("search \"$query\": ${results.size} songs, first: ${results.firstOrNull()?.let { "${it.title} — ${it.artist} [${it.id}] art=${it.thumbnailUri != null}" }}")
        val track = results.firstOrNull() ?: return@runBlocking 1.also { println("FAIL no results") }
        app.player.playTrack(track)
        val playing = runCatching { withTimeout(25_000) { app.player.state.first { it.isPlaying && it.positionSec > 0.5 || it.error != null } } }.getOrNull()
        if (playing == null || playing.error != null) return@runBlocking 1.also { println("FAIL playback: ${playing?.error ?: "timeout"}") }
        delay(3_000)
        val s = app.player.state.value
        println("playing: ${s.current?.title} pos=${"%.1f".format(s.positionSec)}s dur=${"%.0f".format(s.durationSec)}s queue=${s.queue.size} (radio appended)")
        app.player.seek(60.0); delay(1_500)
        println("after seek(60): pos=${"%.1f".format(app.player.state.value.positionSec)}s")
        app.player.toggle(); delay(800)
        val paused = app.player.state.value
        println("after pause: playing=${paused.isPlaying}")
        app.player.toggle()
        app.player.next()
        val nextState = runCatching { withTimeout(25_000) { app.player.state.first { it.index == 1 && it.isPlaying && it.positionSec > 0.5 || it.error != null } } }.getOrNull()
        println("next: ${nextState?.current?.title ?: "-"} — ${nextState?.current?.artist ?: ""} playing=${nextState?.isPlaying} error=${nextState?.error}")
        if (nextState?.isPlaying == true && !paused.isPlaying) 0 else 1
    }
}

/** `--mpris [seconds] [videoId]`: register the MPRIS2 name on the session bus, hold it. */
fun runMpris(seconds: Int, videoId: String?): Int =
    DesktopApp(audioOutput = "null", root = kotlin.io.path.createTempDirectory("kasane-mpris").toFile(), autoStartConnect = false).use { app ->
        check(app.mpris.start()) { "mpris: could not register on the session bus" }
        println("mpris: ${if (BuildInfo.isNightly) "kasane.nightly" else "kasane"} registered")
        if (videoId != null) runBlocking {
            app.player.playTrack(cord.kasane.music.model.Track(videoId, "MPRIS check", "Kasane", durationSeconds = 200.0))
            runCatching {
                withTimeout(25_000) {
                    app.player.state.first { it.isPlaying && it.positionSec > 0.5 || it.error != null }
                }
            }.getOrNull()?.let { println("mpris: playback=${it.isPlaying} error=${it.error}") }
        }
        Thread.sleep(seconds * 1000L)
        0
    }

/** `--idle [seconds]`: build the full desktop stack (no window, no sound), then sleep. */
fun runIdle(seconds: Int): Int {
    val t0 = System.nanoTime()
    DesktopApp(audioOutput = "null", root = kotlin.io.path.createTempDirectory("kasane-idle").toFile(), autoStartConnect = false).use {
        println("EVT ready ${(System.nanoTime() - t0) / 1_000_000}")
        Thread.sleep(seconds * 1000L)
    }
    return 0
}

/**
 * `--playback-smoke`: real persistence round-trip on one data dir. Phase A plays a track,
 * flips modes/volume and exits WITHOUT close() — as a kill would, relying on the periodic
 * writer. Phase B builds a fresh DesktopApp on the same root and checks the restored state.
 */
fun runPlaybackSmoke(): Int {
    val root = kotlin.io.path.createTempDirectory("kasane-persist").toFile()
    val a = DesktopApp(audioOutput = "null", root = root, autoStartConnect = false)
    var b: DesktopApp? = null
    try {
        runBlocking {
            val t = a.catalog.search("Daft Punk Around the World", CatalogKind.SONG, null).tracks.first()
            a.player.playTrack(t)
            withTimeout(30_000) { a.player.state.first { it.isPlaying && it.positionSec > 3 } }
            a.player.setVolume(0.45f)
            a.player.toggleShuffle()
            a.player.cycleRepeat()
            delay(3_000) // let the periodic writer land — no close() here, as a kill leaves it
        }
        val saved = a.playbackPersistence.let { cord.kasane.music.playback.JsonPlaybackStateStore(java.io.File(root, "playback.json")).read() }
            ?: error("playback.json was not written")
        println("persisted: idx=${saved.index} pos=${"%.1f".format(saved.positionMs / 1000.0)} vol=${saved.volume} shuffle=${saved.shuffle} repeat=${saved.repeat} queue=${saved.queue.size}")
        b = DesktopApp(audioOutput = "null", root = root, autoStartConnect = false)
        val s = b!!.player.state.value
        val posDelta = s.positionSec - saved.positionMs / 1000.0
        println("restored: idx=${s.index} pos=${"%.1f".format(s.positionSec)} vol=${s.volume} shuffle=${s.shuffle} repeat=${s.repeat} queue=${s.queue.size} playing=${s.isPlaying} err=${s.error}")
        val ok = s.queue.map { it.id } == saved.queue.map { it.id } &&
            s.index == saved.index && posDelta >= -1.0 && posDelta < 10.0 &&
            s.shuffle == saved.shuffle && s.repeat.name.lowercase() == saved.repeat &&
            kotlin.math.abs(s.volume - saved.volume) < 0.05 && !s.isPlaying
        println(if (ok) "restore OK" else "restore MISMATCH")
        return if (ok) 0 else 1
    } finally {
        runCatching { a.close() }
        runCatching { b?.close() }
    }
}

/** `--play QUERY... SECONDS`: play the first song result headless and print the position every 5 s. */
fun runPlay(args: List<String>): Int = DesktopApp(audioOutput = "null", root = kotlin.io.path.createTempDirectory("kasane-play").toFile(), autoStartConnect = false).use { app ->
    val seconds = args.last().toIntOrNull() ?: 60
    val query = args.dropLast(1).joinToString(" ")
    runBlocking {
        val t = app.catalog.search(query, CatalogKind.SONG, null).tracks.first()
        app.player.playTrack(t)
        repeat(seconds / 5) {
            delay(5_000)
            val s = app.player.state.value
            println("t=${(it + 1) * 5}s ${s.current?.title} idx=${s.index} pos=${"%.1f".format(s.positionSec)} playing=${s.isPlaying} source=${app.player.lastSource} err=${s.error} note=${app.player.lastSourceNote}")
        }
    }
    0
}
