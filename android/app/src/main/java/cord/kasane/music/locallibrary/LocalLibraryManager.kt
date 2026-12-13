package cord.kasane.music.locallibrary

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import cord.kasane.music.library.OpenTuneBackup
import cord.kasane.music.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.io.File

/**
 * The device-local music library: audio files the user imported — single picks, folders,
 * zip archives. Files are copied into the managed directory `filesDir/local_music/` (SAF
 * permissions expire; owned copies don't), tags are read once at import with
 * [MediaMetadataRetriever] (title/artist/album/duration + embedded artwork extracted to a
 * sidecar file), tagless files fall back to filename parsing. Everything is playable through
 * the normal Track path (`isLocal=true`, `streamUri` = file path — Media3 reads it directly),
 * recorded into profile/history like any play, and analyzable by the offline decode pipeline.
 *
 * Unsupported/undecodable files are honestly skipped with a count in the import summary —
 * never a crash, never a silent drop.
 */
class LocalLibraryManager(context: Context) {

    @Serializable
    private data class Index(val tracks: List<Track> = emptyList(), val playlists: List<LocalList> = emptyList())

    @Serializable
    data class LocalList(val name: String, val ids: List<String>)

    private val rootDir = File(context.filesDir, "local_music")
    private val cacheDir = context.cacheDir
    private val artDir = File(context.filesDir, "local_music_art")
    private val indexFile = File(context.filesDir, "local_music_index.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val _playlists = MutableStateFlow<List<LocalList>>(emptyList())
    val playlists = _playlists.asStateFlow()
    private val _tracks = MutableStateFlow(loadIndex())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    data class ImportResult(
        val imported: Int,
        val skippedUnsupported: Int,
        val skippedUndecodable: Int,
        val note: String? = null,
    )

    private fun loadIndex(): List<Track> = runCatching {
        json.decodeFromString<Index>(indexFile.readText()).also { _playlists.value = it.playlists }.tracks
            .filter { it.streamUri != null && File(it.streamUri).exists() }
    }.getOrDefault(emptyList())

    private fun persist() {
        val tmp = File(indexFile.parentFile, indexFile.name + ".tmp")
        tmp.writeText(json.encodeToString(Index(_tracks.value, _playlists.value)))
        tmp.renameTo(indexFile)
    }

    /** Display-name of a content uri — best effort, fallback "file". */
    private fun displayName(resolver: ContentResolver, uri: Uri): String = runCatching {
        resolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "file"

    /** Names (lowercase) of files already in the library — reimporting the same file is a no-op. */
    private fun existingNames(): Set<String> = _tracks.value.mapNotNull { t ->
        t.streamUri?.let { File(it).name.lowercase() }
    }.toSet()

    /** Copy a content uri into the managed dir under a collision-free name. */
    private fun copyIn(resolver: ContentResolver, uri: Uri, name: String): File? = runCatching {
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
        resolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { input.copyTo(it) }
        } ?: return null
        out
    }.getOrNull()

    /** Move an on-disk file into the managed dir under a collision-free name — never
     *  overwriting a different file already in the library. Returns null on io failure. */
    private fun moveIn(source: File, name: String): File? = runCatching {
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
        if (!source.renameTo(out)) { source.copyTo(out); source.delete() }
        out
    }.getOrNull()

    /** Read tags; returns null when the file is undecodable garbage (honest skip). */
    private fun readTags(file: File): Track? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val (fbTitle, fbArtist) = LocalImport.metadataFromFilename(file.name)
            val finalTitle = title?.takeIf { it.isNotBlank() } ?: fbTitle
            if (finalTitle.isBlank()) return null
            val artPath = retriever.embeddedPicture?.let { bytes ->
                artDir.mkdirs()
                val artFile = File(artDir, file.nameWithoutExtension + ".jpg")
                if (runCatching { artFile.writeBytes(bytes) }.isSuccess) artFile.absolutePath else null
            }
            Track(
                id = "local:" + file.nameWithoutExtension,
                title = finalTitle,
                artist = artist?.takeIf { it.isNotBlank() } ?: fbArtist.ifBlank { "Unknown artist" },
                album = album?.takeIf { it.isNotBlank() },
                durationSeconds = durationMs / 1000.0,
                thumbnailUri = artPath?.let { "file://$it" },
                streamUri = file.absolutePath,
                isLocal = true,
                sourceProvider = "local",
            )
        } catch (_: Exception) {
            null  // undecodable — setDataSource throws on garbage
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Import loose files or a folder flattened by the caller — audio files only. */
    suspend fun importFiles(resolver: ContentResolver, uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0; var unsupported = 0; var undecodable = 0
        val newTracks = mutableListOf<Track>()
        val known = existingNames().toMutableSet()
        for (uri in uris) {
            val name = displayName(resolver, uri)
            if (!LocalImport.isAudioFile(name)) { unsupported++; continue }
            if (File(name).name.lowercase() in known) continue  // already imported — no duplicates
            val copied = copyIn(resolver, uri, name)
            if (copied == null) { undecodable++; continue }
            val track = readTags(copied)
            if (track == null) {
                copied.delete()
                undecodable++
            } else {
                newTracks += track
                known += copied.name.lowercase()
                imported++
            }
        }
        merge(newTracks)
        ImportResult(imported, unsupported, undecodable)
    }

    private fun importBackup(resolver: ContentResolver, uri: Uri): ImportResult {
        val dir = java.nio.file.Files.createTempDirectory(cacheDir.toPath(), "backup-").toFile()
        try {
            val backup = resolver.openInputStream(uri)?.use { OpenTuneBackup.read(it, dir) }
                ?: return ImportResult(0, 0, 1)
            val lists = backup.library.playlists
            val known = _tracks.value.mapTo(mutableSetOf()) { it.id }
            val added = mutableListOf<Track>()
            var failed = 0
            for ((id, file) in backup.audio) {
                val localId = "local:opentune-$id"
                if (localId in known) continue
                val track = readTags(file)
                if (track == null || track.durationSeconds <= 0) { failed++; continue }
                val target = moveIn(file, "opentune-$id.audio")
                if (target == null) { failed++; continue }
                val info = backup.catalog[id]
                added += track.copy(id = localId, streamUri = target.absolutePath,
                    title = info?.title?.ifBlank { null } ?: id,
                    artist = info?.artist?.ifBlank { null } ?: track.artist, album = info?.album ?: track.album)
                known += localId
            }
            val imported = lists.mapNotNull { list ->
                val ids = list.tracks.mapNotNull { it.videoId?.let { key -> "local:opentune-$key" } }.filter { it in known }
                if (ids.isEmpty()) null else LocalList(list.name, ids)
            }
            _playlists.value = (_playlists.value + imported).distinct()
            if (added.isEmpty()) persist() else merge(added)
            return ImportResult(added.size, backup.skipped, failed,
                if (backup.audio.isEmpty()) "No complete downloads in this backup."
                else "${imported.size} playlists with available audio out of ${lists.size}.")
        } catch (e: Exception) {
            return ImportResult(0, 0, 1, "Cannot read backup. Check the format and free storage.")
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Import a zip archive picked via SAF: copy to scratch, extract audio into the managed dir. */
    suspend fun importZip(resolver: ContentResolver, uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val name = displayName(resolver, uri)
        if (name.endsWith(".backup", ignoreCase = true)) return@withContext importBackup(resolver, uri)
        if (!name.lowercase().endsWith(".zip")) return@withContext ImportResult(0, 1, 0)  // not an archive — honest skip
        val scratch = File(rootDir.parentFile, "import-scratch.zip")
        val ok = runCatching {
            resolver.openInputStream(uri)?.use { input -> scratch.outputStream().use { input.copyTo(it) } } != null
        }.getOrDefault(false)
        if (!ok) return@withContext ImportResult(0, 0, 1)
        val scratchDir = File(rootDir.parentFile, "import-scratch-dir")
        scratchDir.deleteRecursively()
        val scan = runCatching { LocalImport.extractZip(scratch, scratchDir) }
        scratch.delete()
        val files = scan.getOrNull()?.audioFiles
        if (files == null) { scratchDir.deleteRecursively(); return@withContext ImportResult(0, 0, 1) }
        var imported = 0; var undecodable = 0
        val newTracks = mutableListOf<Track>()
        val known = existingNames().toMutableSet()
        for (f in files) {
            if (f.name.lowercase() in known) { f.delete(); continue }  // reimport — no duplicates
            val moved = moveIn(f, f.name)
            if (moved == null) { undecodable++; continue }
            val track = readTags(moved)
            if (track == null) { moved.delete(); undecodable++ }
            else { newTracks += track; known += moved.name.lowercase(); imported++ }
        }
        scratchDir.deleteRecursively()
        merge(newTracks)
        ImportResult(imported, scan.getOrNull()?.skipped?.size ?: 0, undecodable)
    }

    /** Import a SAF document tree (folder picker): walk the tree via DocumentsContract —
     *  no extra dependency — and import every audio file found, recursively. Persistent
     *  permission is unnecessary: bytes are copied into the managed dir at import time. */
    suspend fun importTree(resolver: ContentResolver, treeUri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val docId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
        data class Entry(val uri: Uri, val name: String, val mime: String)
        val audio = mutableListOf<Entry>()
        var skippedUnsupported = 0

        fun childrenOf(docUri: Uri): List<Triple<Uri, String, String>> {
            val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, android.provider.DocumentsContract.getDocumentId(docUri))
            val out = mutableListOf<Triple<Uri, String, String>>()
            runCatching {
                resolver.query(childrenUri,
                    arrayOf(
                        android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE),
                    null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        out += Triple(
                            android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                            c.getString(1) ?: "", c.getString(2) ?: "")
                    }
                }
            }
            return out
        }

        fun walk(docUri: Uri, depth: Int) {
            if (depth > 12) return  // pathological nesting guard — never hang on cycles
            for ((uri, name, mime) in childrenOf(docUri)) {
                when {
                    mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR -> walk(uri, depth + 1)
                    LocalImport.isAudioFile(name) -> audio += Entry(uri, name, mime)
                    else -> skippedUnsupported++
                }
            }
        }
        walk(android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, docId), 0)

        var imported = 0; var undecodable = 0
        val newTracks = mutableListOf<Track>()
        val known = existingNames().toMutableSet()
        for (e in audio) {
            if (File(e.name).name.lowercase() in known) continue  // reimport — no duplicates
            val copied = copyIn(resolver, e.uri, e.name)
            if (copied == null) { undecodable++; continue }
            val track = readTags(copied)
            if (track == null) { copied.delete(); undecodable++ }
            else { newTracks += track; known += copied.name.lowercase(); imported++ }
        }
        merge(newTracks)
        ImportResult(imported, skippedUnsupported, undecodable)
    }

    /** Import audio files already on disk (folder scan path — no copy, referenced in place? No:
     *  SAF tree entries arrive as uris; this path exists for files we already own). */
    suspend fun importExistingFiles(files: List<File>): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0; var undecodable = 0
        val newTracks = mutableListOf<Track>()
        for (f in files) {
            if (!LocalImport.isAudioFile(f.name)) continue
            if (_tracks.value.any { it.streamUri == f.absolutePath }) continue
            val track = readTags(f) ?: run { undecodable++; null }
            if (track != null) { newTracks += track; imported++ }
        }
        merge(newTracks)
        ImportResult(imported, 0, undecodable)
    }

    private fun merge(newTracks: List<Track>) {
        if (newTracks.isEmpty()) return
        val current = _tracks.value.toMutableList()
        for (t in newTracks) {
            val existing = current.indexOfFirst { it.id == t.id }
            if (existing >= 0) current[existing] = t else current += t
        }
        _tracks.value = current
        persist()
    }

    suspend fun removeCopies(ids: Set<String>): Int = withContext(Dispatchers.IO) {
        val removed = mutableSetOf<String>()
        val tracks = _tracks.value
        for (track in tracks) {
            if (track.id !in ids) continue
            val file = track.streamUri?.let(::File) ?: continue
            if (file.parentFile != rootDir || file.name in setOf(".", "..")) continue
            if (file.exists() && (!file.isFile || !file.delete())) continue
            removed += track.id
        }
        if (removed.isEmpty()) return@withContext 0
        val keep = tracks.filterNot { it.id in removed }
        val retainedArt = keep.mapNotNull { it.thumbnailUri }.toSet()
        for (track in tracks) {
            if (track.id !in removed || track.thumbnailUri in retainedArt) continue
            val art = File(track.thumbnailUri?.removePrefix("file://") ?: continue)
            if (art.parentFile == artDir && art.isFile) art.delete()
        }
        _playlists.value = _playlists.value.mapNotNull { list ->
            val remaining = list.ids.filterNot { it in removed }
            if (remaining.isEmpty()) null else list.copy(ids = remaining)
        }
        _tracks.value = keep
        persist()
        removed.size
    }
}
