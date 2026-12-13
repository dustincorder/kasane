package cord.kasane.music

import cord.kasane.music.locallibrary.LocalLibraryManager
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LocalRemovalTest {
    @Test fun removesOnlyManagedCopiesAndPrunesSavedPlaylists() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.filesDir, "local_music").apply { mkdirs() }
        val copy = File(root, "copy.mp3").apply { writeText("copy") }
        val original = File(context.filesDir, "original.mp3").apply { writeText("original") }
        File(context.filesDir, "local_music_index.json").writeText("""
            {"tracks":[{"id":"a","title":"A","artist":"A","streamUri":"$copy"},
                       {"id":"b","title":"B","artist":"B","streamUri":"$original"}],
             "playlists":[{"name":"Mix","ids":["a","b","a"]},{"name":"Empty","ids":["a"]}]}
        """.trimIndent())
        assertEquals(1, LocalLibraryManager(context).removeCopies(setOf("a", "b")))
        assertFalse(copy.exists())
        assertTrue(original.exists())
        val restored = LocalLibraryManager(context)
        assertEquals("b", restored.tracks.value.single().id)
        assertEquals(listOf("b"), restored.playlists.value.single().ids)
    }
}
