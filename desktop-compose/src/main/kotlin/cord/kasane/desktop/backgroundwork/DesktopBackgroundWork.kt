package cord.kasane.desktop.backgroundwork

import cord.kasane.desktop.analysis.DesktopAnalysis
import cord.kasane.desktop.offline.DesktopOffline
import cord.kasane.music.backgroundwork.BackgroundWorkBus
import cord.kasane.music.backgroundwork.DownloadWorkItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Feeds the shared [BackgroundWorkBus] from the live desktop orchestrators — the mirror of
 * AndroidBackgroundWork: the analysis worker state is polled (the queue is single-threaded,
 * a 700 ms poll never changes what it does), submissions/completions/failures arrive through
 * the hooks wired in [DesktopAnalysis], downloads come straight from the offline store's
 * progress flow.
 */
class DesktopBackgroundWork(
    private val analysis: DesktopAnalysis,
    private val offline: DesktopOffline,
    private val scope: CoroutineScope,
) {
    val bus = BackgroundWorkBus()

    fun start() {
        scope.launch {
            while (true) {
                bus.feedAnalysis { it.copy(
                    currentTrackId = analysis.runningTrackId,
                    currentTitle = null,
                    paused = analysis.paused,
                ) }
                delay(700)
            }
        }
        scope.launch {
            offline.progress.collectLatest { map ->
                val records = offline.records.value
                val items = map.mapNotNull { (id, p) ->
                    if (p.bytes <= 0 && p.total <= 0) return@mapNotNull null
                    val rec = records.firstOrNull { it.videoId == id }
                    DownloadWorkItem(
                        trackId = id,
                        title = rec?.track?.title ?: "",
                        artist = rec?.track?.artist ?: "",
                        fraction = if (p.total > 0) (p.bytes.toFloat() / p.total).coerceIn(0f, 1f) else null,
                    )
                }
                bus.feedDownloads(items)
            }
        }
    }

    /** Wired into the analysis submit sites: every accepted job grows the denominator. */
    fun jobSubmitted() = bus.feedAnalysis { it.copy(total = it.total + 1) }
    fun jobCompleted() = bus.feedAnalysis { it.copy(completed = it.completed + 1) }
    fun jobFailed() = bus.feedAnalysis { it.copy(failed = it.failed + 1) }
}
