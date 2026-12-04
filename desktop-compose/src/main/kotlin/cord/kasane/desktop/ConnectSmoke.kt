package cord.kasane.desktop

import cord.kasane.music.connect.toMeta
import cord.kasane.music.model.CatalogKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.io.path.createTempDirectory

/**
 * `--connect-smoke`: two desktop instances in one process, each with its own
 * identity, trust store, player and mpv (no sound). Exercises pairing with
 * codes on both sides, remote state, the current-device rule and a one-tap
 * transfer, plus rejection of an unpaired peer. Prints facts, returns 0 on success.
 */
fun runConnectSmoke(): Int {
    val a = DesktopApp(audioOutput = "null", root = createTempDirectory("kasane-a").toFile(), autoStartConnect = false)
    val b = DesktopApp(audioOutput = "null", root = createTempDirectory("kasane-b").toFile(), autoStartConnect = false)
    val c = DesktopApp(audioOutput = "null", root = createTempDirectory("kasane-c").toFile(), autoStartConnect = false)
    try {
        val ca = a.connect ?: error("A: ${a.connectError}")
        val cb = b.connect ?: error("B: ${b.connectError}")
        val cc = c.connect ?: error("C: ${c.connectError}")
        println("identities: A=${ca.identity.fingerprintHex.take(12)} B=${cb.identity.fingerprintHex.take(12)} (self-signed P-256, distinct=${ca.identity.fingerprintHex != cb.identity.fingerprintHex})")
        ca.manager.start(); cb.manager.start(); cc.manager.start()
        println("listening: A=${ca.manager.port} B=${cb.manager.port} C=${cc.manager.port}")
        return runBlocking {
            // Both sides confirm after comparing: the test checks the codes match, as a person would.
            val codes = linkedMapOf<String, String>()
            val confirmer = launch {
                while (true) {
                    for ((side, m) in listOf("A" to ca.manager, "B" to cb.manager)) m.prompts.value.forEach { p ->
                        if (codes.put(p.promptId, "$side ${if (p.incoming) "incoming" else "outgoing"} ${p.code}") == null) m.confirmPairing(p.promptId, true)
                    }
                    delay(100)
                }
            }
            withTimeout(30_000) { cb.manager.pair("127.0.0.1:${ca.manager.port}") }
            withTimeout(30_000) {
                ca.manager.devices.first { d -> d.any { it.id == cb.identity.deviceId && it.trusted } }
                cb.manager.devices.first { d -> d.any { it.id == ca.identity.deviceId && it.trusted } }
            }
            confirmer.cancel()
            val distinctCodes = codes.values.map { it.substringAfterLast(' ') }.toSet()
            println("pairing prompts: ${codes.values} -> same code on both sides: ${codes.size == 2 && distinctCodes.size == 1}; mutual trust stored")
            val track = a.catalog.search("Daft Punk Around the World", CatalogKind.SONG, null).tracks.first()
            a.player.playTrack(track)
            withTimeout(30_000) { a.player.state.first { it.isPlaying && it.positionSec > 1 } }
            val subscribeAt = System.currentTimeMillis()
            cb.manager.connect(ca.identity.deviceId)
            val seen = withTimeout(15_000) { cb.manager.remoteStates.first { it[ca.identity.deviceId]?.playback == "playing" } }[ca.identity.deviceId]!!
            println("state A->B initial snapshot: ${System.currentTimeMillis() - subscribeAt} ms after connect")
            withTimeout(5_000) { cb.remote.target.first { it == ca.identity.deviceId } }
            println("B sees A: ${seen.track?.title} — ${seen.track?.artist} at ${seen.positionMs / 1000}s, queue=${seen.queue?.size}; B's current device = A")
            cb.remote.send("seek", kotlinx.serialization.json.buildJsonObject { put("positionMs", kotlinx.serialization.json.JsonPrimitive(90_000)) })
            delay(1_500)
            println("B seeks A to 90s: A at ${"%.1f".format(a.player.state.value.positionSec)}s")
            val before = a.player.state.value.positionSec
            cb.remote.transferTo(null)
            val moved = withTimeout(30_000) { b.player.state.first { it.isPlaying && it.positionSec > 0 } }
            delay(1_000)
            val aAfter = a.player.state.value
            println("transfer to B: B plays ${moved.current?.title} from ${"%.1f".format(moved.positionSec)}s (A was at ${"%.1f".format(before)}s); A playing=${aAfter.isPlaying}; B current=${cb.remote.target.value ?: "this computer"}")
            // Pause on the new performer: the source role must persist through pause (§Active device rule 3).
            ca.manager.connect("127.0.0.1:${cb.manager.port}") // by address: no mDNS in the smoke sandbox
            val pauseAt = System.currentTimeMillis()
            b.player.pause()
            withTimeout(15_000) { ca.manager.remoteStates.first { it[cb.identity.deviceId]?.playback == "paused" } }
            println("state B->A 'paused' event latency: ${System.currentTimeMillis() - pauseAt} ms")
            delay(300) // let A's arbiter evaluate the paused report
            val heldWhilePaused = ca.manager.activeDevice.value == cb.identity.deviceId
            println("B paused: A still accepts B as performer=$heldWhilePaused (active=${ca.manager.activeDevice.value ?: "none"}, role=${ca.manager.localRole.value})")
            val resumeAt = System.currentTimeMillis()
            b.player.toggle()
            withTimeout(15_000) { ca.manager.remoteStates.first { it[cb.identity.deviceId]?.playback == "playing" } }
            println("state B->A 'playing' event latency: ${System.currentTimeMillis() - resumeAt} ms")
            val unpaired = runCatching { withTimeout(15_000) { cc.manager.sendCommand(ca.identity.deviceId.let { "127.0.0.1:${ca.manager.port}" }, "pause") } }
            println("unpaired C -> A pause: ${unpaired.exceptionOrNull()?.let { it::class.simpleName + ": " + it.message } ?: "ACCEPTED (bad)"}; A still paused=${!a.player.state.value.isPlaying}")
            val rust = System.getenv("KASANE_RUST_CLI")?.let { cli -> rustInterop(cli, a, ca) }
            val ok = rust != false && codes.size == 2 && distinctCodes.size == 1 && seen.track?.id == track.id && moved.isPlaying &&
                kotlin.math.abs(moved.positionSec - before) < 15 && !aAfter.isPlaying && heldWhilePaused && unpaired.isFailure
            if (ok) 0 else 1
        }
    } finally {
        listOf(a, b, c).forEach { runCatching { it.connect?.manager?.stop(); it.close() } }
    }
}


/**
 * `--offline-smoke`: #30 — a Connect takeover arriving while the receiver is in Offline Only.
 * Two real instances over the real TLS protocol: B's saved store is seeded with a real audio
 * file (the headless verifier yields no savable stream, and the download byte-path is covered
 * by DesktopOfflineTest end-to-end), then B goes offline and plays its local copy while A
 * (online) transfers the same track and later an unsaved one. The saved track must keep playing
 * from the local file, the unsaved one must surface the honest offline error — never mpv's
 * "unrecognized file format" — and the saved bytes must stay intact throughout.
 */
fun runOfflineSmoke(): Int {
    val rootB = createTempDirectory("kasane-ob").toFile()
    val a = DesktopApp(audioOutput = "null", root = createTempDirectory("kasane-oa").toFile(), autoStartConnect = false)
    var b: DesktopApp? = null
    try {
        val ca = a.connect ?: error("A: ${a.connectError}")
        ca.manager.start()
        return runBlocking {
            val track = a.catalog.search("Daft Punk Around the World", CatalogKind.SONG, null).tracks.first()
            // Seed B's saved store before the instance exists: the record and bytes a completed
            // download would have written (a real WAV mpv can parse).
            val wav = wavBytes(20)
            val key = "ytm:${track.id}:140"
            java.io.File(rootB, "offline/saved").mkdirs()
            java.io.File(rootB, "offline/saved/$key").writeBytes(wav)
            java.io.File(rootB, "offline/index.json").writeText(
                """{"records":[{"videoId":"${track.id}","cacheKey":"$key","itag":140,"mimeType":"audio/wav",""" +
                """"contentLength":${wav.size},"state":"saved","pinned":true,"bytesDone":${wav.size},"ranges":[],""" +
                """"track":null,"updatedAt":1,"lastPlayedAt":1}],"transient":[]}""")
            val appB = DesktopApp(audioOutput = "null", root = rootB, autoStartConnect = false)
            b = appB
            val cb = appB.connect ?: error("B: ${appB.connectError}")
            cb.manager.start()
            val confirmer = launch {
                while (true) {
                    for (m in listOf(ca.manager, cb.manager)) m.prompts.value.forEach { p -> m.confirmPairing(p.promptId, true) }
                    delay(100)
                }
            }
            withTimeout(30_000) { cb.manager.pair("127.0.0.1:${ca.manager.port}") }
            withTimeout(30_000) {
                ca.manager.devices.first { d -> d.any { it.id == cb.identity.deviceId && it.trusted } }
                cb.manager.devices.first { d -> d.any { it.id == ca.identity.deviceId && it.trusted } }
            }
            println("paired A<->B")
            ca.manager.connect("127.0.0.1:${cb.manager.port}") // no mDNS in the sandbox
            delay(1_000)
            val file = appB.offline.localFile(track.id) ?: error("seeded record did not survive startup verification")
            val head = file.inputStream().use { it.readBytes().copyOf(64).toList() }
            println("B saved ${track.title} (${file.length()} bytes), state=${appB.offline.record(track.id)?.state}")
            appB.settings.update { it.copy(offlineOnly = true) }
            withTimeout(10_000) { while (appB.offline.blockReason() == null) delay(100) }
            // B plays its local copy in Offline Only — the owner scenario.
            appB.player.playTrack(track)
            withTimeout(30_000) { appB.player.state.first { it.isPlaying && it.positionSec > 1 } }
            println("B plays local copy offline, no network")
            // The exact incident shape: a takeover command for the saved track lands on offline B.
            ca.manager.transferTo(cb.identity.deviceId, cord.kasane.music.connect.Frame.Handoff(
                transferId = "saved-leg", queue = listOf(track.toMeta()), index = 0, positionMs = 5_000, playing = true))
            delay(4_000)
            val afterSaved = appB.player.state.value
            val savedOk = afterSaved.current?.id == track.id && afterSaved.error == null
            println("takeover saved track: playing=${afterSaved.isPlaying} error=${afterSaved.error} -> ${if (savedOk) "OK" else "FAIL"}")
            // Now an unsaved track: a takeover whose queue B has no local copy of — the exact
            // incident shape, a network track landing on an offline performer.
            val other = a.catalog.search("Harder Better Faster Stronger", CatalogKind.SONG, null).tracks.first { it.id != track.id }
            ca.manager.transferTo(cb.identity.deviceId, cord.kasane.music.connect.Frame.Handoff(
                transferId = "unsaved-leg", queue = listOf(other.toMeta()),
                index = 0, positionMs = 0, playing = true))
            delay(4_000)
            val afterUnsaved = appB.player.state.value
            val honest = afterUnsaved.error?.contains("Offline") == true
            val noMpvCorruption = afterUnsaved.error?.contains("unrecognized") != true
            println("takeover unsaved track: error=${afterUnsaved.error} -> honest=$honest no-unrecognized=$noMpvCorruption")
            // The saved file must be byte-identical and the track must still play locally.
            val headAfter = file.inputStream().use { it.readBytes().copyOf(64).toList() }
            val intact = file.length() > 0 && headAfter == head
            appB.player.clearError()
            appB.player.playTrack(track)
            val replayOk = runCatching { withTimeout(20_000) { appB.player.state.first { it.isPlaying && it.positionSec > 0 } } }.isSuccess
            println("saved file intact=$intact, local replay after failed takeover=$replayOk")
            confirmer.cancel()
            if (savedOk && honest && noMpvCorruption && intact && replayOk) 0 else 1
        }
    } finally {
        runCatching { a.connect?.manager?.stop(); a.close() }
        runCatching { b?.connect?.manager?.stop(); b?.close() }
    }
}

/** Silence in a real RIFF/WAV container — mpv parses and plays it like any audio file. */
private fun wavBytes(seconds: Int): ByteArray {
    val rate = 8000
    val dataLen = seconds * rate * 2
    val out = java.io.ByteArrayOutputStream(44 + dataLen)
    fun ascii(v: String) = out.write(v.toByteArray(Charsets.US_ASCII))
    fun intLe(v: Int) { out.write(v and 0xff); out.write(v shr 8 and 0xff); out.write(v shr 16 and 0xff); out.write(v shr 24 and 0xff) }
    fun shortLe(v: Int) { out.write(v and 0xff); out.write(v shr 8 and 0xff) }
    ascii("RIFF"); intLe(36 + dataLen); ascii("WAVE")
    ascii("fmt "); intLe(16); shortLe(1); shortLe(1)
    intLe(rate); intLe(rate * 2); shortLe(2); shortLe(16)
    ascii("data"); intLe(dataLen)
    out.write(ByteArray(dataLen))
    return out.toByteArray()
}

/** Rust CLI (rustls) pairs with desktop instance A and pauses it: proves the certificate and protocol interoperate. */
private suspend fun rustInterop(cli: String, a: DesktopApp, ca: cord.kasane.desktop.connect.DesktopConnect): Boolean {
    val dir = createTempDirectory("kasane-rust").toFile()
    val seen = mutableListOf<String>()
    val confirmer = kotlinx.coroutines.GlobalScope.launch {
        while (true) {
            ca.manager.prompts.value.forEach { p -> if (p.promptId !in seen) { seen += p.promptId; seen += p.code; ca.manager.confirmPairing(p.promptId, true) } }
            delay(100)
        }
    }
    fun run(vararg args: String, input: String = ""): String {
        val pb = ProcessBuilder(listOf(cli, "--data-dir", dir.path) + args).redirectErrorStream(true)
        pb.environment()["KC_MDNS"] = "0"
        val p = pb.start()
        p.outputStream.use { it.write(input.toByteArray()) }
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)
        return out
    }
    return try {
        a.player.toggle().also { delay(1_500) }
        val target = "127.0.0.1:${ca.manager.port}"
        val pairOut = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { run("pair", target, input = "y\n") }
        val rustCode = Regex("is the code (\\d{6})").find(pairOut)?.groupValues?.get(1)
        delay(1_000)
        val playingBefore = a.player.state.value.isPlaying
        val cmdOut = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { run("cmd", target, "pause") }
        delay(800)
        val paused = !a.player.state.value.isPlaying
        println("rust interop: Rust code=$rustCode desktop code=${seen.getOrNull(1)} match=${rustCode != null && rustCode == seen.getOrNull(1)}; " +
            "Rust 'pause' -> ${cmdOut.lines().lastOrNull { it.startsWith("ack") }}; desktop was playing=$playingBefore now paused=$paused")
        rustCode != null && rustCode == seen.getOrNull(1) && playingBefore && paused && cmdOut.contains("ack ok")
    } finally {
        confirmer.cancel()
        dir.deleteRecursively()
    }
}
