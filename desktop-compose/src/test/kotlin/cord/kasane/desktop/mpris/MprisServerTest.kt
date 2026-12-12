package cord.kasane.desktop.mpris

import cord.kasane.desktop.BuildInfo
import cord.kasane.desktop.audio.AudioEngine
import cord.kasane.desktop.library.LocalLibrary
import cord.kasane.desktop.playback.DesktopPlayer
import cord.kasane.desktop.playback.PlaybackStream
import cord.kasane.desktop.playback.RepeatMode
import cord.kasane.desktop.playback.StreamSource
import cord.kasane.music.model.Track
import cord.kasane.music.provider.RadioPage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The real MPRIS path end to end: a private `dbus-daemon` session bus, the real
 * [MprisServer] over it, and a dbus-java client calling Properties and methods —
 * the same round trips `playerctl`/the KDE applet make. Skipped where
 * `dbus-daemon` is absent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MprisServerTest {
    private val busName = "org.mpris.MediaPlayer2.kasane${BuildInfo.nightlySuffix}"
    private fun track(id: String) = Track(id, "Title $id", "Artist $id", album = "Album", durationSeconds = 200.0)

    private class FakeEngine : AudioEngine {
        private val _status = MutableStateFlow(AudioEngine.Status())
        override val status: StateFlow<AudioEngine.Status> = _status
        private val _events = MutableSharedFlow<AudioEngine.Event>(extraBufferCapacity = 16)
        override val events: SharedFlow<AudioEngine.Event> = _events.asSharedFlow()
        override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {
            _status.value = _status.value.copy(idle = false, paused = !play, buffering = false, positionSec = startSec, durationSec = 200.0)
        }
        override fun setPaused(paused: Boolean) { _status.value = _status.value.copy(paused = paused, idle = false) }
        override fun seek(sec: Double) { _status.value = _status.value.copy(positionSec = sec) }
        override fun setVolume(percent: Double) { _status.value = _status.value.copy(volume = percent) }
        override fun stop() { _status.value = _status.value.copy(idle = true, paused = true) }
        override fun close() {}
    }

    private class FakeStreams : StreamSource {
        override val lastSource get() = "verified"
        override val lastSourceNote get() = ""
        override suspend fun resolve(videoId: String, forceRefresh: Boolean) = PlaybackStream("fake://$videoId")
        override fun consumeCutOff(videoId: String) = false
    }

    private class Rig(dispatcher: kotlinx.coroutines.CoroutineDispatcher) {
        val scope = TestScope(dispatcher + SupervisorJob())
        val player = DesktopPlayer(scope, FakeEngine(), FakeStreams(),
            cord.kasane.desktop.playback.RadioSource { _, _ -> RadioPage(emptyList(), null) },
            LocalLibrary(createTempDirectory("kasane-mpris-test").resolve("library.json").toFile()))
        fun done() = scope.cancel()
    }

    /** A private session bus; null where dbus-daemon is not installed. */
    private fun daemon(): Pair<Process, String>? = runCatching {
        val proc = ProcessBuilder("dbus-daemon", "--session", "--nofork", "--print-address")
            .redirectErrorStream(true).start()
        val address = proc.inputStream.bufferedReader().readLine()
        if (address == null || !address.startsWith("unix:")) { proc.destroyForcibly(); null } else proc to address.trim()
    }.getOrNull()

    @DBusInterfaceName(MprisServer.PLAYER_IFACE)
    interface RemotePlayer : DBusInterface {
        fun PlayPause()
        fun Seek(offsetUs: Long)
        fun SetPosition(trackId: org.freedesktop.dbus.DBusPath, positionUs: Long)
    }

    private fun awaitPlayerctl(condition: (Properties) -> Boolean, props: Properties) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition(props)) {
            check(System.currentTimeMillis() < deadline) { "timed out" }
            Thread.sleep(50)
        }
    }

    @Test fun publishesStatusAndMetadataAndDrivesPlayback() = runTest {
        val daemon = daemon() ?: return@runTest
        val (proc, address) = daemon
        val rig = Rig(UnconfinedTestDispatcher())
        try {
            MprisServer(rig.player, rig.scope, busAddress = address).use { mpris ->
                assertTrue(mpris.start())
                val client = DBusConnectionBuilder.forAddress(address).build()
                val props = client.getRemoteObject(busName,
                    MprisServer.OBJECT_PATH, Properties::class.java, false)
                val remote = client.getRemoteObject(busName,
                    MprisServer.OBJECT_PATH, RemotePlayer::class.java, false)

                assertEquals("Stopped", props.Get<String>(MprisServer.PLAYER_IFACE, "PlaybackStatus"))
                assertEquals(BuildInfo.appName, props.Get<String>(MprisServer.ROOT_IFACE, "Identity"))
                assertEquals(true, props.Get<Boolean>(MprisServer.PLAYER_IFACE, "CanControl"))

                rig.player.playCollection(listOf(track("t1"), track("t2")))
                awaitPlayerctl({ p -> p.Get<String>(MprisServer.PLAYER_IFACE, "PlaybackStatus") == "Playing" }, props)

                @Suppress("UNCHECKED_CAST")
                val rawMeta = (props.Get<Any>(MprisServer.PLAYER_IFACE, "Metadata") as? Variant<*>)?.value
                    ?: props.Get<Any>(MprisServer.PLAYER_IFACE, "Metadata")
                val meta = rawMeta as Map<String, Any?>
                fun metaValue(key: String) = (meta[key] as? Variant<*>)?.value ?: meta[key]
                assertEquals("Title t1", metaValue("xesam:title"))
                assertEquals(listOf("Artist t1"), metaValue("xesam:artist"))
                assertEquals(200_000_000L, metaValue("mpris:length"))

                remote.PlayPause()
                awaitPlayerctl({ p -> p.Get<String>(MprisServer.PLAYER_IFACE, "PlaybackStatus") == "Paused" }, props)
                assertTrue(!rig.player.state.value.isPlaying)
                remote.PlayPause()
                awaitPlayerctl({ p -> p.Get<String>(MprisServer.PLAYER_IFACE, "PlaybackStatus") == "Playing" }, props)

                val seeks = java.util.concurrent.LinkedBlockingQueue<Long>()
                val changes = java.util.concurrent.LinkedBlockingQueue<Set<String>>()
                client.addSigHandler(MprisServer.Player.Seeked::class.java) { seeks.add(it.positionUs) }
                client.addSigHandler(Properties.PropertiesChanged::class.java) { changes.add(it.propertiesChanged.keys) }
                remote.Seek(42_000_000L)
                awaitPlayerctl({ p -> (p.Get<Any>(MprisServer.PLAYER_IFACE, "Position") as? Number)?.toLong() == 42_000_000L }, props)
                remote.SetPosition(org.freedesktop.dbus.DBusPath("/org/mpris/MediaPlayer2/track/old"), 10_000_000L)
                assertEquals(42_000_000L, props.Get<Long>(MprisServer.PLAYER_IFACE, "Position"))

                val path = metaValue("mpris:trackid") as org.freedesktop.dbus.DBusPath
                remote.SetPosition(path, -1)
                remote.SetPosition(path, 200_000_001)
                assertEquals(42_000_000L, props.Get<Long>(MprisServer.PLAYER_IFACE, "Position"))
                assertEquals(42_000_000L, seeks.poll(2, java.util.concurrent.TimeUnit.SECONDS))
                remote.SetPosition(path, 42_500_000)
                assertEquals(42_500_000L, seeks.poll(2, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals(42_500_000L, props.Get<Long>(MprisServer.PLAYER_IFACE, "Position"))

                props.Set(MprisServer.PLAYER_IFACE, "LoopStatus", "Track")
                assertEquals(RepeatMode.ONE, rig.player.state.value.repeat)
                props.Set(MprisServer.PLAYER_IFACE, "Shuffle", true)
                assertTrue(rig.player.state.value.shuffle)

                awaitPlayerctl({ changes.any { "Shuffle" in it } }, props)
                assertTrue(changes.none { "Position" in it })
                assertNotNull(props.GetAll(MprisServer.PLAYER_IFACE)["CanControl"])
                fun restorePath(id: String): Any? {
                    rig.player.restore(listOf(track(id)), 0, 0.0, false, RepeatMode.OFF, 0f)
                    val metadata = props.GetAll(MprisServer.PLAYER_IFACE).getValue("Metadata").value as Map<*, *>
                    return (metadata["mpris:trackid"] as Variant<*>).value
                }
                val old = restorePath("a-b") as org.freedesktop.dbus.DBusPath
                assertTrue(old.path != (restorePath("a_b") as org.freedesktop.dbus.DBusPath).path)
                remote.SetPosition(old, 123_000)
                assertEquals(0L, props.Get<Long>(MprisServer.PLAYER_IFACE, "Position"))
                client.disconnect()
            }
        } finally {
            rig.done(); proc.destroyForcibly()
        }
    }

    /** Optional session smoke test. Never send commands to a running Kasane instance. */
    @Test fun pausedSessionBusProbe() = runTest {
        if (System.getenv("KASANE_MPRIS_SESSION_TEST") != "1") return@runTest
        val name = "org.mpris.MediaPlayer2.kasane_probe_" + ProcessHandle.current().pid()
        val rig = Rig(UnconfinedTestDispatcher())
        try {
            fun restore(id: String) = rig.player.restore(listOf(track(id)), 0, 12.0, false, RepeatMode.OFF, 0f)
            restore("a-b")
            MprisServer(rig.player, rig.scope, busName = name).use { server ->
                assertTrue(server.start())
                fun bus(command: String, vararg args: String): String {
                    val process = ProcessBuilder("busctl", "--user", "--timeout=3s", command, name,
                        MprisServer.OBJECT_PATH, MprisServer.PLAYER_IFACE, *args).start()
                    val result = process.inputStream.bufferedReader().use { it.readText().trim() }
                    assertEquals(0, process.waitFor())
                    return result
                }
                assertEquals("s \"Paused\"", bus("get-property", "PlaybackStatus"))
                bus("call", "Seek", "x", "500000")
                assertEquals("x 12500000", bus("get-property", "Position"))
                val metadata = bus("get-property", "Metadata")
                assertTrue(metadata.contains("Title a-b"))
                val path = Regex("/org/mpris/MediaPlayer2/track/[A-Za-z0-9_]+").find(metadata)!!.value
                bus("call", "SetPosition", "ox", path, "13000000")
                assertEquals("x 13000000", bus("get-property", "Position"))
                restore("a_b")
                bus("call", "SetPosition", "ox", path, "21000000")
                assertEquals("x 12000000", bus("get-property", "Position"))
                assertEquals("s \"Paused\"", bus("get-property", "PlaybackStatus"))
            }
        } finally { rig.done() }
    }

    /**
     * mpris-proxy (the headset/AVRCP bridge) reacts to `NameOwnerChanged` by reading the
     * object the moment the well-known name lands — if it is not exported yet, the player is
     * marked broken and media keys never reach it. The object must answer before the name
     * is claimed; regressing this ordering used to produce
     * "/org/mpris/MediaPlayer2 is not an object provided by this process" on every launch.
     */
    @Test fun objectAnswersTheMomentTheNameIsClaimed() = runTest {
        val daemon = daemon() ?: return@runTest
        val (proc, address) = daemon
        val rig = Rig(UnconfinedTestDispatcher())
        try {
            val client = DBusConnectionBuilder.forAddress(address).build()
            val failures = java.util.concurrent.CopyOnWriteArrayList<String>()
            val answered = java.util.concurrent.atomic.AtomicBoolean(false)
            client.addSigHandler(org.freedesktop.dbus.interfaces.DBus.NameOwnerChanged::class.java) { sig ->
                if (sig.name != busName || sig.newOwner.isEmpty()) return@addSigHandler
                repeat(20) {
                    runCatching {
                        // Query by the unique name: the defect under test is the exported
                        // object missing at claim time; late delivery after teardown would
                        // only produce a name-resolution error, which is not this bug.
                        val props = client.getRemoteObject(sig.newOwner, MprisServer.OBJECT_PATH, Properties::class.java, false)
                        if (props.Get<String>(MprisServer.ROOT_IFACE, "Identity") == BuildInfo.appName) answered.set(true)
                    }.onFailure { if (it.message?.contains("not an object provided") == true) failures += it.message.orEmpty() }
                    Thread.sleep(5)
                }
            }
            MprisServer(rig.player, rig.scope, busAddress = address).use { mpris ->
                assertTrue(mpris.start())
                // Stay claimed well past the handler's ~100 ms probe window so a
                // late-delivered signal cannot race teardown.
                Thread.sleep(1200)
            }
            client.disconnect()
            assertTrue(answered.get(), "client never saw the exported object when the name appeared")
            assertTrue(failures.isEmpty(), "object was queried while unexported: ${failures.firstOrNull()}")
        } finally {
            rig.done(); proc.destroyForcibly()
        }
    }
}
