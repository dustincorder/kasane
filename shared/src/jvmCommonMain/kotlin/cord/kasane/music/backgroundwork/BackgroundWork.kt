package cord.kasane.music.backgroundwork

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared reactive model of the app's background labor — audio analysis and offline
 * downloads — so the UI can answer "is something happening, and how far along is it"
 * without exposing internals (UX_GUIDELINES §2). The orchestrators stay untouched:
 * platforms feed snapshots in, the UI collects one flow. jvmCommon so the desktop
 * integration is wiring-only.
 */

/** One active download. [fraction] is 0..1 or null when the total size is unknown. */
data class DownloadWorkItem(
    val trackId: String,
    val title: String = "",
    val artist: String = "",
    val fraction: Float?,
)

/** Analysis pipeline snapshot. [total] grows as jobs are submitted, [completed]+[failed]
 *  approach it; [currentTrackId] is the track being decoded right now. */
data class AnalysisWorkState(
    val total: Int = 0,
    val completed: Int = 0,
    val failed: Int = 0,
    val currentTrackId: String? = null,
    val currentTitle: String? = null,
    val currentArtist: String? = null,
    val paused: Boolean = false,
) {
    val pending: Int get() = (total - completed - failed).coerceAtLeast(0)
    val active: Boolean get() = currentTrackId != null || pending > 0

    /** Human-readable single-line label for the track currently being analyzed, or null if unknown/paused. */
    fun currentTrackLabel(): String? {
        if (paused || currentTrackId == null) return null
        val t = currentTitle?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val a = currentArtist?.trim()?.takeIf { it.isNotEmpty() }
        return if (a != null) "$t — $a" else t
    }
}

data class BackgroundWorkState(
    val analysis: AnalysisWorkState = AnalysisWorkState(),
    val downloads: List<DownloadWorkItem> = emptyList(),
) {
    /** Nothing shows when nothing happens — the UI hides itself on this. */
    val idle: Boolean get() = !analysis.active && downloads.isEmpty()
}

/**
 * The mutable holder a platform service owns and the UI observes. All updates are
 * cheap copies; collectors throttle themselves.
 *
 * Desktop entry point: construct one instance next to the analysis controller and the
 * download manager, call [feedAnalysis]/[feedDownloads] from the same hooks Android
 * uses (see `A/backgroundwork/AndroidBackgroundWork.kt`), hand [state] to the UI.
 */
class BackgroundWorkBus {
    private val mutable = MutableStateFlow(BackgroundWorkState())
    val state: StateFlow<BackgroundWorkState> = mutable.asStateFlow()

    fun feedAnalysis(update: (AnalysisWorkState) -> AnalysisWorkState) {
        mutable.value = mutable.value.copy(analysis = update(mutable.value.analysis))
    }

    fun feedDownloads(items: List<DownloadWorkItem>) {
        mutable.value = mutable.value.copy(downloads = items)
    }
}
