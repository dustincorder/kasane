package cord.kasane.desktop.offline

import cord.kasane.music.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SavedLibraryTest {

    private fun t(id: String, artist: String, album: String? = null) =
        Track(id = id, title = "Song $id", artist = artist, album = album)

    @Test
    fun `artists group tracks under a normalized name and sort alphabetically`() {
        val artists = SavedLibrary.artists(listOf(
            t("1", "Kim Petras", "Feed the Beast"),
            t("2", "kim petras", "Problematique"),   // same artist, different case
            t("3", "Bjork", "Debut"),
        ))
        assertEquals(listOf("Bjork", "Kim Petras"), artists.map { it.name })
        val kim = artists.last()
        assertEquals(listOf("Feed the Beast", "Problematique"), kim.albums.map { it.title })
        assertEquals(listOf("1", "2"), kim.tracks.map { it.id })
    }

    @Test
    fun `albumless tracks land in singles and the Unknown artist bucket`() {
        val artists = SavedLibrary.artists(listOf(
            t("1", "", null),
            t("2", "A", null),
            t("3", "A", "LP"),
        ))
        val a = artists.first { it.name == "A" }
        assertEquals(listOf("2"), a.singles.map { it.id })
        assertEquals(listOf("LP"), a.albums.map { it.title })
        val unknown = artists.first { it.name == SavedLibrary.UNKNOWN_ARTIST }
        assertEquals(listOf("1"), unknown.singles.map { it.id })
    }

    @Test
    fun `same album title by different artists stays two albums`() {
        val albums = SavedLibrary.albums(listOf(
            t("1", "A", "Greatest Hits"),
            t("2", "B", "Greatest Hits"),
            t("3", "C", null),
        ))
        assertEquals(3, albums.size)
        val hits = albums.filter { it.title == "Greatest Hits" }
        assertEquals(setOf("A", "B"), hits.map { it.artist }.toSet())
        assertTrue(albums.any { it.title == SavedLibrary.UNKNOWN_ALBUM && it.artist == "C" })
    }

    @Test
    fun `genres place a multi-genre track under each name and skip unenriched tracks`() {
        val tracks = listOf(t("1", "A"), t("2", "B"), t("3", "C"))
        val genres = SavedLibrary.genres(tracks, mapOf(
            "1" to listOf("Synthwave", "Pop"),
            "2" to listOf("Pop"),
            // "3" has no enriched metadata
        ))
        assertEquals(listOf("Pop", "Synthwave"), genres.map { it.name })
        val pop = genres.first { it.name == "Pop" }
        assertEquals(listOf("1", "2"), pop.tracks.map { it.id })
        assertEquals(listOf("1"), genres.first { it.name == "Synthwave" }.tracks.map { it.id })
    }

    @Test
    fun `blank genre names and empty metadata produce no groups`() {
        val tracks = listOf(t("1", "A"), t("2", "B"))
        assertTrue(SavedLibrary.genres(tracks, emptyMap()).isEmpty())
        assertTrue(SavedLibrary.genres(tracks, mapOf("1" to listOf("  ", ""))).isEmpty())
    }
}
