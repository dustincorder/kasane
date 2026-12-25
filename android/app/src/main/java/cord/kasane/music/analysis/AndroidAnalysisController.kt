package cord.kasane.music.analysis

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import androidx.media3.datasource.cache.SimpleCache
import cord.kasane.music.offline.AudioFileDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Android adapter for the shared analysis engine: owns the [FileAnalysisCache] and the single
 * [AnalysisOrchestrator], wires platform pause hooks (battery saver / low battery / thermal
 * pressure / app backgrounded), scans the saved collection on start and submits decode jobs.
 *
 * Decode sources, per spec:
 *  - **online tracks**: never re-downloaded — they are analyzed by [AnalysisTap] while playing
 *  - **saved files**: decoded from the cache bytes via a scratch copy + MediaCodec, background
 *
 * Priority below playback: the worker runs on a single background thread with
 * [Process.THREAD_PRIORITY_LOWEST] ([THREAD_PRIORITY_AUDIO] would be malpractice here).
 */
class AndroidAnalysisController(
    private val app: Application,
    private val dao: AudioFileDao,
    private val savedCache: SimpleCache,
    private val tempCache: SimpleCache,
    private val scope: CoroutineScope,
    private val neural: cord.kasane.music.neural.NeuralControl? = null,
) {
    private val cache = FileAnalysisCache(File(app.filesDir, "analysis-cache"), maxBytes = 32L * 1024 * 1024, eagerLoad = false)
    @Volatile private var appInForeground = true

    private val powerManager get() = app.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val pauseChecks = listOf(
        PauseCheck { powerManager.isPowerSaveMode },
        PauseCheck { batteryLowAndUnplugged() },
        PauseCheck { thermalSevere() },
    )
    // Foreground gating applies ONLY to bulk scan work: the player is used in the background
    // (screen off, dozing) — that is exactly when the ahead-of-queue window must decode,
    // or transitions never get measured data (owner report: "only the playing track analyzes").
    private val opportunisticChecks = listOf(
        PauseCheck { !appInForeground },
    )

    private val workerDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "kasane-analysis").apply {
            priority = Thread.MIN_PRIORITY
            isDaemon = true
        }
    }.asCoroutineDispatcher()

    /** Observability feed — wired by KasaneApplication after construction; every hook is optional. */
    var workEvents: cord.kasane.music.backgroundwork.AndroidBackgroundWork? = null

    /** Snapshot of the analysis activity for the background-analysis dialog (UI contract):
     *  the track currently decoding, or null when the worker is idle. The UI polls this on its
     *  own ticker — analysis is a slow background process, a frame-rate flow is waste. */
    data class AnalysisActivity(val trackId: String, val title: String?, val artist: String?, val pendingCount: Int)
    val activity: AnalysisActivity?
        get() = orchestrator.runningJob?.let {
            AnalysisActivity(it.trackId, it.displayTitle, it.displayArtist, orchestrator.pendingCount)
        }

    val orchestrator = AnalysisOrchestrator(
        cache = cache,
        neural = neural,
        onReused = { workEvents?.jobCompleted() },
        sampleRate = AnalysisTap.TARGET_RATE,
        pauseChecks = pauseChecks,
        opportunisticPauseChecks = opportunisticChecks,
        externalScope = CoroutineScope(workerDispatcher),
        // The analysis MUST be handed in — decode-only scanning that drops results is wasted
        // battery by construction. This was the silent hole: playback-tap persisted, scan didn't.
        onResult = { id, analysis -> onAnalysis(id, analysis); workEvents?.jobCompleted() },
        onFailure = { id -> lookAheadIds.remove(id); workEvents?.jobFailed() },
    )

    private fun submitJob(job: AnalysisJob) {
        if (orchestrator.complete(job.trackId)) return
        workEvents?.jobSubmitted()
        orchestrator.submit(job)
    }

    private fun batteryLowAndUnplugged(): Boolean {
        val intent: Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else 100
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct <= 20 && !charging
    }

    private fun thermalSevere(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 29) powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        else false

    fun setForeground(foreground: Boolean) { appInForeground = foreground }

    fun submitPlaybackClip(id: String, pcm: FloatArray) {
        scope.launch(workerDispatcher) {
            if (pauseChecks.none { it.shouldPause() }) neural?.process(id, pcm)
        }
    }

    /** UI contract for the background-analysis dialog: which track is being decoded right now.
     *  Null when the worker is idle or paused. Metadata lookup stays upstream — the controller
     *  knows ids, not titles. Cold design: polls the orchestrator, publishes only on change. */
    data class ActiveAnalysis(val trackId: String, val title: String = "", val artist: String = "")
    val activeAnalysis = kotlinx.coroutines.flow.MutableStateFlow<ActiveAnalysis?>(null)
    @Volatile private var watchStarted = false
    fun startActiveWatcher(resolveMeta: suspend (String) -> Pair<String, String>?) {
        if (watchStarted) return
        watchStarted = true
        scope.launch {
            var lastId: String? = null
            while (true) {
                val running = orchestrator.runningTrackId
                if (running != lastId) {
                    lastId = running
                    activeAnalysis.value = running?.let { id ->
                        val meta = resolveMeta(id)
                        ActiveAnalysis(id, meta?.first.orEmpty(), meta?.second.orEmpty())
                    }
                }
                kotlinx.coroutines.delay(700)
            }
        }
    }

    /** Result hand-in from any path: persisted once, never re-analyzed (cache enforces it). */
    fun onAnalysis(trackId: String, analysis: TrackAnalysis, pcmBytesEstimate: Long = 0) {
        cache.put(trackId, analysis, pcmBytesEstimate.coerceAtLeast(1))
    }

    private val lookAheadIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun requestOnline(trackId: String, download: cord.kasane.music.analysis.AnalysisDownload,
        allowed: () -> Boolean, priority: AnalysisPriority = AnalysisPriority.FOREGROUND,
        expectedDurationSec: Double = 0.0,
        displayTitle: String? = null, displayArtist: String? = null,
        resolve: suspend () -> cord.kasane.music.analysis.AnalysisDownload.Source?) {
        if (orchestrator.complete(trackId) || !allowed() || !lookAheadIds.add(trackId)) return
        submitJob(AnalysisJob(trackId, priority, expectedDurationSec, displayTitle, displayArtist) { sink, cancelled ->
            val stop = { cancelled() || !allowed() }
            if (stop()) false else runCatching {
                val source = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(20000) { resolve() } }
                source != null && download.decode(source, stop) { file ->
                    OfflineDecode.decode(file, AnalysisTap.TARGET_RATE, sink, stop)
                }
            }.getOrDefault(false)
        })
    }

    fun analysis(trackId: String): TrackAnalysis? = cache.get(trackId)

    /** Scan the saved collection and queue background decode for everything not yet analyzed.
     *  Incremental by construction: the never-reanalyze guard drops analyzed tracks. */
    fun scanCollection() {
        scope.launch(Dispatchers.IO) {
            var submitted = 0; var skippedCached = 0; var rows = 0
            for (row in dao.all()) {
                rows++
                if (row.cacheKey.isEmpty() || row.contentLength <= 0) continue
                if (orchestrator.complete(row.videoId)) { skippedCached++; continue }
                submitted++
                submitJob(AnalysisJob(row.videoId, AnalysisPriority.BACKGROUND) { sink, isCancelled ->
                    decodeCached(row.cacheKey, row.contentLength, sink, isCancelled)
                        .also { ok -> android.util.Log.i("KasaneAnalysis", "decode videoId=${row.videoId} ok=$ok") }
                })
            }
            android.util.Log.i("KasaneAnalysis", "scan rows=$rows submitted=$submitted alreadyAnalyzed=$skippedCached")

        }
    }

    /** Imported local files are the perfect analysis candidates: decode straight from disk,
     *  no cache copying, no network ever. Same never-reanalyze guard. */
    fun analyzeLocalFile(trackId: String, file: java.io.File) {
        if (orchestrator.complete(trackId) || !file.exists()) return
        submitJob(AnalysisJob(
            trackId,
            AnalysisPriority.BACKGROUND,
            decode = { sink, isCancelled ->
                OfflineDecode.decode(file, AnalysisTap.TARGET_RATE, sink, isCancelled)
                    .also { ok -> android.util.Log.i("KasaneAnalysis", "decode local=$trackId ok=$ok") }
            },
            decodeExcerpts = { _, dur, isCancelled ->
                OfflineDecode.decodeExcerpts(file, dur, AnalysisTap.TARGET_RATE, isCancelled)
            },
        ))
    }

    /** Queue-proximate analysis, the KI-93 fix: whatever is about to play or be mixed into
     *  outranks the library scan. Cached bytes decode at PLAYBACK priority straight away;
     *  online tracks go the resolve+download path at the same priority. Idempotent — safe
     *  to call on every queue change. */
    suspend fun analyzeAhead(trackId: String, download: cord.kasane.music.analysis.AnalysisDownload,
        allowed: () -> Boolean, expectedDurationSec: Double = 0.0,
        displayTitle: String? = null, displayArtist: String? = null,
        resolve: suspend () -> cord.kasane.music.analysis.AnalysisDownload.Source?) {
        if (orchestrator.complete(trackId)) return
        val row = dao.get(trackId)
        if (row != null && row.cacheKey.isNotEmpty() && row.contentLength > 0) {
            android.util.Log.i("KasaneAnalysis", "analyzeAhead $trackId — cached decode at PLAYBACK priority")
            prioritize(trackId, row.cacheKey, row.contentLength, expectedDurationSec, displayTitle, displayArtist)
        } else {
            android.util.Log.i("KasaneAnalysis", "analyzeAhead $trackId — online path at PLAYBACK priority")
            requestOnline(trackId, download, allowed, AnalysisPriority.PLAYBACK, expectedDurationSec, displayTitle, displayArtist, resolve)
        }
    }

    /** A track entering the playback queue outranks the library scan. */
    fun prioritize(trackId: String, cacheKey: String, contentLength: Long, expectedDurationSec: Double = 0.0,
        displayTitle: String? = null, displayArtist: String? = null) {
        if (orchestrator.complete(trackId) || cacheKey.isEmpty() || contentLength <= 0) return
        submitJob(AnalysisJob(trackId, AnalysisPriority.PLAYBACK, expectedDurationSec, displayTitle, displayArtist) { sink, isCancelled ->
            val startedAt = android.os.SystemClock.elapsedRealtime()
            decodeCached(cacheKey, contentLength, sink, isCancelled)
                .also { ok -> android.util.Log.i("KasaneAnalysis", "decode videoId=$trackId ok=$ok prio=PLAYBACK elapsed=${android.os.SystemClock.elapsedRealtime() - startedAt}ms") }
        })
    }

    /** Copy the cached bytes out of whichever cache holds them (saved OR temp — OfflineManager
     *  plays from both) through the Cache API into a scratch file, decode with MediaCodec, delete
     *  the scratch. SimpleCache span layout is internal and must not be read directly. */
    private fun decodeCached(
        cacheKey: String,
        contentLength: Long,
        sink: (FloatArray) -> Unit,
        isCancelled: () -> Boolean,
    ): Boolean {
        val inSaved = savedCache.getCachedBytes(cacheKey, 0, contentLength)
        val inTemp = tempCache.getCachedBytes(cacheKey, 0, contentLength)
        val cache = listOf(savedCache, tempCache).firstOrNull {
            it.getCachedBytes(cacheKey, 0, contentLength) >= contentLength
        }
        if (cache == null) {
            val pct = maxOf(inSaved, inTemp) * 100 / contentLength.coerceAtLeast(1)
            android.util.Log.i("KasaneAnalysis", "incomplete cacheKey pct=$pct saved=$inSaved temp=$inTemp need=$contentLength")
            return false
        }
        val scratch = File.createTempFile("kasane-decode-", ".bin", app.cacheDir)
        try {
            val source = androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache).createDataSource()
            val spec = androidx.media3.datasource.DataSpec.Builder()
                .setUri("kasane-cache://$cacheKey").setKey(cacheKey)
                .setPosition(0).setLength(contentLength).build()
            source.open(spec)
            scratch.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var remaining = contentLength
                while (remaining > 0) {
                    if (isCancelled()) return false
                    val n = source.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                }
                out.flush()
            }
            runCatching { source.close() }
            if (scratch.length() < contentLength) {
                android.util.Log.i("KasaneAnalysis", "scratch short ${scratch.length()}/$contentLength")
                return false
            }
            return OfflineDecode.decode(scratch, AnalysisTap.TARGET_RATE, sink, isCancelled)
        } catch (t: Throwable) {
            android.util.Log.i("KasaneAnalysis", "copy/decode error ${t.javaClass.simpleName}")
            return false
        } finally {
            scratch.delete()
        }
    }

}
