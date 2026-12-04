package cord.kasane.desktop.connect

import cord.kasane.desktop.audio.AudioEngine
import cord.kasane.desktop.library.LocalLibrary
import cord.kasane.desktop.playback.DesktopPlayer
import cord.kasane.desktop.playback.PlaybackStream
import cord.kasane.desktop.playback.RadioSource
import cord.kasane.desktop.playback.StreamSource
import cord.kasane.music.connect.ConnectConfig
import cord.kasane.music.connect.ConnectIdentities
import cord.kasane.music.connect.ConnectManager
import cord.kasane.music.connect.ConnectPlayerAdapter
import cord.kasane.music.connect.Frame
import cord.kasane.music.connect.MemoryProfileStore
import cord.kasane.music.connect.PlayerSnapshot
import cord.kasane.music.provider.RadioPage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The dragged remote-volume slider must show the value we sent until the remote's
 * state frames catch up — stale frames never pull it back mid-drag.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopRemoteVolumeTest {

    private class FakeEngine : AudioEngine {
        private val _status = MutableStateFlow(AudioEngine.Status())
        override val status = _status
        private val _events = MutableSharedFlow<AudioEngine.Event>(extraBufferCapacity = 4)
        override val events = _events.asSharedFlow()
        override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {}
        override fun setPaused(paused: Boolean) {}
        override fun seek(sec: Double) {}
        override fun setVolume(percent: Double) {}
        override fun stop() {}
        override fun close() {}
    }

    private class FakeStreams : StreamSource {
        override val lastSource get() = "fake"
        override val lastSourceNote get() = ""
        override suspend fun resolve(videoId: String, forceRefresh: Boolean) = PlaybackStream("fake://$videoId", "ua")
        override fun consumeCutOff(videoId: String) = false
    }

    private class FakeAdapter : ConnectPlayerAdapter {
        override val changed = MutableStateFlow(0L)
        override suspend fun snapshot() = PlayerSnapshot()
        override suspend fun execute(action: String, args: JsonObject) {}
        override suspend fun handoff(request: Frame.Handoff) {}
        override fun capabilities() = emptyList<String>()
    }

    private class Rig(dispatcher: kotlinx.coroutines.CoroutineDispatcher) {
        val scope = TestScope(dispatcher + kotlinx.coroutines.SupervisorJob())
        val dir = createTempDirectory("kasane-remote-test").toFile()
        val identity = ConnectIdentities.load(MemoryProfileStore(), "test-pc") {
            SelfSigned.create("test").let { it.first.private to it.second }
        }
        val manager = ConnectManager(ConnectConfig(identity, FakeAdapter(), java.io.File(dir, "trusted.json"), "1.0", scope = scope))
        val player = DesktopPlayer(scope, FakeEngine(), FakeStreams(),
            RadioSource { _, _ -> RadioPage(emptyList(), null) },
            LocalLibrary(java.io.File(dir, "library.json")))
        val remote = DesktopRemote(manager, player, scope)
        fun done() = scope.cancel()
    }

    private fun frame(volume: Float?) = Frame.State(
        rev = 1, queueRev = 0, playback = "playing", track = null,
        positionMs = 0, durationMs = 0, volume = volume, shuffle = false,
        repeat = "off", queueIndex = 0, queue = null, error = null,
    )

    @Test fun sentVolumeIsShownUntilRemoteCatchesUp() = runTest {
        val r = Rig(UnconfinedTestDispatcher())
        r.remote._target.value = "dev"
        r.remote.setVolume(0.7f)
        // Stale frames still reporting the old volume must not yank the slider back.
        assertEquals(0.7f, r.remote.project("dev", frame(0.3f)).volume)
        assertEquals(0.7f, r.remote.project("dev", frame(0.5f)).volume)
        // Once the remote reports (≈) what we sent, its frames own the slider again.
        assertEquals(0.72f, r.remote.project("dev", frame(0.72f)).volume)
        assertEquals(0.4f, r.remote.project("dev", frame(0.4f)).volume)
        r.done()
    }

    @Test fun optimisticVolumeExpiresAndFallsBackToFrames() = runTest {
        val r = Rig(UnconfinedTestDispatcher())
        r.remote.optimisticVolume["dev"] = 0.8f to (System.currentTimeMillis() - 1)
        assertEquals(0.3f, r.remote.project("dev", frame(0.3f)).volume)
        r.done()
    }
}
