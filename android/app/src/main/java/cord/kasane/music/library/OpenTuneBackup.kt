package cord.kasane.music.library

import android.database.sqlite.SQLiteDatabase
import cord.kasane.music.locallibrary.MediaCacheArchive
import java.io.File
import java.io.InputStream

internal object OpenTuneBackup {
    data class Result(val library: ImportBundle, val audio: Map<String, File>, val skipped: Int,
        val catalog: Map<String, ImportedTrack>)

    fun read(input: InputStream, dir: File): Result {
        val archive = MediaCacheArchive(input, dir)
        val catalog = mutableMapOf<String, ImportedTrack>()
        val library = InnerTuneBackupAdapter.readDatabase(File(dir, "song.db"), catalog)
        val audio = mutableMapOf<String, File>()
        fun result() = Result(library, audio, archive.count - audio.size, catalog)
        val uid = archive.uid ?: return result()
        val path = File(dir, "exoplayer_internal.db")
        if (!path.isFile) return result()
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            // Media3 cache IDs are scoped to a cache UID. State 3 is Download.STATE_COMPLETED.
            db.rawQuery(
                "SELECT c.id, c.`key`, d.content_length FROM ExoPlayerCacheIndex$uid c " +
                    "JOIN ExoPlayerDownloads d ON c.`key` = d.id WHERE d.state = 3 AND d.content_length > 0",
                null,
            ).use { rows ->
                while (rows.moveToNext()) {
                    val key = rows.getString(1) ?: continue
                    if (VideoIds.extract(key) != key || key in audio) continue
                    archive.complete(rows.getInt(0), rows.getLong(2))?.let { audio[key] = it }
                }
            }
        }
        return result()
    }
}
