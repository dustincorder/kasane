package cord.kasane.music.locallibrary

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * Local music import core — pure JVM, shared by Android (SAF copies land here as files) and
 * desktop. No tag reading here: metadata extraction is platform work (MediaMetadataRetriever
 * on Android), this core knows files, archives and filename fallbacks.
 */
object LocalImport {

    /** Extensions we attempt to import, lowercase, no dot. Everything else is honestly skipped
     *  with a log line — never a crash, never a silent drop. mp3/flac/ogg/m4a are the spec
     *  minimum; opus/wav/aac/wma ride the same decoder paths. */
    val AUDIO_EXTENSIONS = setOf("mp3", "flac", "ogg", "m4a", "opus", "wav", "aac", "wma", "oga")

    fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun isAudioFile(name: String): Boolean = extensionOf(name) in AUDIO_EXTENSIONS

    data class ScanResult(
        val audioFiles: List<File>,
        /** Non-audio files that were skipped — surfaced honestly in import summaries. */
        val skipped: List<File>,
    )

    /** Recursively collect audio files under [dir], skipping everything else by name. */
    fun scanDirectory(dir: File): ScanResult {
        val audio = mutableListOf<File>()
        val skipped = mutableListOf<File>()
        dir.walkTopDown().forEach { f ->
            if (f.isFile) {
                if (isAudioFile(f.name)) audio += f
                else if (!f.name.startsWith(".")) skipped += f
            }
        }
        return ScanResult(audio.sortedBy { it.absolutePath }, skipped)
    }

    /**
     * Extract audio files from [zip] into [destDir]. Zip-slip safe: entries escaping the
     * destination are skipped. Archives inside archives are not recursed. Returns the scan of
     * what landed — non-audio payload is deleted on the spot, we are a music library, not an
     * unpacker.
     */
    fun extractZip(zip: File, destDir: File): ScanResult {
        destDir.mkdirs()
        val destCanonical = destDir.canonicalFile
        // Non-audio payload is never written at all — but it IS counted: the import summary
        // must be able to say honestly how much of the archive was not music, instead of
        // pretending the archive was clean. Hostile traversal entries count as skipped too.
        val skippedEntries = mutableListOf<File>()
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            var entry: ZipEntry? = zin.nextEntry
            while (entry != null) {
                val e = entry
                if (!e.isDirectory) {
                    // Traversal entries ("../", absolute paths, backslash tricks) are skipped
                    // outright — flattening alone neutralizes them, but a malicious archive's
                    // payload has no business entering the music library at all.
                    val raw = e.name.replace('\\', '/')
                    val hostile = raw.split('/').any { it == ".." } || raw.startsWith('/')
                    val name = File(e.name).name  // flatten archive paths — one import folder
                    if (!hostile && name.isNotBlank()) {
                        val out = File(destDir, name)
                        if (out.canonicalFile.toPath().startsWith(destCanonical.toPath())) {
                            if (isAudioFile(name)) {
                                out.outputStream().use { zin.copyTo(it) }
                            } else if (!name.startsWith(".")) {
                                skippedEntries += File(name)
                            }
                        } else skippedEntries += File(name)
                    } else if (hostile) skippedEntries += File(raw.substringAfterLast('/').ifBlank { "entry" })
                }
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }
        val scan = scanDirectory(destDir)
        return ScanResult(scan.audioFiles, scan.skipped + skippedEntries)
    }

    /**
     * Filename fallback metadata for tagless files. Understands the common layouts:
     *  "Artist - Title.ext", "01 - Artist - Title.ext" / "01. Artist - Title" (track number
     *  prefixes stripped), plain "Title.ext". Never guesses artist from folders — that's the
     *  caller's context, not ours.
     */
    fun metadataFromFilename(name: String): Pair<String, String> {
        val stem = name.substringBeforeLast('.')
            .replaceFirst(Regex("""^\s*\d{1,3}\s*[-._]\s*"""), "")  // track-number prefix
            .trim()
        val dash = stem.indexOf(" - ")
        return if (dash > 0) {
            val artist = stem.substring(0, dash).trim()
            val title = stem.substring(dash + 3).trim()
            if (artist.isNotEmpty() && title.isNotEmpty()) title to artist else stem to ""
        } else stem to ""
    }
}
