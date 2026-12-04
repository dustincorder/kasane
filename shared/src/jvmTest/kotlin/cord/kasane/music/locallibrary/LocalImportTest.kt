package cord.kasane.music.locallibrary

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalImportTest {

    private fun tempDir(tag: String): File =
        File(System.getProperty("java.io.tmpdir"), "localimport-$tag-${System.nanoTime()}").apply { mkdirs() }

    @Test fun `format detection covers the spec minimum and rejects junk`() {
        for (ok in listOf("a.mp3", "b.flac", "c.ogg", "d.m4a", "e.opus", "f.MP3", "g.FLAC"))
            assertTrue(LocalImport.isAudioFile(ok), ok)
        for (no in listOf("cover.jpg", "lyrics.txt", "x.exe", "noext", ".hidden", "playlist.m3u"))
            assertFalse(LocalImport.isAudioFile(no), no)
    }

    @Test fun `recursive scan collects audio and honestly reports skips`() {
        val dir = tempDir("scan")
        File(dir, "sub/deep").mkdirs()
        File(dir, "a.mp3").writeBytes(byteArrayOf(1))
        File(dir, "sub/b.flac").writeBytes(byteArrayOf(2))
        File(dir, "sub/deep/c.m4a").writeBytes(byteArrayOf(3))
        File(dir, "cover.jpg").writeBytes(byteArrayOf(4))
        File(dir, "notes.txt").writeBytes(byteArrayOf(5))
        val r = LocalImport.scanDirectory(dir)
        assertEquals(3, r.audioFiles.size)
        assertEquals(2, r.skipped.size, "jpg+txt honestly counted as skipped")
        dir.deleteRecursively()
    }

    @Test fun `zip extraction flattens, filters and resists zip-slip`() {
        val dir = tempDir("zip")
        val zip = File(dir, "music.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            fun put(name: String) {
                z.putNextEntry(ZipEntry(name)); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
            }
            put("album/disc1/Track One.mp3")
            put("album/Track Two.flac")
            put("cover.png")                        // non-audio — must not land
            put("../../evil.mp3")                   // zip-slip attempt — must not escape
        }
        val dest = File(dir, "out")
        val r = LocalImport.extractZip(zip, dest)
        assertEquals(2, r.audioFiles.size, "only the two audio files")
        assertFalse(File(dest, "cover.png").exists(), "non-audio never written")
        assertFalse(File(dir, "evil.mp3").exists(), "zip-slip blocked")
        assertFalse(File(dir.parentFile, "evil.mp3").exists())
        dir.deleteRecursively()
    }

    @Test fun `filename fallback parses common layouts`() {
        assertEquals("Title" to "Artist", LocalImport.metadataFromFilename("Artist - Title.mp3"))
        assertEquals("Song" to "Band", LocalImport.metadataFromFilename("01 - Band - Song.flac"))
        assertEquals("Song" to "Band", LocalImport.metadataFromFilename("07. Band - Song.ogg"))
        assertEquals("Just A Title" to "", LocalImport.metadataFromFilename("Just A Title.mp3"))
        assertEquals("NoExt" to "", LocalImport.metadataFromFilename("NoExt"))
    }
}
