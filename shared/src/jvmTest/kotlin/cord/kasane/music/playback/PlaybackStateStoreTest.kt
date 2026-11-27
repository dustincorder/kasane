package cord.kasane.music.playback

import cord.kasane.music.model.Track
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import java.io.File

class PlaybackStateStoreTest {

    private fun store() = JsonPlaybackStateStore(File(createTempDirectory("pb").toFile(), "playback.json"))

    @Test
    fun roundTripRestoresQueuePositionAndModes() {
        val s = store()
        val tracks = listOf(
            Track("a", "One", "Artist", durationSeconds = 120.0),
            Track("b", "Two", "Artist", durationSeconds = 200.0),
        )
        s.write(PersistedPlaybackState(queue = tracks, index = 1, positionMs = 42_500,
            volume = 0.65f, shuffle = true, repeat = "one", wasPlaying = true))
        val back = s.read()!!
        assertEquals(tracks, back.queue)
        assertEquals(1, back.index)
        assertEquals(42_500, back.positionMs)
        assertEquals(0.65f, back.volume)
        assertEquals(true, back.shuffle)
        assertEquals("one", back.repeat)
        assertEquals(true, back.wasPlaying)
        assertEquals(PersistedPlaybackState.SCHEMA, back.schema)
    }

    @Test
    fun missingFileReadsNull() = assertNull(store().read())

    @Test
    fun corruptFileReadsNull() {
        val f = File(createTempDirectory("pb").toFile(), "playback.json")
        f.writeText("{ not json !!!")
        assertNull(JsonPlaybackStateStore(f).read())
    }

    @Test
    fun newerSchemaReadsNull() {
        val f = File(createTempDirectory("pb").toFile(), "playback.json")
        f.writeText("""{"schema": 999, "queue": [{"id":"x","title":"t","artist":"a"}], "index": 0}""")
        assertNull(JsonPlaybackStateStore(f).read())
    }

    @Test
    fun indexOutsideQueueReadsNull() {
        val f = File(createTempDirectory("pb").toFile(), "playback.json")
        f.writeText("""{"schema": 1, "queue": [{"id":"x","title":"t","artist":"a"}], "index": 5}""")
        assertNull(JsonPlaybackStateStore(f).read())
    }

    @Test
    fun emptyQueueReadsNull() {
        val s = store()
        s.write(PersistedPlaybackState(queue = emptyList(), index = -1))
        assertNull(s.read())
    }

    @Test
    fun atomicWriteLeavesNoTmpFile() {
        val dir = createTempDirectory("pb").toFile()
        val s = JsonPlaybackStateStore(File(dir, "playback.json"))
        s.write(PersistedPlaybackState(queue = listOf(Track("a", "t", "a")), index = 0))
        assertEquals(listOf("playback.json"), dir.listFiles()!!.map { it.name })
    }
}
