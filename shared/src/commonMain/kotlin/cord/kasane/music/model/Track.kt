package cord.kasane.music.model

import kotlinx.serialization.Serializable

@Serializable
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationSeconds: Double = 0.0,
    val thumbnailUri: String? = null,
    val streamUri: String? = null,
    val isLocal: Boolean = false,
    val sourceProvider: String = "youtube",
    /** InnerTube `musicVideoType` when the catalog row declared one — null for plain songs and local files. */
    val videoType: String? = null,
    /** True when InnerTube marked the item with `MUSIC_EXPLICIT_BADGE`. */
    val isExplicit: Boolean = false,
) {
    /** True for video-content uploads (OMV/UGC/official-source clips) whose first and last seconds are
     *  often non-musical (intro skits, end cards). Art tracks (ATV) are static images over the plain
     *  audio and need no boundary margin. Used by Automix cue placement only — never alters linear playback. */
    val needsVideoMargin: Boolean
        get() = videoType == "MUSIC_VIDEO_TYPE_OMV" || videoType == "MUSIC_VIDEO_TYPE_UGC" ||
            videoType == "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC"
}
