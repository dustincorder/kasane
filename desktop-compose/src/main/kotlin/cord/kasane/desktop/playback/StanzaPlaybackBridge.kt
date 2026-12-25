package cord.kasane.desktop.playback

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import cord.kasane.music.diagnostics.DiagLog
import cord.kasane.music.model.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@Serializable
data class StanzaBridgeState(
    val trackId: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val speed: Double = 1.0,
)

@Serializable
private data class StanzaBridgeCommand(
    val action: String,
    val positionMs: Long? = null,
    val speed: Double? = null,
    val trackId: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long? = null,
)

/**
 * Minimal opt-in loopback-only HTTP bridge (`127.0.0.1`) so the owner's local Stanza editor
 * can read accurate playback position and send play/pause/seek/speed/load commands to Kasane
 * without YouTube embed restrictions (errors 101/150) or downloading audio files.
 *
 * Disabled unless `KASANE_STANZA_BRIDGE=1` or `KASANE_STANZA_BRIDGE_PORT` is explicitly set.
 * Holds zero Stanza credentials and zero write access to Stanza.
 */
class StanzaPlaybackBridge(
    private val port: Int,
    private val stateProvider: () -> StanzaBridgeState,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onToggle: () -> Unit,
    private val onSeekMs: (Long) -> Unit,
    private val onSpeed: (Double) -> Unit,
    private val onLoad: (Track) -> Unit,
) : Closeable {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 16)
    private val threadSeq = AtomicInteger(1)
    private val executor = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "stanza-bridge-${threadSeq.getAndIncrement()}").apply { isDaemon = true }
    }
    val boundPort: Int get() = server.address.port

    init {
        server.createContext("/v1/state") { ex -> handle(ex, isPost = false) }
        server.createContext("/v1/control") { ex -> handle(ex, isPost = true) }
        server.executor = executor
    }

    fun start() {
        server.start()
        DiagLog.i("StanzaBridge", "listening on http://127.0.0.1:$boundPort")
    }

    private fun handle(ex: HttpExchange, isPost: Boolean) {
        try {
            if (!isAllowedHost(ex) || !isAllowedOrigin(ex)) {
                sendJson(ex, 403, """{"error":"forbidden"}""")
                return
            }
            val expectedMethod = if (isPost) "POST" else "GET"
            if (!ex.requestMethod.equals(expectedMethod, ignoreCase = true)) {
                sendJson(ex, 405, """{"error":"method_not_allowed"}""")
                return
            }
            if (isPost) {
                val raw = ex.requestBody.use { stream ->
                    val buf = stream.readNBytes(MAX_BODY_BYTES + 1)
                    if (buf.size > MAX_BODY_BYTES) {
                        sendJson(ex, 413, """{"error":"payload_too_large"}""")
                        return
                    }
                    buf.toString(Charsets.UTF_8)
                }
                val cmd = runCatching { json.decodeFromString<StanzaBridgeCommand>(raw) }.getOrNull()
                if (cmd == null) {
                    sendJson(ex, 400, """{"error":"invalid_json"}""")
                    return
                }
                if (!dispatch(cmd)) {
                    sendJson(ex, 400, """{"error":"invalid_action"}""")
                    return
                }
            }
            sendJson(ex, 200, json.encodeToString(stateProvider()))
        } catch (e: Exception) {
            DiagLog.w("StanzaBridge", "request error: ${e.javaClass.simpleName}")
            runCatching { sendJson(ex, 500, """{"error":"internal_error"}""") }
        } finally {
            ex.close()
        }
    }

    private fun dispatch(cmd: StanzaBridgeCommand): Boolean = when (cmd.action) {
        "play" -> { onPlay(); true }
        "pause" -> { onPause(); true }
        "toggle" -> { onToggle(); true }
        "seek" -> {
            val pos = cmd.positionMs ?: return false
            onSeekMs(pos.coerceAtLeast(0L))
            true
        }
        "speed" -> {
            val s = cmd.speed ?: return false
            if (!s.isFinite()) return false
            onSpeed(s.coerceIn(0.5, 1.5))
            true
        }
        "load" -> {
            val id = cmd.trackId?.trim() ?: return false
            if (!VIDEO_ID_REGEX.matches(id)) return false
            val title = cmd.title?.trim()?.takeIf { it.isNotEmpty() } ?: id
            val artist = cmd.artist?.trim().orEmpty()
            val durationSec = (cmd.durationMs ?: 0L).coerceAtLeast(0L) / 1000.0
            onLoad(
                Track(
                    id = id,
                    title = title,
                    artist = artist,
                    album = cmd.album?.trim()?.takeIf { it.isNotEmpty() },
                    durationSeconds = durationSec,
                ),
            )
            true
        }
        else -> false
    }

    private fun isAllowedHost(ex: HttpExchange): Boolean {
        val host = ex.requestHeaders.getFirst("Host")?.lowercase() ?: return true
        return host == "127.0.0.1:$boundPort" || host == "localhost:$boundPort"
    }

    private fun isAllowedOrigin(ex: HttpExchange): Boolean {
        val origin = ex.requestHeaders.getFirst("Origin")?.trim()?.lowercase() ?: return true
        return origin.startsWith("http://127.0.0.1:") || origin.startsWith("http://localhost:")
    }

    private fun sendJson(ex: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.responseHeaders.set("Cache-Control", "no-store")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    override fun close() {
        runCatching { server.stop(0) }
        runCatching { executor.shutdownNow() }
    }

    companion object {
        const val DEFAULT_PORT = 8768
        private const val MAX_BODY_BYTES = 16 * 1024
        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

        fun configuredPortFromEnv(): Int? {
            val explicit = System.getenv("KASANE_STANZA_BRIDGE_PORT")?.trim()?.toIntOrNull()
            if (explicit != null && explicit in 1024..65535) return explicit
            val flag = System.getenv("KASANE_STANZA_BRIDGE")?.trim()?.lowercase()
            return if (flag == "1" || flag == "true") DEFAULT_PORT else null
        }

        fun fromPlayer(player: DesktopPlayer, port: Int): StanzaPlaybackBridge = StanzaPlaybackBridge(
            port = port,
            stateProvider = {
                val s = player.state.value
                val t = s.current
                StanzaBridgeState(
                    trackId = t?.id,
                    title = t?.title,
                    artist = t?.artist,
                    album = t?.album,
                    durationMs = (s.durationSec.coerceAtLeast(0.0) * 1000.0).toLong(),
                    positionMs = (s.positionSec.coerceAtLeast(0.0) * 1000.0).toLong(),
                    isPlaying = s.isPlaying,
                    isLoading = s.isLoading,
                    speed = player.playbackSpeed,
                )
            },
            onPlay = player::play,
            onPause = player::pause,
            onToggle = player::toggle,
            onSeekMs = { ms -> player.seek(ms / 1000.0) },
            onSpeed = player::setPlaybackSpeed,
            onLoad = player::playTrack,
        )
    }
}
