package cord.kasane.desktop.audio

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread

/**
 * Audio output through a private `mpv` process driven over its JSON IPC socket.
 * mpv decodes everything YouTube serves (Opus/WebM, AAC/MP4, HLS) and handles
 * HTTP range reads and caching; Kasane owns the queue and only hands it one
 * resolved URL at a time. Nothing here sees account credentials.
 */
class MpvEngine(private val audioOutput: String? = null) : AudioEngine {
    private val dir: Path = Files.createTempDirectory("kasane-mpv")
    private val socket: Path = dir.resolve("ipc.sock")
    private val process: Process
    private val channel: SocketChannel
    private val writer: java.io.Writer
    private val json = Json { ignoreUnknownKeys = true }
    private val silenceEnd = Regex("silence_end: (-?[0-9.]+) \\| silence_duration: (-?[0-9.]+)")
    private val _status = MutableStateFlow(AudioEngine.Status())
    override val status: StateFlow<AudioEngine.Status> = _status.asStateFlow()
    private val _events = MutableSharedFlow<AudioEngine.Event>(extraBufferCapacity = 16)
    override val events: SharedFlow<AudioEngine.Event> = _events.asSharedFlow()
    @Volatile private var closed = false

    init {
        val args = mutableListOf(
            "mpv", "--idle=yes", "--no-video", "--no-terminal", "--no-config", "--ytdl=no",
            "--audio-display=no", "--input-ipc-server=$socket", "--cache=yes", "--demuxer-max-bytes=64MiB",
            "--network-timeout=20",
            // HLS variants carry video; take the lowest so audio-only playback does not pull HD video.
            "--hls-bitrate=min",
            // Silence boundaries are read from the filter's log lines (request_log_messages "v");
            // a music video's muted intro becomes a lyrics offset via Status.introSilenceMs.
            "--af-append=lavfi=[silencedetect=n=-45dB:d=0.5]",
        )
        // "ao@device" pins the output device explicitly (e.g. "pulse@pulse/kasane_rec"): every deck must name its device.
        audioOutput?.let { spec ->
            args += "--ao=${spec.substringBefore('@')}"
            spec.substringAfter('@', "").takeIf { it.isNotEmpty() }?.let { args += "--audio-device=$it" }
        }
        process = try {
            ProcessBuilder(args).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: IOException) {
            throw IOException("Kasane needs mpv for audio. Install the mpv package and start Kasane again.", e)
        }
        channel = connect()
        writer = Channels.newWriter(channel, Charsets.UTF_8)
        thread(name = "mpv-ipc", isDaemon = true) { readLoop() }
        for ((id, name) in listOf("time-pos", "duration", "pause", "paused-for-cache", "idle-active", "volume").withIndex()) {
            send(JsonArray(listOf(JsonPrimitive("observe_property"), JsonPrimitive(id + 1), JsonPrimitive(name))))
        }
        // silencedetect reports boundaries in the ffmpeg module's verbose log — mpv's af-metadata
        // never carries lavfi.* keys in practice, so the log lines are the observable channel.
        send(JsonArray(listOf(JsonPrimitive("request_log_messages"), JsonPrimitive("v"))))
    }

    private fun connect(): SocketChannel {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive) throw IOException("mpv exited during start (code ${process.exitValue()}).")
            if (Files.exists(socket)) runCatching {
                return SocketChannel.open(StandardProtocolFamily.UNIX).apply { connect(UnixDomainSocketAddress.of(socket)) }
            }
            Thread.sleep(10)
        }
        process.destroy()
        if (!process.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
        throw IOException("mpv did not open its control socket.")
    }

    private fun readLoop() {
        val buffer = ByteBuffer.allocate(64 * 1024)
        val line = StringBuilder()
        try {
            while (!closed && channel.read(buffer) >= 0) {
                buffer.flip()
                line.append(Charsets.UTF_8.decode(buffer))
                buffer.clear()
                while (true) {
                    val nl = line.indexOf('\n')
                    if (nl < 0) break
                    val text = line.substring(0, nl)
                    line.delete(0, nl + 1)
                    runCatching { handle(json.parseToJsonElement(text).jsonObject) }
                }
            }
        } catch (_: IOException) {
            // Socket closed on shutdown or mpv exit.
        }
        if (!closed) _events.tryEmit(AudioEngine.Event.Failed("The audio engine stopped."))
    }

    private fun handle(msg: JsonObject) {
        when (msg["event"]?.jsonPrimitive?.contentOrNull) {
            // paused-for-cache may stay false across loadfile, so no property-change
            // is guaranteed to clear the optimistic buffering flag set by load().
            "playback-restart" -> _status.update { it.copy(buffering = false, idle = false) }
            "property-change" -> {
                val data = msg["data"] as? JsonPrimitive
                when (msg["name"]?.jsonPrimitive?.contentOrNull) {
                    "time-pos" -> _status.update { it.copy(positionSec = data?.doubleOrNull ?: 0.0) }
                    "duration" -> _status.update { it.copy(durationSec = data?.doubleOrNull ?: 0.0) }
                    "pause" -> _status.update { it.copy(paused = data?.booleanOrNull ?: true) }
                    "paused-for-cache" -> _status.update { it.copy(buffering = data?.booleanOrNull ?: false) }
                    "idle-active" -> _status.update { it.copy(idle = data?.booleanOrNull ?: true) }
                    "volume" -> _status.update { it.copy(volume = data?.doubleOrNull ?: it.volume) }
                }
            }
            "log-message" -> {
                if (msg["prefix"]?.jsonPrimitive?.contentOrNull != "ffmpeg") return
                val m = silenceEnd.find(msg["text"]?.jsonPrimitive?.contentOrNull ?: return) ?: return
                val end = m.groupValues[1].toDoubleOrNull() ?: return
                val duration = m.groupValues[2].toDoubleOrNull() ?: return
                cord.kasane.music.playback.BoundarySilence.introFromStartSilence(end - duration, end)
                    ?.let { ms -> _status.update { it.copy(introSilenceMs = ms) } }
            }
            "end-file" -> when (msg["reason"]?.jsonPrimitive?.contentOrNull) {
                "eof" -> _events.tryEmit(AudioEngine.Event.Ended)
                "error" -> _events.tryEmit(AudioEngine.Event.Failed(msg["file_error"]?.jsonPrimitive?.contentOrNull ?: "playback error"))
            }
        }
    }

    @Synchronized
    private fun send(command: JsonArray) {
        if (closed) return
        writer.write(buildJsonObject { put("command", command) }.toString())
        writer.write("\n")
        writer.flush()
    }

    private fun command(vararg parts: Any) =
        send(JsonArray(parts.map { if (it is Number) JsonPrimitive(it) else if (it is Boolean) JsonPrimitive(it) else JsonPrimitive(it.toString()) }))

    override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {
        command("set_property", "user-agent", userAgent ?: "")
        command("set_property", "pause", !play)
        _status.update { it.copy(positionSec = startSec, durationSec = 0.0, buffering = true, introSilenceMs = 0) }
        command("loadfile", url, "replace", -1, "start=${"%.3f".format(java.util.Locale.ROOT, startSec)}")
    }

    override fun command(vararg args: String) = command(*(args as Array<out Any>))
    override fun setProperty(name: String, value: Double) = command("set_property", name, value)
    override fun setPaused(paused: Boolean) = command("set_property", "pause", paused)
    override fun seek(sec: Double) = command("seek", sec, "absolute+exact")
    override fun setVolume(percent: Double) = command("set_property", "volume", percent.coerceIn(0.0, 100.0))
    override fun stop() = command("stop")

    override fun close() {
        if (closed) return
        runCatching { command("quit") }
        closed = true
        runCatching { channel.close() }
        // destroyForcibly is unconditional: an interrupted waitFor must never strand the sound.
        runCatching { if (!process.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly() }
            .onFailure { runCatching { process.destroyForcibly() } }
        runCatching { Files.deleteIfExists(socket); Files.deleteIfExists(dir) }
    }
}
