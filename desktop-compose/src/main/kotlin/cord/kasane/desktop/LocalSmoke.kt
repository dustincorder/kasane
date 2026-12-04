package cord.kasane.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * `--local-smoke` — live proof of the desktop local-music import: real ffmpeg-generated
 * fixtures (tagged mp3 with embedded art, flac in a subfolder, tagless ogg, zip with a
 * tagged m4a + a non-audio payload), imported through the manager into a scratch data dir,
 * then asserted end to end: tags/art/dedup in the index, mpv playback of the file path,
 * analysis decoding straight from disk. Prints PASS/FAIL lines; exit 0 when all pass.
 */
fun runLocalSmoke(): Int = runBlocking {
    val fixtures = createTempDirectory("kasane-local-fixtures").toFile()
    val root = createTempDirectory("kasane-local").toFile()
    var failures = 0
    fun check(name: String, ok: Boolean, detail: String = "") {
        println((if (ok) "PASS " else "FAIL ") + name + (if (detail.isNotEmpty()) " — $detail" else ""))
        if (!ok) failures++
    }

    // --- fixtures: real audio, real tags, one embedded cover ---
    fun sh(vararg cmd: String): Boolean = runCatching {
        ProcessBuilder(*cmd).redirectErrorStream(true).start().also { it.inputStream.readBytes(); it.waitFor() }.exitValue() == 0
    }.getOrDefault(false)
    val artPng = File(fixtures, "cover.png")
    sh("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "color=c=red:s=64x64:d=0.1", "-frames:v", "1", artPng.absolutePath)
    val musicDir = File(fixtures, "music").apply { mkdirs() }
    val subDir = File(musicDir, "sub").apply { mkdirs() }
    val mp3 = File(musicDir, "Test Ensemble - Glass Horizon.mp3")
    val mp3ok = sh("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=440:duration=5",
        "-i", artPng.absolutePath, "-map", "0:a", "-map", "1:v", "-c:a", "libmp3lame", "-c:v", "copy",
        "-id3v2_version", "3", "-metadata", "title=Glass Horizon", "-metadata", "artist=Test Ensemble",
        "-metadata", "album=Fixture Album", "-metadata:s:v", "title=cover", "-metadata:s:v", "comment=Cover (front)",
        mp3.absolutePath)
    val flac = File(subDir, "01 - Sub Artist - Deep Cut.flac")
    val flacok = sh("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=330:duration=4",
        "-c:a", "flac", "-metadata", "title=Deep Cut", "-metadata", "artist=Sub Artist", flac.absolutePath)
    val ogg = File(musicDir, "plain-jane.ogg") // tagless on purpose — filename fallback path
    val oggok = sh("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=550:duration=3", "-c:a", "libvorbis", ogg.absolutePath)
    val garbage = File(musicDir, "broken.mp3").apply { writeText("this is not audio at all") }
    val zipStage = File(fixtures, "zipstage").apply { mkdirs() }
    val m4a = File(zipStage, "Archive Piece.m4a")
    sh("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=660:duration=4",
        "-c:a", "aac", "-metadata", "title=Archive Piece", "-metadata", "artist=Zip Performer", m4a.absolutePath)
    File(zipStage, "notes.txt").writeText("not audio — must be skipped honestly")
    val zip = File(fixtures, "import.zip")
    sh("sh", "-c", "cd '${zipStage.absolutePath}' && zip -q -r '${zip.absolutePath}' .")
    check("fixtures generated", mp3ok && flacok && oggok && mp3.exists() && zip.exists(),
        "mp3=$mp3ok flac=$flacok ogg=$oggok zip=${zip.exists()}")

    DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
        // --- folder import: recursive scan, dedup, honest skips ---
        val r1 = app.localLibrary.importFolder(musicDir)
        println("timeline: folder import -> $r1")
        check("folder import: 3 audio files imported", r1.imported == 3, "$r1")
        check("folder import: garbage counted undecodable, not crashed", r1.skippedUndecodable == 1, "$r1")
        val tracks = app.localLibrary.tracks.value
        val glass = tracks.firstOrNull { it.title == "Glass Horizon" }
        check("tags: title/artist/album from the mp3", glass != null && glass.artist == "Test Ensemble" && glass.album == "Fixture Album",
            tracks.map { "${it.title}/${it.artist}" }.toString())
        val artPath = glass?.thumbnailUri?.removePrefix("file://")
        check("tags: embedded artwork extracted to a sidecar",
            glass?.thumbnailUri?.startsWith("file://") == true && artPath != null && File(artPath).length() > 100)
        val jane = tracks.firstOrNull { it.streamUri?.contains("plain-jane") == true }
        check("tagless ogg falls back to filename", jane != null && jane.title == "plain-jane", jane?.title ?: "absent")
        val deep = tracks.firstOrNull { it.title == "Deep Cut" }
        check("subfolder flac imported recursively with tags", deep != null && deep.artist == "Sub Artist")
        check("ids are local-namespaced", tracks.all { it.id.startsWith("local:") && it.isLocal })

        // --- dedup: reimporting the same folder is a no-op ---
        val r2 = app.localLibrary.importFolder(musicDir)
        check("reimport dedups by name", r2.imported == 0, "$r2")

        // --- zip import: shared extractor, audio-only payload ---
        val r3 = app.localLibrary.importZip(zip)
        println("timeline: zip import -> $r3")
        check("zip import: m4a imported with tags", r3.imported == 1 && tracks.any { it.title == "Archive Piece" } ||
            app.localLibrary.tracks.value.any { it.title == "Archive Piece" && it.artist == "Zip Performer" }, "$r3")
        check("zip non-audio payload skipped honestly", r3.skippedUnsupported >= 1, "$r3")

        // --- persistence: index file exists and survives a reload ---
        val indexFile = File(root, "local_music_index.json")
        check("index persisted in the data dir", indexFile.exists() && indexFile.readText().contains("Glass Horizon"))
        val reloaded = cord.kasane.desktop.locallibrary.DesktopLocalLibrary(root)
        check("index survives a reload (manager restart)", reloaded.tracks.value.size == app.localLibrary.tracks.value.size,
            "${reloaded.tracks.value.size} vs ${app.localLibrary.tracks.value.size}")

        // --- playback: a local track plays through the real player+mpv ---
        val target = glass ?: tracks.first()
        app.player.playCollection(listOf(target), 0)
        val playing = runCatching {
            withTimeout(20_000) { app.player.state.first { (it.isPlaying && it.positionSec > 0.3) || it.error != null } }
        }.getOrNull()
        check("local track plays through mpv", playing != null && playing.error == null && playing.isPlaying,
            playing?.error ?: "timeout")
        check("playback resolved from the file itself", app.streams.lastSource == "offline" || app.streams.lastSource.isEmpty(),
            app.streams.lastSource)

        // --- analysis: decode straight from disk lands in the versioned cache ---
        val deadline = System.currentTimeMillis() + 45_000
        var analyzed = 0
        while (System.currentTimeMillis() < deadline) {
            analyzed = app.localLibrary.tracks.value.count { app.analysis.cache.has(it.id) }
            if (analyzed >= tracks.size) break
            delay(1_000)
        }
        check("imported tracks analyzed from disk into the cache", analyzed >= tracks.size,
            "$analyzed of ${tracks.size}")
    }

    println(if (failures == 0) "ALL PASS" else "FAILURES: $failures")
    if (failures == 0) 0 else 1
}
