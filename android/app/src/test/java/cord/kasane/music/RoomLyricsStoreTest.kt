package cord.kasane.music.lyrics

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cord.kasane.music.data.KasaneDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The picked source and the user's offset must survive automatic re-resolution. */
@RunWith(RobolectricTestRunner::class)
class RoomLyricsStoreTest {

    private lateinit var db: KasaneDatabase
    private lateinit var store: RoomLyricsStore

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KasaneDatabase::class.java).build()
        store = RoomLyricsStore(db.lyricsDao())
    }

    @After fun tearDown() = db.close()

    private fun entry(provider: String, payload: String, offset: Long = 0, picked: Boolean = false) =
        StoredLyrics(provider, "ref", "lrc", payload, offset, 0, picked)

    @Test fun chosenSourcePersistsUserPicked() = runBlocking {
        store.setChoice("t1", entry("lrclib", "[00:01.00]line"))
        val stored = store.stored("t1")!!
        assertTrue(stored.userPicked)
        assertEquals("lrclib", stored.providerId)
        assertEquals("[00:01.00]line", stored.rawPayload)
    }

    @Test fun autoResolveKeepsUserPickedAndOffsetOnSameRecord() = runBlocking {
        store.setChoice("t1", entry("lrclib", "[00:01.00]line"))
        store.setOffset("t1", 500)
        // The same record winning a refresh must not undo the user's configuration.
        store.put("t1", entry("lrclib", "[00:01.00]line"))
        val stored = store.stored("t1")!!
        assertTrue(stored.userPicked)
        assertEquals(500, stored.offsetMs)
    }

    @Test fun autoResolveResetsFlagsWhenADifferentSourceWins() = runBlocking {
        store.setChoice("t1", entry("lrclib", "[00:01.00]line"))
        store.setOffset("t1", 500)
        store.put("t1", entry("unison", "<tt/>"))
        val stored = store.stored("t1")!!
        assertFalse(stored.userPicked)
        assertEquals(0, stored.offsetMs)
    }
}
