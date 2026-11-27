package cord.kasane.music

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import cord.kasane.music.model.Track
import cord.kasane.music.playback.AndroidPlaybackPersistence
import cord.kasane.music.playback.JsonPlaybackStateStore
import cord.kasane.music.playback.PersistedPlaybackState
import cord.kasane.music.playback.PlaybackStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

private class MemoryStore(var stored: PersistedPlaybackState? = null) : PlaybackStateStore {
    var writes = 0
    override fun read() = stored
    override fun write(state: PersistedPlaybackState) { writes++; stored = state }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class AndroidPlaybackPersistenceTest {
    private lateinit var player: ExoPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun ytTrack(id: String) =
        Track(id = id, title = "Song $id", artist = "Artist $id", durationSeconds = 200.0)
    private fun localTrack(id: String) =
        Track(id = id, title = "Local $id", artist = "A", durationSeconds = 60.0,
            streamUri = "file:///sdcard/$id.mp3", isLocal = true)

    private fun idle() = runCatching { Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }

    @Before fun setUp() {
        player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
    }

    @After fun tearDown() {
        scope.cancel()
        player.release()
    }

    private fun persistence(store: PlaybackStateStore) =
        AndroidPlaybackPersistence(player, store, scope)

    @Test
    fun `restore lands queue, index, position and modes without touching the network`() {
        val store = MemoryStore(PersistedPlaybackState(
            queue = listOf(ytTrack("a"), ytTrack("b"), ytTrack("c")),
            index = 1, positionMs = 42_000, volume = 0.4f,
            shuffle = true, repeat = "one", wasPlaying = true))
        val p = persistence(store)
        p.restore()
        idle()

        assertEquals(3, player.mediaItemCount)
        assertEquals(1, player.currentMediaItemIndex)
        assertEquals("b", player.currentMediaItem?.mediaId)
        // YouTube items must carry the resolvable kasane:// URI — never a stream URL.
        assertEquals("kasane", player.currentMediaItem?.localConfiguration?.uri?.scheme)
        assertEquals(42_000L, player.currentPosition)
        assertTrue(player.shuffleModeEnabled)
        assertEquals(Player.REPEAT_MODE_ONE, player.repeatMode)
        assertEquals(0.4f, player.volume)
        // Lazy restore: no prepare, no play — media resolves only when the user plays.
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertFalse(player.isPlaying)
    }

    @Test
    fun `restored idle queue prepares on an external play intent`() {
        val store = MemoryStore(PersistedPlaybackState(
            queue = listOf(localTrack("x")), index = 0, positionMs = 5_000))
        val p = persistence(store)
        p.restore()
        p.start()
        idle()
        assertEquals(Player.STATE_IDLE, player.playbackState)

        player.play()
        idle()
        // prepare() is triggered by the listener — the state must leave IDLE
        // (the file is absent, so BUFFERING or an error state both prove the transition).
        assertTrue(player.playbackState != Player.STATE_IDLE)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `flush writes the live snapshot through the shared schema`() {
        val store = MemoryStore()
        val p = persistence(store)
        p.start()
        player.setMediaItems(listOf(ytTrack("a"), ytTrack("b")).map {
            cord.kasane.music.playback.PlaybackService.trackToMediaItem(it) }, 1, 7_000)
        player.repeatMode = Player.REPEAT_MODE_ALL
        player.shuffleModeEnabled = true
        player.volume = 0.25f
        idle()

        p.flush()
        val s = store.read()
        assertNotNull(s)
        s!!
        assertEquals(2, s.queue.size)
        assertEquals("b", s.queue[s.index].id)
        assertEquals(1, s.index)
        assertEquals(7_000L, s.positionMs)
        assertEquals("all", s.repeat)
        assertTrue(s.shuffle)
        assertEquals(0.25f, s.volume)
    }

    @Test
    fun `empty queue persists nothing`() {
        val store = MemoryStore()
        persistence(store).flush()
        assertNull(store.read())
    }

    @Test
    fun `a corrupt or newer-schema file restores nothing`() {
        val dir = java.nio.file.Files.createTempDirectory("persist").toFile()
        try {
            val file = java.io.File(dir, "playback.json")
            val store = JsonPlaybackStateStore(file)

            file.writeText("{ not json")
            persistence(store).restore()
            assertEquals(0, player.mediaItemCount)

            file.writeText("""{"schema": 99, "queue": [], "index": -1}""")
            persistence(store).restore()
            assertEquals(0, player.mediaItemCount)
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun `the shared json store round-trips what the player writes`() {
        val dir = java.nio.file.Files.createTempDirectory("persist").toFile()
        try {
            val store = JsonPlaybackStateStore(java.io.File(dir, "playback.json"))
            store.write(PersistedPlaybackState(
                queue = listOf(ytTrack("a"), localTrack("z")),
                index = 1, positionMs = 12_345, volume = 0.8f,
                shuffle = false, repeat = "off", wasPlaying = true))
            val s = store.read()
            assertNotNull(s)
            assertEquals("z", s!!.queue[1].id)
            assertTrue(s.queue[1].isLocal)
            assertEquals("file:///sdcard/z.mp3", s.queue[1].streamUri)
            // A restored local item keeps its direct URI; a restored YT item becomes kasane://.
            assertEquals(12_345L, s.positionMs)
        } finally { dir.deleteRecursively() }
    }
}
