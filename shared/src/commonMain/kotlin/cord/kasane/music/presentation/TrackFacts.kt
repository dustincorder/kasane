package cord.kasane.music.presentation

import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.automix.AutomixTools
import cord.kasane.music.metadata.TrackMetadata
import cord.kasane.music.model.Track
import kotlin.math.roundToInt

enum class Availability { Online, SavedOnDevice, Saving, SaveFailed, LocalFile }

/**
 * The facts shown in "Track details": the only place tempo and key appear (docs/design-system.md §13). Values come from the
 * local analysis and are never guessed: no analysis or low confidence means null.
 */
data class TrackFacts(
    val album: String?,
    val lengthSeconds: Int?,
    val tempoBpm: Int?,
    val key: String?,
    val availability: Availability,
    val releaseYear: String? = null,
) {
    companion object {
        /** Same confidence floor the transition explanations use for naming a key. */
        const val KEY_CONFIDENCE_MIN = 0.35f

        fun of(
            track: Track,
            analysis: TrackAnalysis?,
            offline: OfflineState? = null,
            metadata: TrackMetadata? = null,
        ): TrackFacts = TrackFacts(
            album = track.album?.trim()?.takeIf { it.isNotEmpty() }
                ?: metadata?.takeIf { it.trackId == track.id }?.releaseTitle?.trim()?.takeIf { it.isNotEmpty() },
            lengthSeconds = when {
                track.durationSeconds > 0.0 -> track.durationSeconds.roundToInt()
                analysis != null && analysis.durationSec > 0f -> analysis.durationSec.roundToInt()
                else -> null
            },
            tempoBpm = analysis?.bpm?.roundToInt(),
            key = analysis?.takeIf { it.keyConfidence >= KEY_CONFIDENCE_MIN }?.let { AutomixTools.formatKeyName(it.keyTonic, it.keyMinor) },
            availability = when {
                track.isLocal -> Availability.LocalFile
                offline == OfflineState.SAVED -> Availability.SavedOnDevice
                offline == OfflineState.DOWNLOADING || offline == OfflineState.QUEUED -> Availability.Saving
                offline == OfflineState.FAILED -> Availability.SaveFailed
                else -> Availability.Online
            },
            releaseYear = metadata?.takeIf { it.trackId == track.id }?.releaseDate?.substringBefore('-')
                ?.takeIf { year -> year.length == 4 && year.all { it in '0'..'9' } },
        )
    }
}
