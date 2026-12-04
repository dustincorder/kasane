package cord.kasane.music.connect

import cord.kasane.music.model.Track
import cord.kasane.music.playback.PlaybackUiState
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** One fake for both seams: the local player ([LocalPlayback]) and the manager's adapter —
 * exactly how production binds AndroidPlayerAdapter and RemoteController to one PlaybackManager. */
private class FakePlayback : LocalPlayback, ConnectPlayerAdapter {
    private val _uiState = MutableStateFlow(PlaybackUiState())
    override val uiState: StateFlow<PlaybackUiState> = _uiState
    val handoffs = java.util.concurrent.CopyOnWriteArrayList<Pair<List<Track>, Long>>() // tracks to positionMs
    private val counter = java.util.concurrent.atomic.AtomicLong(0)
    private val _changed = MutableStateFlow(0L)
    override val changed: StateFlow<Long> = _changed
    private fun bump() { _changed.value = counter.incrementAndGet() }

    fun setPlaying(queue: List<Track>, index: Int, positionMs: Long) {
        _uiState.value = _uiState.value.copy(
            currentTrack = queue.getOrNull(index), isPlaying = true,
            queue = queue, queueIndex = index, currentPositionMs = positionMs)
        bump()
    }

    // ---- LocalPlayback ----------------------------------------------------
    var handoffGate: CompletableDeferred<Unit>? = null

    override suspend fun handoffQueue(tracks: List<Track>, index: Int, positionMs: Long,
        playing: Boolean, shuffle: Boolean, repeatMode: Int): Boolean {
        handoffs += tracks to positionMs
        handoffGate?.await()
        _uiState.value = _uiState.value.copy(
            currentTrack = tracks.getOrNull(index), isPlaying = playing,
            queue = tracks, queueIndex = index, currentPositionMs = positionMs)
        bump()
        return true
    }

    override fun pause() {
        _uiState.value = _uiState.value.copy(isPlaying = false)
        bump()
    }

    // ---- ConnectPlayerAdapter ----------------------------------------------
    override suspend fun snapshot() = uiState.value.let { ui ->
        PlayerSnapshot(
            playback = if (ui.isPlaying) "playing" else if (ui.currentTrack != null) "paused" else "idle",
            track = ui.currentTrack?.toMeta(),
            positionMs = ui.currentPositionMs, durationMs = ui.durationMs,
            queue = ui.queue.map { it.toMeta() }, queueIndex = ui.queueIndex.toLong(),
            shuffle = ui.shuffleEnabled,
            repeat = when (ui.repeatMode) {
                androidx.media3.common.Player.REPEAT_MODE_ALL -> "all"
                androidx.media3.common.Player.REPEAT_MODE_ONE -> "one"
                else -> "off"
            },
        )
    }

    override suspend fun execute(action: String, args: JsonObject) {
        when (action) {
            "pause" -> pause()
            "play" -> {
                _uiState.value = _uiState.value.copy(isPlaying = _uiState.value.currentTrack != null)
                bump()
            }
            else -> {}
        }
    }

    override suspend fun handoff(request: Frame.Handoff) {
        handoffQueue(request.queue.map { it.toTrack() }, request.index, request.positionMs,
            request.playing, request.shuffle, androidx.media3.common.Player.REPEAT_MODE_OFF)
    }

    override fun capabilities() = listOf("seek", "queue", "handoff")
}

private class RecordingAdapter : ConnectPlayerAdapter {
    val handoffs = java.util.concurrent.CopyOnWriteArrayList<Frame.Handoff>()
    val commands = java.util.concurrent.CopyOnWriteArrayList<Pair<String, JsonObject>>()
    var state = PlayerSnapshot(playback = "idle")
    private val counter = java.util.concurrent.atomic.AtomicLong(0)
    private val _changed = MutableStateFlow(0L)
    override val changed: StateFlow<Long> = _changed
    override suspend fun snapshot() = state
    override suspend fun execute(action: String, args: JsonObject) {
        commands += action to args
        state = when (action) {
            "play" -> state.copy(playback = "playing")
            "pause" -> state.copy(playback = "paused")
            else -> state
        }
        _changed.value = counter.incrementAndGet()
    }
    override suspend fun handoff(request: Frame.Handoff) {
        handoffs += request
        state = state.copy(
            queue = request.queue, queueIndex = request.index.toLong(),
            positionMs = request.positionMs,
            playback = if (request.playing) "playing" else "paused",
        )
        _changed.value = counter.incrementAndGet()
    }
    override fun capabilities() = listOf("seek", "queue", "handoff")
}

/** Remote-command application over a real wire loopback: two managers, one RemoteController. */
class RemoteControllerTest {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    private lateinit var server: ConnectManager
    private lateinit var client: ConnectManager
    private lateinit var serverAdapter: RecordingAdapter
    private lateinit var playback: FakePlayback
    private lateinit var remote: RemoteController
    private lateinit var serverDir: java.io.File
    private lateinit var clientDir: java.io.File

    private fun fixture(name: String): ConnectIdentity =
        ConnectIdentities.fromPkcs12(
            requireNotNull(javaClass.getResource("/connect/$name")).readBytes(),
            "kasane".toCharArray(), UUID.randomUUID().toString(), name)

    private fun manager(identity: ConnectIdentity, adapter: ConnectPlayerAdapter, dir: java.io.File,
                        isLocalAddress: (String) -> Boolean = { true }) =
        ConnectManager(ConnectConfig(identity, adapter, java.io.File(dir, "trusted.json"),
            appVersion = "test", platform = "android", scope = scope, listenPort = 0,
            isLocalAddress = isLocalAddress))

    @Before fun setUp() {
        serverAdapter = RecordingAdapter(); playback = FakePlayback()
        serverDir = java.nio.file.Files.createTempDirectory("rc-server").toFile()
        clientDir = java.nio.file.Files.createTempDirectory("rc-client").toFile()
        val serverIdentity = fixture("test-identity.p12")
        val clientIdentity = fixture("test-identity-2.p12")
        // Mutual trust is pre-seeded so sessions authenticate at connect time: the
        // interactive SAS exchange's pair-event flow can drop a fast PairNonce reply.
        val now = System.currentTimeMillis() / 1000
        TrustStore(java.io.File(serverDir, "trusted.json")).put(
            TrustedDevice(clientIdentity.deviceId, clientIdentity.deviceName, "android",
                clientIdentity.fingerprintHex, now))
        TrustStore(java.io.File(clientDir, "trusted.json")).put(
            TrustedDevice(serverIdentity.deviceId, serverIdentity.deviceName, "android",
                serverIdentity.fingerprintHex, now))
        server = manager(serverIdentity, serverAdapter, serverDir) { false }
        client = manager(clientIdentity, playback, clientDir) { false }
        server.start(); client.start()
        remote = RemoteController(client, playback, scope)
    }

    @After fun tearDown() {
        client.stop(); server.stop(); job.cancel()
        serverDir.deleteRecursively(); clientDir.deleteRecursively()
    }

    private suspend fun awaitTrue(timeoutMs: Long = 15_000, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (check()) return
            delay(25)
        }
        error("condition not met within ${timeoutMs}ms " +
            "[target=${remote.target.value} active=${client.activeDevice.value} " +
            "states=${client.remoteStates.value.mapValues { it.value.playback }} " +
            "serverPb=${serverAdapter.state.playback} localPb=${playback.uiState.value.isPlaying} " +
            "devices=${client.devices.value.map { it.id to it.state }} " +
            "frames=${remote.displayFrames.value.mapValues { it.value.playback }}]")
    }

    private suspend fun pairedDeviceId(): String {
        // Trust was seeded in setUp: pair() connects and is authed immediately (null).
        client.pair("127.0.0.1:${server.port}")
        awaitTrue { client.devices.value.any { it.connection == "paired" } }
        return client.devices.value.first { it.connection == "paired" }.id!!
    }

    private fun queue() = listOf(
        Track(id = "yt-a1", title = "Song One", artist = "Artist", thumbnailUri = null),
        Track(id = "yt-b2", title = "Song Two", artist = "Artist", thumbnailUri = null),
    )

    private suspend fun transfer(to: String?): Boolean {
        val done = CompletableDeferred<Boolean>()
        remote.transferTo(to) { done.complete(it) }
        return withTimeout(15_000) { done.await() }
    }

    @Test
    fun takeoverPlaysRemoteFromSourcePositionThenLocalPauses() = runBlocking {
        val deviceId = pairedDeviceId()
        playback.setPlaying(queue(), index = 1, positionMs = 42_000)

        assertTrue(transfer(deviceId))

        // The receiver applied the queue and continues at the source position.
        awaitTrue { serverAdapter.handoffs.isNotEmpty() }
        val handoff = serverAdapter.handoffs.single()
        assertEquals(listOf("yt-a1", "yt-b2"), handoff.queue.map { it.id })
        assertEquals(1, handoff.index)
        assertEquals(42_000L, handoff.positionMs)
        assertTrue(handoff.playing)
        awaitTrue { serverAdapter.state.playback == "playing" }
        // Never double-plays: local stopped once the takeover was acked.
        awaitTrue { !playback.uiState.value.isPlaying }
        // Roles: the remote is the accepted performer; we are the listener.
        awaitTrue { client.activeDevice.value == deviceId }
        awaitTrue { remote.target.value == deviceId }
        assertEquals(PlaybackRole.PERFORMER, server.localRole.value)
        assertEquals(PlaybackRole.LISTENER, client.localRole.value)
    }

    @Test
    fun transferBackYieldsRemoteThenPlaysLocally() = runBlocking {
        val deviceId = pairedDeviceId()
        playback.setPlaying(queue(), 0, 5_000)
        assertTrue(transfer(deviceId))
        awaitTrue { serverAdapter.state.playback == "playing" }
        awaitTrue { client.remoteStates.value[deviceId]?.playback == "playing" }

        assertTrue(transfer(null))

        // The performer stood down (yield), then local playback continued the same queue.
        awaitTrue { serverAdapter.state.playback == "paused" }
        awaitTrue { playback.handoffs.isNotEmpty() }
        val (tracks, positionMs) = playback.handoffs.single()
        assertEquals(listOf("yt-a1", "yt-b2"), tracks.map { it.id })
        assertTrue(positionMs >= 5_000L) // the pull continues at the remote's live position
        assertTrue(playback.uiState.value.isPlaying)
        awaitTrue { remote.target.value == null }
        assertEquals(PlaybackRole.PERFORMER, client.localRole.value)
    }

    @Test
    fun playTracksRemotelyIsATakeoverThatClaimsThePerformer() = runBlocking {
        val deviceId = pairedDeviceId()
        val done = CompletableDeferred<Boolean>()
        remote.playTracksRemotely(deviceId, queue(), shuffle = false) { done.complete(it) }
        assertTrue(withTimeout(15_000) { done.await() })
        awaitTrue { serverAdapter.state.playback == "playing" && serverAdapter.handoffs.isNotEmpty() }
        assertEquals(PlaybackRole.PERFORMER, server.localRole.value)
    }

    /**
     * PC→phone: the source pushes a `takeover` while its stale "playing / activeId=me"
     * frames are still streaming to us. The takeover must flip this device to performer
     * — never yield back to the source — and the player UI must show local again.
     */
    @Test
    fun incomingTakeoverFlipsThisDeviceToPerformer() = runBlocking {
        val deviceId = pairedDeviceId()
        val clientId = client.localDeviceId
        // The source learns our address (mDNS discovery) so it can push a takeover back.
        server.onServiceDiscovered(clientId, "Client", "android", "127.0.0.1", client.port)
        awaitTrue { server.devices.value.any { it.id == clientId && it.connection == "paired" } }

        // We remote-control the source: it plays and is our target.
        serverAdapter.execute("play", JsonObject(emptyMap()))
        awaitTrue { remote.target.value == deviceId }

        // The takeover suspends in the adapter while the source's stale frames stream in.
        playback.handoffGate = CompletableDeferred()
        val pushed = scope.async { runCatching { server.transferTo(clientId) }.isSuccess }
        awaitTrue { playback.handoffs.isNotEmpty() }
        repeat(4) {
            serverAdapter.execute("noop", JsonObject(emptyMap()))
            delay(40)
        }
        playback.handoffGate!!.complete(Unit)
        assertTrue(pushed.await())

        // The role flips: this device is the performer and keeps playing; the source paused.
        awaitTrue { playback.uiState.value.isPlaying }
        assertEquals(PlaybackRole.PERFORMER, client.localRole.value)
        assertEquals(clientId, client.activeDevice.value)
        awaitTrue { remote.target.value == null }
        awaitTrue { serverAdapter.state.playback == "paused" }
        awaitTrue { server.localRole.value == PlaybackRole.LISTENER }
    }

    @Test
    fun noTakeoverToUnpairedDevice() = runBlocking {
        playback.setPlaying(queue(), 0, 0)
        // Nothing paired: the transfer must fail and local playback keeps going.
        assertFalse(transfer("ghost-device"))
        assertTrue(playback.uiState.value.isPlaying)
    }

    @Test
    fun stateFramesCarryRoleAndActiveId() = runBlocking {
        val deviceId = pairedDeviceId()
        // The server starts playing; the subscribed controller sees the new protocol fields.
        serverAdapter.execute("play", JsonObject(emptyMap()))
        awaitTrue { client.remoteStates.value[deviceId]?.role == "performer" }
        assertEquals(deviceId, client.remoteStates.value[deviceId]?.activeId)
    }

    @Test
    fun targetPersistsWhenRemotePauses() = runBlocking {
        val deviceId = pairedDeviceId()
        playback.setPlaying(queue(), 0, 5_000)
        assertTrue(transfer(deviceId))
        awaitTrue { remote.target.value == deviceId }
        awaitTrue { serverAdapter.state.playback == "playing" }

        // The performer pauses: a pause is not a source switch — the arbiter keeps the
        // claim through "paused", and the UI target must keep the remote source.
        serverAdapter.execute("pause", JsonObject(emptyMap()))
        awaitTrue { client.remoteStates.value[deviceId]?.playback == "paused" }
        delay(500)
        assertEquals(deviceId, client.activeDevice.value)
        assertEquals(deviceId, remote.target.value)
        assertNotNull(remote.displayFrames.value[deviceId])
    }

    @Test
    fun targetClearsWhenDeviceGoesOffline() = runBlocking {
        val deviceId = pairedDeviceId()
        playback.setPlaying(queue(), 0, 5_000)
        assertTrue(transfer(deviceId))
        awaitTrue { remote.target.value == deviceId }

        // Service unannounced and the session dead: the device is offline — the target
        // releases and its cached frame is dropped, so the UI falls back to the local player.
        client.onServiceLost(deviceId, "127.0.0.1", server.port)
        server.stop()
        awaitTrue { remote.target.value == null }
        awaitTrue { remote.displayFrames.value[deviceId] == null }
    }

    @Test
    fun localPlayIntentSwitchesTargetBackToLocal() = runBlocking {
        val deviceId = pairedDeviceId()
        playback.setPlaying(queue(), 0, 5_000)
        assertTrue(transfer(deviceId))
        awaitTrue { remote.target.value == deviceId }

        // The user plays here (a moment after the switch, past the stale-edge window):
        // an explicit source switch — the remote target releases and the arbiter
        // yields the remote performer before local audio starts.
        // Past RemoteController's stale-edge suppression window (750ms).
        delay(850)
        playback.setPlaying(queue(), 1, 1_000)
        awaitTrue { remote.target.value == null }
        awaitTrue { serverAdapter.state.playback == "paused" }
    }

    @Test
    fun lastFrameIsShownWhileSessionIsDownButDeviceOnline() = runBlocking {
        val deviceId = pairedDeviceId()
        // Announced on the network, so a dead session reads PAIRED — not OFFLINE.
        client.onServiceDiscovered(deviceId, "Desktop", "desktop", "127.0.0.1", server.port)
        playback.setPlaying(queue(), 0, 5_000)
        assertTrue(transfer(deviceId))
        awaitTrue { remote.target.value == deviceId }
        awaitTrue { client.remoteStates.value[deviceId] != null }
        val last = client.remoteStates.value.getValue(deviceId)

        // Session drops (peer app restart / network blip) while the service stays announced:
        // the player UI must keep the remote context — device, track, state — not an empty chin.
        server.stop()
        awaitTrue { client.remoteStates.value[deviceId] == null }
        awaitTrue { remote.displayFrames.value[deviceId] != null }
        assertEquals(deviceId, remote.target.value)
        assertEquals(last, remote.displayFrames.value[deviceId])
    }

    @Test
    fun volumeCommandsAreCoalesced() = runBlocking {
        val deviceId = pairedDeviceId()
        playback.setPlaying(queue(), 0, 5_000)
        assertTrue(transfer(deviceId))
        awaitTrue { remote.target.value == deviceId }
        serverAdapter.commands.clear()

        // A dragged slider submits every tick; the wire sees a bounded, latest-wins stream
        // whose trailing delivery is always the final submitted value.
        val submissions = (1..30).map { it / 100f }
        submissions.forEach { remote.setVolume(it) }
        awaitTrue(timeoutMs = 5_000) {
            val last = serverAdapter.commands.filter { it.first == "setVolume" }
                .lastOrNull()?.second?.get("volume")?.jsonPrimitive?.doubleOrNull
            last != null && kotlin.math.abs(last - 0.30) < 0.001
        }
        val delivered = serverAdapter.commands.count { it.first == "setVolume" }
        assertTrue(
            "expected coalescing, got $delivered deliveries for ${submissions.size} submissions",
            delivered < submissions.size)
    }

    private fun stateFrame(volume: Float?) = Frame.State(
        rev = 1, queueRev = 0, playback = "playing", track = null,
        positionMs = 0, durationMs = 0, volume = volume, shuffle = false,
        repeat = "off", queueIndex = 0, queue = null, error = null,
    )

    /** The dragged remote-volume slider must show the value we sent until the remote's
     * state frames catch up — stale frames never pull it back mid-drag. */
    @Test
    fun sentVolumeIsShownUntilRemoteCatchesUp() {
        remote.optimisticVolume["dev"] = 0.7f to (System.currentTimeMillis() + 60_000)
        // Stale frames still reporting the old volume must not yank the slider back.
        assertEquals(0.7f, remote.displayVolume("dev", stateFrame(0.3f)))
        assertEquals(0.7f, remote.displayVolume("dev", stateFrame(0.5f)))
        // Once the remote reports (≈) what we sent, its frames own the slider again.
        assertEquals(0.72f, remote.displayVolume("dev", stateFrame(0.72f)))
        assertEquals(0.4f, remote.displayVolume("dev", stateFrame(0.4f)))
    }

    @Test
    fun optimisticVolumeExpiresAndFallsBackToFrames() {
        remote.optimisticVolume["dev"] = 0.8f to (System.currentTimeMillis() - 1)
        assertEquals(0.3f, remote.displayVolume("dev", stateFrame(0.3f)))
    }

    @Test
    fun setVolumeProjectedOptimisticallyOverStaleFrames() = runBlocking {
        val deviceId = pairedDeviceId()
        playback.setPlaying(queue(), 0, 5_000)
        assertTrue(transfer(deviceId))
        awaitTrue { remote.target.value == deviceId }
        // The server reports a stale volume that must not yank the slider back.
        serverAdapter.state = serverAdapter.state.copy(volume = 0.3f)
        serverAdapter.execute("noop", JsonObject(emptyMap()))
        awaitTrue { client.remoteStates.value[deviceId]?.volume == 0.3f }

        remote.setVolume(0.7f)
        assertEquals(0.7f, remote.optimisticVolume[deviceId]?.first)
        assertEquals(0.7f, remote.remoteFrame(deviceId)?.volume)
        awaitTrue { remote.displayFrames.value[deviceId]?.volume == 0.7f }

        // The remote confirms ≈ what we sent: its frames own the slider again.
        serverAdapter.state = serverAdapter.state.copy(volume = 0.72f)
        serverAdapter.execute("noop", JsonObject(emptyMap()))
        awaitTrue { client.remoteStates.value[deviceId]?.volume == 0.72f }
        awaitTrue { remote.remoteFrame(deviceId)?.volume == 0.72f }
        serverAdapter.state = serverAdapter.state.copy(volume = 0.4f)
        serverAdapter.execute("noop", JsonObject(emptyMap()))
        awaitTrue { remote.remoteFrame(deviceId)?.volume == 0.4f }
    }
}
