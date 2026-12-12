package cord.kasane.desktop.audio

import cord.kasane.music.audio.EqualizerSettings
import cord.kasane.music.audio.EqualizerPreset
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.Assume.assumeTrue
import kotlin.test.*
import kotlin.io.path.createTempDirectory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.File

/** Opt-in real mpv, generated local audio, null output; no user files/network. */
class MixEqualizerLiveTest {
    private fun wave(file: File, frequency: Double, seconds: Int = 15) {
        val frames = 48000 * seconds
        val b = ByteBuffer.allocate(44 + frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + frames * 2); b.put("WAVEfmt ".toByteArray())
        b.putInt(16); b.putShort(1); b.putShort(1); b.putInt(48000); b.putInt(96000); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(frames * 2)
        repeat(frames) { i -> b.putShort((kotlin.math.sin(2 * Math.PI * frequency * i / 48000) * 4000).toInt().toShort()) }
        file.writeBytes(b.array())
    }
    private fun filters(engine: MpvEngine): String {
        val field = MpvEngine::class.java.getDeclaredField("socket").apply { isAccessible = true }
        val path = field.get(engine) as java.nio.file.Path
        java.nio.channels.SocketChannel.open(java.net.StandardProtocolFamily.UNIX).use { channel ->
            channel.connect(java.net.UnixDomainSocketAddress.of(path))
            channel.write(ByteBuffer.wrap("{\"command\":[\"get_property\",\"af\"],\"request_id\":991}\n".toByteArray()))
            channel.configureBlocking(false)
            val bytes = ByteBuffer.allocate(8192)
            val text = StringBuilder()
            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline) {
                val count = channel.read(bytes)
                if (count > 0) {
                    bytes.flip(); text.append(Charsets.UTF_8.decode(bytes)); bytes.clear()
                    for (line in text.lines().dropLast(1)) {
                        val json = runCatching { org.json.JSONObject(line) }.getOrNull() ?: continue
                        if (json.optInt("request_id") == 991) {
                            assertEquals("success", json.optString("error"))
                            return json.getJSONArray("data").toString()
                        }
                    }
                }
                Thread.sleep(10)
            }
            error("mpv filter query timed out")
        }
    }

    @Test fun `real mpv promotes prepared audio without position reset`() = runBlocking {
        assumeTrue(System.getenv("KASANE_DSP_LIVE") == "1")
        val root = createTempDirectory("kasane-mix-live").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val decks = mutableListOf<MpvEngine>()
        val engine = OverlapEngine("null", scope) { MpvEngine(it).also { deck -> decks += deck } }
        try {
            val a = File(root, "a.wav"); val b = File(root, "b.wav")
            wave(a, 220.0); wave(b, 330.0)
            engine.setVolume(0.0)
            engine.setEqualizer(EqualizerSettings(true, EqualizerPreset.BASS.gains))
            engine.load(a.absolutePath, null, 0.0, true)
            withTimeout(10000) { engine.status.first { !it.idle && !it.buffering && it.positionSec > 0.2 } }
            engine.prepareOverlap(b.absolutePath, null, 3.0, "live:B")
            withTimeout(10000) { while (engine.standbyStatus()?.let { !it.idle && !it.buffering } != true) delay(50) }
            val complete = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(10000) { engine.events.first { it == AudioEngine.Event.TransitionComplete("live:B") } }
            }
            assertTrue(filters(decks[0]).contains("kasane-eq"), "outgoing EQ installed")
            assertTrue(filters(decks[1]).contains("kasane-eq"), "incoming EQ installed")
            engine.beginOverlap(1.0)
            complete.await()
            val atHandoff = engine.status.value.positionSec
            assertTrue(atHandoff >= 3.5, "handoff position=$atHandoff")
            delay(1500)
            val after = engine.status.value.positionSec
            assertTrue(after > atHandoff + 0.8, "incoming continued: $atHandoff -> $after")
            assertNull(engine.standbyStatus())
            assertEquals(0.0, engine.status.value.volume)
            engine.setEqualizer(EqualizerSettings())
            delay(200)
            val remainingFilters = filters(decks[1])
            assertFalse(remainingFilters.contains("kasane-eq"), "EQ bypass removes only its own filter")
            assertTrue(remainingFilters.contains("silencedetect"), "other DSP survives EQ bypass")
            println("LIVE_MIX_EQ_PASS handoff=$atHandoff continued=$after volume=0")
        } finally { engine.close(); scope.cancel(); root.deleteRecursively() }
    }
    @Test fun sixSecondSeekReplay() = runBlocking {
        assumeTrue(System.getenv("KASANE_DSP_LIVE") == "1")
        val root = createTempDirectory("mix-rewind").toFile()
        try {
            File(root, "settings.json").writeText("""{"offlineOnly":true,"connectEnabled":false,"enrichMetadata":false,"onboardingDone":true,"sessionMode":"GUEST","volume":0.0,"mixMode":"AUTOMIX","mixCrossfadeSec":6.0}""")
            cord.kasane.desktop.DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
                app.player.setVolume(0f)
                app.localLibrary.importFiles(listOf(File(root,"a.wav").also { wave(it,220.0,42) },
                    File(root,"b.wav").also { wave(it,330.0,42) }))
                val tracks = app.localLibrary.tracks.value
                val outro = cord.kasane.music.analysis.Segment(23f,42f,1,2)
                val dsp = cord.kasane.music.analysis.TrackAnalysis(cord.kasane.music.analysis.TrackAnalysis.ALGO_VERSION,
                    durationSec = 42f, structure = listOf(outro))
                tracks.forEach { app.analysis.cache.put(it.id,dsp,512L) }
                app.player.playCollection(tracks)
                withTimeout(15000) { app.player.state.first { it.isPlaying && it.positionSec > .2 } }
                app.player.seek(21.0)
                withTimeout(22000) { app.player.state.first { (it.liveTransition?.progress ?: 0f) > .08f } }
                println("first fade ${app.player.state.value.positionSec}")
                app.player.seek(20.0)
                assertNull(app.engine.transitionProgress)
                delay(11500)
                println("after rewind index=${app.player.state.value.index} position=${app.player.state.value.positionSec}")
                assertEquals(0, app.player.state.value.index)
                withTimeout(15000) { app.player.state.first { it.index == 1 && it.isPlaying } }
                Unit
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun `real player replays a cancelled mix and keeps incoming position`() = runBlocking {
        assumeTrue(System.getenv("KASANE_DSP_LIVE") == "1")
        val root = createTempDirectory("kasane-player-mix-live").toFile()
        File(root, "settings.json").writeText("""{"offlineOnly":true,"connectEnabled":false,"enrichMetadata":false,"onboardingDone":true,"sessionMode":"GUEST","volume":0.0,"mixMode":"CROSSFADE","mixCrossfadeSec":2.0}""")
        val a = File(root, "a.wav"); val b = File(root, "b.wav")
        wave(a, 220.0); wave(b, 330.0)
        try {
            cord.kasane.desktop.DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
                app.engine.setVolume(0.0)
                app.player.setVolume(0f)
                app.localLibrary.importFiles(listOf(a, b))
                val tracks = app.localLibrary.tracks.value
                assertEquals(2, tracks.size)
                app.player.playCollection(tracks, startIndex = 0)
                withTimeout(15000) { app.player.state.first { it.isPlaying && it.positionSec > 0.2 } }
                app.player.seek(12.5)
                withTimeout(10000) { app.player.state.first { (it.liveTransition?.progress ?: 0f) > 0.05f } }
                app.player.seek(9.0) // cancel the first run; same pair must be eligible again
                assertEquals(0f, app.player.state.value.liveTransition?.progress ?: 0f,
                    "old fade is cancelled; a freshly preloading cover may already exist")
                withTimeout(15000) { app.player.state.first { it.index == 1 && it.isPlaying } }
                val at = app.player.state.value.positionSec
                delay(1200)
                val continued = app.player.state.value.positionSec
                assertTrue(at > 0.8, "incoming playhead survived promotion: $at")
                assertTrue(continued > at + 0.5, "incoming does not restart: $at -> $continued")
                assertEquals(1, app.player.state.value.index)
                assertEquals("offline", app.player.lastSource)
                val completions = app.intelligence.recentEvents().count {
                    it.trackId == tracks[0].id && it.type == cord.kasane.music.profile.ListenEventType.COMPLETION
                }
                assertEquals(1, completions, "a completed mix records one completion, not a skip")
                app.player.playIndex(0)
                withTimeout(10000) { app.player.state.first { it.index == 0 && it.isPlaying && it.positionSec > 0.1 } }
                app.player.seek(12.5)
                withTimeout(10000) { app.player.state.first { (it.liveTransition?.progress ?: 0f) > 0.05f } }
                app.player.toggle()
                withTimeout(3000) { app.player.state.first { !it.isPlaying } }
                app.player.mixSettings = app.player.mixSettings.copy(mode = cord.kasane.music.automix.MixMode.OFF)
                assertNull(app.engine.standbyStatus(), "Off cancels even while paused")
                app.player.seek(12.5)
                app.player.mixSettings = app.player.mixSettings.copy(mode = cord.kasane.music.automix.MixMode.CROSSFADE)
                app.player.toggle()
                withTimeout(10000) { app.player.state.first { (it.liveTransition?.progress ?: 0f) > 0.05f } }
                app.player.next()
                assertNull(app.engine.standbyStatus(), "manual Next drops the old incoming deck synchronously")
                withTimeout(10000) { app.player.state.first { it.index == 1 && it.isPlaying } }
                println("LIVE_PLAYER_MIX_PASS cancelled_and_rearmed=true manual_next_cancelled=true handoff=$at continued=$continued volume=0")
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun `real player skips analyzed silence with an effective opt out`() = runBlocking {
        assumeTrue(System.getenv("KASANE_DSP_LIVE") == "1")
        val root = createTempDirectory("kasane-silence-live").toFile()
        File(root, "settings.json").writeText("""{"offlineOnly":true,"connectEnabled":false,"enrichMetadata":false,"onboardingDone":true,"sessionMode":"GUEST","volume":0.0}""")
        val audio = File(root, "silence.wav")
        wave(audio, 220.0)
        val pcm = audio.readBytes()
        for (range in listOf(0.0 to 2.0, 6.0 to 8.0, 13.0 to 15.0))
            pcm.fill(0, 44 + (range.first * 48000).toInt() * 2, 44 + (range.second * 48000).toInt() * 2)
        audio.writeBytes(pcm)
        try {
            cord.kasane.desktop.DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
                app.player.setVolume(0f)
                app.localLibrary.importFiles(listOf(audio))
                val track = app.localLibrary.tracks.value.single()
                val silence = listOf(cord.kasane.music.playback.SkipInterval(0.0, 1.9),
                    cord.kasane.music.playback.SkipInterval(6.1, 7.9), cord.kasane.music.playback.SkipInterval(13.1, 15.0))
                app.analysis.cache.put(track.id, cord.kasane.music.analysis.TrackAnalysis(
                    version = cord.kasane.music.analysis.TrackAnalysis.ALGO_VERSION, durationSec = 15f, silence = silence), 1000)
                app.player.playCollection(listOf(track), 0)
                withTimeout(10000) { app.player.state.first { it.isPlaying && it.positionSec >= 1.9 } }
                app.player.seek(6.3)
                withTimeout(5000) { app.player.state.first { it.positionSec >= 7.9 } }
                app.settings.update { it.copy(skipSilence = false) }
                app.player.seek(6.3)
                delay(500)
                val optOutPosition = app.player.state.value.positionSec
                assertTrue(optOutPosition in 6.3..7.5, "silence remains after opt out: $optOutPosition")
                app.settings.update { it.copy(skipSilence = true) }
                app.player.seek(13.3)
                withTimeout(5000) { app.player.state.first { !it.isPlaying && it.positionSec >= 13.0 } }
                println("LIVE_SILENCE_PASS intro=true middle=true outro=true opt_out_position=$optOutPosition volume=0")
            }
        } finally { root.deleteRecursively() }
    }

}
