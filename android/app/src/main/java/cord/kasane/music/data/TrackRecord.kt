package cord.kasane.music.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import cord.kasane.music.model.Track

/** Android persistence mapping. Column names/types remain identical to schema v3. */
@Entity(tableName = "tracks")
data class TrackRecord(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationSeconds: Double = 0.0,
    val thumbnailUri: String? = null,
    val streamUri: String? = null,
    val isLocal: Boolean = false,
    val sourceProvider: String = "youtube",
    val videoType: String? = null,
    val isExplicit: Boolean = false,
) {
    companion object {
        fun from(track: Track) = TrackRecord(track.id, track.title, track.artist, track.album,
            track.durationSeconds, track.thumbnailUri, track.streamUri, track.isLocal, track.sourceProvider,
            track.videoType, track.isExplicit)
    }
}

/** Inverse of [TrackRecord.from] — the record is the schema, the shared model the interface. */
fun TrackRecord.toTrack() = Track(id, title, artist, album, durationSeconds, thumbnailUri, streamUri,
    isLocal, sourceProvider, videoType, isExplicit)
