package cord.kasane.desktop.locallibrary

import cord.kasane.music.locallibrary.LocalImport
import cord.kasane.music.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * The desktop local music library — parity with Android's LocalLibraryManager, same model:
 * audio files the user imported (single picks, folders, zip archives) are copied into the
 * managed directory inside the data dir, tags read once at import, tagless files fall back
 * to filename parsing, reimport dedups by file name. The scan/zip core is the SHARED
 * [LocalImport] — nothing forked; what differs is only the platform tag reader:
 * MediaMetadataRetriever on Android, ffprobe/ffmpeg here (both already runtime deps).
 *
 * Tracks are plain `Track(isLocal=true, streamUri=file path)` — mpv plays the path directly,
 * the analysis pipeline decodes straight from disk, Smart Mix sees them as offline candidates.
 */
class DesktopLocalLibrary(root: File) {

    @Serializable
    private data class Index(val tracks: List<Track> = emptyList())

    private val rootDir = File(root, "local_music")
    private val artDir = File(root, "local_music_art")
    private val indexFile = File(root, "local_music_index.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val _tracks = MutableStateFlow(loadIndex())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    data class ImportResult(
        val imported: Int,
        val skippedUnsupported: Int,
        val skippedUndecodable: Int,
    )

    /** Observability for verification: the last ffprobe/ffmpeg failure, if any. */
    @Volatile var lastNote: String = ""
        private set

    private fun loadIndex(): List<Track> = runCatching {
        json.decodeFromString<Index>(indexFile.readText()).tracks
            .filter { it.streamUri != null && File(it.streamUri).exists() }
    }.getOrDefault(emptyList())

    private fun persist() {
        indexFile.parentFile?.mkdirs()
        val tmp = File(indexFile.parentFile, indexFile.name + ".tmp")
        tmp.writeText(json.encodeToString(Index.serializer(), Index(_tracks.value)))
        if (!tmp.renameTo(indexFile)) indexFile.writeText(json.encodeToString(Index.serializer(), Index(_tracks.value)))
    }

    /** Lookup for stream resolution: a local track id maps to its managed file. */
    fun fileFor(trackId: String): File? =
        _tracks.value.firstOrNull { it.id == trackId }?.streamUri?.let { File(it) }?.takeIf { it.exists() }

    private fun existingNames(): Set<String> = _tracks.value.mapNotNull { t ->
        t.streamUri?.let { File(it).name.lowercase() }
    }.toSet()

    /** Copy an on-disk file into the managed dir under a collision-free name. */
    private fun copyIn(source: File, name: String): File? = runCatching {
        rootDir.mkdirs()
        val clean = File(name).name.ifBlank { "track" }
        var out = File(rootDir, clean)
        var n = 1
        while (out.exists()) {
            val stem = clean.substringBeforeLast('.')
            val ext = clean.substringAfterLast('.', "")
            out = File(rootDir, if (ext.isEmpty()) "$stem-$n" else "$stem-$n.$ext")
            n++
        }
        if (source.canonicalFile == out.canonicalFile) return out // importing the managed copy itself
        source.copyTo(out)
        out
    }.getOrNull()

    private fun runProcess(vararg cmd: String): Pair<Int, String> = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor() to text
    }.getOrElse { -1 to it.message.orEmpty() }

    /**
     * Read tags with ffprobe; null when the file is undecodable garbage (honest skip — ffprobe
     * exits nonzero or yields no audio stream). Embedded artwork is extracted to a sidecar
     * file by ffmpeg stream copy when present.
     */
    private fun readTags(file: File): Track? {
        val (code, out) = runProcess("ffprobe", "-v", "quiet", "-print_format", "json",
            "-show_format", "-show_streams", file.absolutePath)
        if (code != 0 || out.isBlank()) { lastNote = "ffprobe failed for ${file.name}"; return null }
        val parsed = runCatching { Json { ignoreUnknownKeys = true }.parseToJsonElement(out).jsonObject }.getOrNull()
            ?: run { lastNote = "ffprobe json unparseable for ${file.name}"; return null }
        val streams = parsed["streams"]?.let { it as? kotlinx.serialization.json.JsonArray } ?: return null
        val audio = streams.mapNotNull { it as? kotlinx.serialization.json.JsonObject }
            .firstOrNull { it["codec_type"]?.jsonPrimitive?.contentOrNull == "audio" }
        if (audio == null) { lastNote = "no audio stream in ${file.name}"; return null }
        val format = parsed["format"] as? kotlinx.serialization.json.JsonObject
        val tags = format?.get("tags") as? kotlinx.serialization.json.JsonObject
        fun tag(vararg keys: String): String? = keys.firstNotNullOfOrNull { k ->
            tags?.entries?.firstOrNull { it.key.equals(k, ignoreCase = true) }?.value?.jsonPrimitive?.contentOrNull
        }?.takeIf { it.isNotBlank() }
        val durationSec = format?.get("duration")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            ?: audio["duration"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0
        val (fbTitle, fbArtist) = LocalImport.metadataFromFilename(file.name)
        val title = tag("title") ?: fbTitle
        if (title.isBlank()) return null
        // Embedded art: ffmpeg copies the attached picture stream out — no re-encode.
        val artPath = run {
            val hasArt = streams.mapNotNull { it as? kotlinx.serialization.json.JsonObject }
                .any { it["codec_type"]?.jsonPrimitive?.contentOrNull == "video" &&
                        (it["disposition"] as? kotlinx.serialization.json.JsonObject)
                            ?.get("attached_pic")?.jsonPrimitive?.contentOrNull?.toIntOrNull() == 1 }
            if (!hasArt) null else runCatching {
                artDir.mkdirs()
                val artFile = File(artDir, file.nameWithoutExtension + ".jpg")
                val (acode, _) = runProcess("ffmpeg", "-y", "-v", "error", "-i", file.absolutePath,
                    "-an", "-vcodec", "copy", artFile.absolutePath)
                if (acode == 0 && artFile.exists() && artFile.length() > 0) artFile.absolutePath else null
            }.getOrNull()
        }
        return Track(
            id = "local:" + file.nameWithoutExtension,
            title = title,
            artist = tag("artist", "album_artist") ?: fbArtist.ifBlank { "Unknown artist" },
            album = tag("album"),
            durationSeconds = durationSec,
            thumbnailUri = artPath?.let { "file://$it" },
            streamUri = file.absolutePath,
            isLocal = true,
            sourceProvider = "local",
        )
    }

    private fun importOne(file: File, known: MutableSet<String>, newTracks: MutableList<Track>): Int {
        val moved = copyIn(file, file.name) ?: return -1
        val track = readTags(moved)
        return if (track == null) {
            if (moved != file) moved.delete()
            -1
        } else {
            newTracks += track
            known += moved.name.lowercase()
            1
        }
    }

    /** Import loose audio files (already on disk — desktop file pickers hand real paths). */
    suspend fun importFiles(files: List<File>): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0; var unsupported = 0; var undecodable = 0
        val newTracks = mutableListOf<Track>()
        val known = existingNames().toMutableSet()
        for (f in files) {
            if (!LocalImport.isAudioFile(f.name)) { unsupported++; continue }
            if (f.name.lowercase() in known) continue  // reimport — no duplicates
            when (importOne(f, known, newTracks)) {
                1 -> imported++
                else -> undecodable++
            }
        }
        merge(newTracks)
        ImportResult(imported, unsupported, undecodable)
    }

    /** Import a folder recursively — the shared scan decides what counts as audio. */
    suspend fun importFolder(dir: File): ImportResult = withContext(Dispatchers.IO) {
        val scan = LocalImport.scanDirectory(dir)
        val result = importFiles(scan.audioFiles)
        ImportResult(result.imported, scan.skipped.size + result.skippedUnsupported, result.skippedUndecodable)
    }

    /** Import a zip archive through the shared extractor (zip-slip safe, audio-only payload). */
    suspend fun importZip(zip: File): ImportResult = withContext(Dispatchers.IO) {
        val scratchDir = File(rootDir.parentFile, "import-scratch-dir")
        scratchDir.deleteRecursively()
        val scan = runCatching { LocalImport.extractZip(zip, scratchDir) }.getOrNull()
        if (scan == null) { scratchDir.deleteRecursively(); return@withContext ImportResult(0, 0, 1) }
        var imported = 0; var undecodable = 0
        val newTracks = mutableListOf<Track>()
        val known = existingNames().toMutableSet()
        for (f in scan.audioFiles) {
            if (f.name.lowercase() in known) { f.delete(); continue }
            when (importOne(f, known, newTracks)) {
                1 -> imported++
                else -> undecodable++
            }
            f.delete() // scratch copy — the managed copy is what stays
        }
        scratchDir.deleteRecursively()
        merge(newTracks)
        ImportResult(imported, scan.skipped.size, undecodable)
    }

    private fun merge(newTracks: List<Track>) {
        if (newTracks.isEmpty()) return
        _tracks.value = _tracks.value + newTracks
        persist()
    }
}
