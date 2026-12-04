package cord.kasane.desktop.analysis

import cord.kasane.music.analysis.AnalysisCache
import cord.kasane.music.analysis.AnalysisJob
import cord.kasane.music.analysis.AnalysisOrchestrator
import cord.kasane.music.analysis.AnalysisPriority
import cord.kasane.music.analysis.FileAnalysisCache
import cord.kasane.music.analysis.PauseCheck
import cord.kasane.music.analysis.TrackAnalysis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * Desktop adapter of the audio-analysis track (MI-1): decodes saved/cached files with ffmpeg
 * into streaming PCM blocks and feeds the shared single-worker [AnalysisOrchestrator].
 *
 * Budgets and rules honored here (spec §5):
 *  - ffmpeg stdout is consumed in small blocks — a full track never materializes in RAM;
 *  - the worker runs on its own daemon thread at minimum priority — playback always wins;
 *  - pause hooks: playback active, system CPU saturated, laptop on battery;
 *  - results persist through the versioned [FileAnalysisCache] — unchanged tracks are never re-analyzed.
 *
 * Online streams are deliberately NOT re-downloaded for analysis: bytes mpv already pulls are
 * write-through cached by the offline store, and once a track completes there it is analyzed
 * from the local file like any saved track (documented in KNOWN_ISSUES — mid-stream PCM tee
 * of compressed containers is not viable through mpv).
 */
class DesktopAnalysis(
    root: File,
    cacheBudgetBytes: Long = 64L * 1024 * 1024,
    /** Wired after the player exists: true while music is playing — analysis yields. */
    private val playbackActive: () -> Boolean = { false },
    private val cpuLoad: () -> Double = ::systemCpuLoad,
    private val onBattery: () -> Boolean = { linuxOnBattery() },
    private val decodeStream: (File, (FloatArray) -> Unit, () -> Boolean) -> Boolean = { f, sink, cancel -> streamDecodeFfmpeg(f, sink, cancel) },
) {
    val cache: AnalysisCache = FileAnalysisCache(root, cacheBudgetBytes)

    private val _analyses = MutableStateFlow<Map<String, TrackAnalysis>>(emptyMap())
    /** Freshly produced analyses by track id — consumers (recommendations/automix) subscribe. */
    val analyses = _analyses.asStateFlow()

    // A dedicated low-priority daemon thread: the orchestrator worker never competes with playback.
    private val workerDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kasane-analysis").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }.asCoroutineDispatcher()

    private val orchestrator = AnalysisOrchestrator(
        cache = cache,
        pauseChecks = listOf(
            PauseCheck { playbackActive() },
            PauseCheck { cpuLoad() >= CPU_PAUSE_THRESHOLD },
            PauseCheck { onBattery() },
        ),
        onResult = { trackId, analysis ->
            cache.put(trackId, analysis, serializedEstimate(analysis))
            _analyses.value = _analyses.value + (trackId to analysis)
            settleJob(trackId, ok = true)
        },
        onFailure = { trackId -> settleJob(trackId, ok = false) },
        externalScope = CoroutineScope(workerDispatcher),
    )

    val runningTrackId: String? get() = orchestrator.runningTrackId
    val pendingCount: Int get() = orchestrator.pendingCount
    val paused: Boolean get() = orchestrator.paused

    /** Observability feed for the background-work indicator — wired after construction. */
    var workEvents: cord.kasane.desktop.backgroundwork.DesktopBackgroundWork? = null
    /** Ids already in the queue or in flight — duplicate scan submissions never inflate the counter. */
    private val inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Analyze [file] for [trackId] unless a current-version entry exists. */
    fun submit(trackId: String, file: File, priority: AnalysisPriority = AnalysisPriority.BACKGROUND) {
        if (!file.isFile || file.length() <= 0) return
        if (cache.has(trackId)) return
        if (inFlight.add(trackId)) workEvents?.jobSubmitted()
        orchestrator.submit(AnalysisJob(trackId, priority) { sink, isCancelled ->
            decodeStream(file, sink, isCancelled)
        })
    }

    internal fun settleJob(trackId: String, ok: Boolean) {
        if (inFlight.remove(trackId)) {
            if (ok) workEvents?.jobCompleted() else workEvents?.jobFailed()
        }
    }

    fun analysisFor(trackId: String): TrackAnalysis? = cache.get(trackId)

    fun close() = orchestrator.shutdown()

    companion object {
        /** System CPU load above this pauses analysis — the machine's real work wins. */
        const val CPU_PAUSE_THRESHOLD = 0.85
        const val DECODE_RATE = 22050
        private const val BLOCK_FLOATS = 4096

        /** Rough serialized-size estimate for cache budgeting — bytes of the JSON entry. */
        fun serializedEstimate(a: TrackAnalysis): Long =
            256L + a.structure.size * 40L

        fun systemCpuLoad(): Double = runCatching {
            (java.lang.management.ManagementFactory.getOperatingSystemMXBean()
                as? com.sun.management.OperatingSystemMXBean)?.cpuLoad ?: 0.0
        }.getOrDefault(0.0)

        /**
         * True when any Linux sysfs battery is discharging. No battery (desktop PC, or sysfs
         * hidden) means mains power — analysis may run. Readable dirs injectable in tests.
         */
        fun linuxOnBattery(powerSupplyRoot: File = File("/sys/class/power_supply")): Boolean {
            val entries = powerSupplyRoot.listFiles() ?: return false
            return entries.any { entry ->
                runCatching {
                    File(entry, "type").readText().trim() == "Battery" &&
                        File(entry, "status").readText().trim().equals("Discharging", true)
                }.getOrDefault(false)
            }
        }

        /**
         * ffmpeg → mono f32le PCM on stdout, consumed in [BLOCK_FLOATS]-sized blocks and fed to
         * [sink] as they arrive — steady-state memory is a handful of blocks, not the track.
         * Cancellation destroys the process promptly. False when ffmpeg or the decode fails.
         */
        fun streamDecodeFfmpeg(
            file: File,
            sink: (FloatArray) -> Unit,
            isCancelled: () -> Boolean,
            ffmpeg: String = "ffmpeg",
        ): Boolean {
            val process = try {
                ProcessBuilder(ffmpeg, "-v", "error", "-i", file.absolutePath,
                    "-vn", "-ac", "1", "-ar", DECODE_RATE.toString(), "-f", "f32le", "pipe:1")
                    .redirectErrorStream(false).start()
            } catch (_: Exception) { return false }
            try {
                val input = process.inputStream
                val byteBuf = ByteArray(BLOCK_FLOATS * 4)
                val floats = FloatArray(BLOCK_FLOATS)
                val bb = ByteBuffer.wrap(byteBuf).order(ByteOrder.LITTLE_ENDIAN)
                while (true) {
                    if (isCancelled()) { process.destroyForcibly(); return false }
                    val filled = readFully(input, byteBuf)
                    if (filled <= 0) break
                    val count = filled / 4
                    bb.clear()
                    for (i in 0 until count) floats[i] = bb.getFloat()
                    sink(if (count == BLOCK_FLOATS) floats else floats.copyOf(count))
                    if (filled < byteBuf.size) break
                }
                return process.waitFor() == 0
            } catch (_: Exception) {
                process.destroyForcibly()
                return false
            }
        }

        private fun readFully(input: InputStream, buf: ByteArray): Int {
            var total = 0
            while (total < buf.size) {
                val n = input.read(buf, total, buf.size - total)
                if (n < 0) break
                total += n
            }
            return total
        }
    }
}
