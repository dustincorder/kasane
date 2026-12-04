package cord.kasane.desktop.offline

import com.sun.net.httpserver.HttpServer
import cord.kasane.desktop.DesktopSettings
import cord.kasane.desktop.audio.AudioEngine
import cord.kasane.desktop.connect.DesktopPlayerAdapter
import cord.kasane.desktop.library.LocalLibrary
import cord.kasane.desktop.playback.DesktopPlayer
import cord.kasane.desktop.playback.OfflineStreamSource
import cord.kasane.desktop.playback.PlaybackStream
import cord.kasane.desktop.playback.StreamSource
import cord.kasane.music.connect.CmdException
import cord.kasane.music.connect.Frame
import cord.kasane.music.connect.TrackMeta
import cord.kasane.music.model.Track
import cord.kasane.music.provider.RadioPage
import cord.kasane.music.provider.ResolvedAudioStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Connect takeover arriving while Offline Only is on (#30): a downloaded track must play from
 * its local copy, an unsaved one must fail with the honest offline error — never an engine
 * "unrecognized file format" and never a corrupted saved file.
 */
class OfflineHandoffTest {
    private class RecordingEngine : AudioEngine {
        private val _status = MutableStateFlow(AudioEngine.Status())
        override val status: StateFlow<AudioEngine.Status> = _status
        private val _events = MutableSharedFlow<AudioEngine.Event>(extraBufferCapacity = 16)
        override val events: SharedFlow<AudioEngine.Event> = _events.asSharedFlow()
        val loads = mutableListOf<String>()
        override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {
            loads += url
            _status.value = _status.value.copy(idle = false, paused = !play, positionSec = startSec, durationSec = 200.0)
        }
        override fun setPaused(paused: Boolean) { _status.value = _status.value.copy(paused = paused) }
        override fun seek(sec: Double) { _status.value = _status.value.copy(positionSec = sec) }
        override fun setVolume(percent: Double) { _status.value = _status.value.copy(volume = percent) }
        override fun stop() { _status.value = _status.value.copy(idle = true, paused = true) }
        override fun close() {}
    }

    private class DeadStreams : StreamSource {
        override val lastSource get() = "dead"
        override val lastSourceNote get() = ""
        override suspend fun resolve(videoId: String, forceRefresh: Boolean) =
            throw OfflineModeException()
        override fun consumeCutOff(videoId: String) = false
    }

    private class AudioServer(val bytes: ByteArray) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { it.start() }
        val url = "http://127.0.0.1:${server.address.port}/audio"
        init {
            server.createContext("/audio") { ex ->
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
                ex.close()
            }
        }
        override fun close() = server.stop(0)
    }

    private class Rig(server: AudioServer, root: File) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val settings = DesktopSettings(File(root, "prefs.json"))
        val offline = DesktopOffline(root, OkHttpClient(), scope, settings, resolveForSave = { id ->
            ResolvedAudioStream(server.url, itag = 140, mimeType = "audio/mp4",
                expiresAtMs = Long.MAX_VALUE, contentLength = server.bytes.size.toLong())
        })
        val engine = RecordingEngine()
        val player = DesktopPlayer(scope, engine, OfflineStreamSource(DeadStreams(), offline),
            cord.kasane.desktop.playback.RadioSource { _, _ -> RadioPage(emptyList(), null) },
            LocalLibrary(File(root, "library.json")))
        val adapter = DesktopPlayerAdapter(player, scope)
        fun done() = scope.cancel()
    }

    private suspend fun Rig.awaitSettled() = withTimeout(5_000) {
        while (player.state.value.isLoading) delay(25)
    }

    private fun meta(t: Track) = TrackMeta(id = t.id, title = t.title, artist = t.artist,
        durationMs = (t.durationSeconds * 1000).toLong())

    @Test fun handoffToASavedTrackPlaysTheLocalFile() = runBlocking {
        val server = AudioServer(ByteArray(300 * 1024) { (it * 17 % 251).toByte() })
        server.use {
            val root = createTempDirectory("handoff-saved").toFile()
            val r = Rig(server, root)
            try {
                val t = Track("savedTrk001", "Last of me", "Artist")
                r.offline.save(listOf(t))
                withTimeout(15_000) { while (r.offline.record(t.id)?.state != "saved") delay(25) }
                val file = r.offline.localFile(t.id)!!
                r.settings.update { it.copy(offlineOnly = true) }

                r.adapter.handoff(Frame.Handoff("t1", queue = listOf(meta(t)), index = 0, positionMs = 30_000, playing = true))
                r.awaitSettled()

                assertEquals(listOf(file.absolutePath), r.engine.loads)
                assertTrue(r.player.state.value.isPlaying)
                assertEquals(30.0, r.player.state.value.positionSec)
                assertEquals(server.bytes.toList(), file.readBytes().toList())
            } finally { r.done() }
        }
    }

    @Test fun handoffToAnUnsavedTrackFailsHonestlyAndKeepsLocalPlaybackAlive() = runBlocking {
        val server = AudioServer(ByteArray(300 * 1024) { (it * 29 % 251).toByte() })
        server.use {
            val root = createTempDirectory("handoff-unsaved").toFile()
            val r = Rig(server, root)
            try {
                val saved = Track("savedTrk001", "Last of me", "Artist")
                val remote = Track("remoteTrk01", "Network only", "Artist")
                r.offline.save(listOf(saved))
                withTimeout(15_000) { while (r.offline.record(saved.id)?.state != "saved") delay(25) }
                val file = r.offline.localFile(saved.id)!!
                r.settings.update { it.copy(offlineOnly = true) }

                r.player.playTrack(saved)
                r.awaitSettled()
                assertEquals(listOf(file.absolutePath), r.engine.loads)

                r.adapter.handoff(Frame.Handoff("t2", queue = listOf(meta(remote)), index = 0, playing = true))
                r.awaitSettled()

                val s = r.player.state.value
                assertTrue(s.error != null && s.error!!.contains("Offline"), "expected honest offline error, got ${s.error}")
                assertTrue(r.engine.loads.none { it.contains("http") }, "an offline handoff must never reach the network: ${r.engine.loads}")

                // The saved track still plays afterwards — the takeover must not break local playback.
                r.player.clearError()
                r.player.playTrack(saved)
                r.awaitSettled()
                assertEquals(file.absolutePath, r.engine.loads.last())
                assertEquals(server.bytes.toList(), file.readBytes().toList())
            } finally { r.done() }
        }
    }

    @Test fun localSourceHandoffIsRefused() = runBlocking {
        val server = AudioServer(ByteArray(64 * 1024))
        server.use {
            val r = Rig(server, createTempDirectory("handoff-local").toFile())
            try {
                val ex = runCatching {
                    r.adapter.handoff(Frame.Handoff("t3",
                        queue = listOf(TrackMeta("phone-track", "Phone file", source = "local")), index = 0, playing = true))
                }.exceptionOrNull()
                assertTrue(ex is CmdException && ex.code == "unsupported_media", "got $ex")
            } finally { r.done() }
        }
    }
}
