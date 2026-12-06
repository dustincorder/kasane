package cord.kasane.music.backgroundwork

import cord.kasane.music.analysis.AndroidAnalysisController
import cord.kasane.music.offline.OfflineManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Feeds the shared [BackgroundWorkBus] from the live Android orchestrators — nothing here
 * does work, it only observes: the analysis orchestrator is polled for its volatile worker
 * state (the queue itself is single-threaded, a 700 ms poll never changes what it does),
 * submissions/completions/failures arrive through the hooks wired in the controller, and
 * downloads come straight from OfflineManager's progress flow.
 */
class AndroidBackgroundWork(
    private val controller: AndroidAnalysisController,
    private val offline: OfflineManager,
    private val trackDao: cord.kasane.music.data.TrackDao,
    private val scope: CoroutineScope,
) {
    val bus = BackgroundWorkBus()

    fun start() {
        scope.launch {
            var cachedId: String? = null
            var cachedMeta: Pair<String, String>? = null
            while (true) {
                val job = controller.orchestrator.runningJob
                val running = job?.trackId ?: controller.orchestrator.runningTrackId
                val paused = controller.orchestrator.paused
                val active = controller.activeAnalysis.value?.takeIf { it.trackId == running }
                if (running != null && running != cachedId && active == null && job?.displayTitle.isNullOrBlank()) {
                    cachedId = running
                    cachedMeta = withContext(Dispatchers.IO) {
                        runCatching { trackDao.getTrackById(running) }.getOrNull()?.let { it.title to it.artist }
                    }
                } else if (running == null) {
                    cachedId = null
                    cachedMeta = null
                }
                val title = job?.displayTitle?.takeIf(String::isNotBlank)
                    ?: active?.title?.takeIf(String::isNotBlank)
                    ?: cachedMeta?.first?.takeIf(String::isNotBlank)
                val artist = job?.displayArtist?.takeIf(String::isNotBlank)
                    ?: active?.artist?.takeIf(String::isNotBlank)
                    ?: cachedMeta?.second?.takeIf(String::isNotBlank)
                bus.feedAnalysis {
                    it.copy(
                        currentTrackId = running,
                        currentTitle = title,
                        currentArtist = artist,
                        paused = paused,
                    )
                }
                delay(700)
            }
        }
        scope.launch {
                offline.progress.collectLatest { map ->
                val items = withContext(Dispatchers.IO) {
                    map.map { (id, p) ->
                        val rec = runCatching { trackDao.getTrackById(id) }.getOrNull()
                        DownloadWorkItem(
                            trackId = id,
                            title = rec?.title ?: "",
                            artist = rec?.artist ?: "",
                            fraction = if (p.total > 0) (p.bytes.toFloat() / p.total).coerceIn(0f, 1f) else null,
                        )
                    }
                }
                bus.feedDownloads(items)
            }
        }
    }

    /** Wired into the controller's submit sites: every accepted job grows the denominator. */
    fun jobSubmitted() = bus.feedAnalysis { it.copy(total = it.total + 1) }
    fun jobCompleted() = bus.feedAnalysis { it.copy(completed = it.completed + 1) }
    fun jobFailed() = bus.feedAnalysis { it.copy(failed = it.failed + 1) }
}
