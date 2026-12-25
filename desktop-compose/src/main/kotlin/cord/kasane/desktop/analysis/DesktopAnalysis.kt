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
 * Online streams are never re-downloaded for analysis: the stream follower decodes the
 * write-through cache as it fills DURING playback (KI-74 closed); bytes mpv already pulls are
 * write-through cached by the offline store, and once a track completes there it is analyzed
 * from the local file like any saved track (documented in KNOWN_ISSUES — mid-stream PCM tee
 * of compressed containers is not viable through mpv).
 */
class DesktopAnalysis(
    root: File,
    cacheBudgetBytes: Long = 64L * 1024 * 1024,
    private val cpuLoad: () -> Double = ::systemCpuLoad,
    private val onBattery: () -> Boolean = { linuxOnBattery() },
    private val neural: cord.kasane.music.neural.NeuralControl? = null,
    private val decodeStream: (File, (FloatArray) -> Unit, () -> Boolean) -> Boolean = { f, sink, cancel -> streamDecodeFfmpeg(f, sink, cancel) },
) {
    val cache: AnalysisCache = FileAnalysisCache(root, cacheBudgetBytes, eagerLoad = false)

    private val _analyses = MutableStateFlow<Map<String, TrackAnalysis>>(emptyMap())
    /** Freshly produced analyses by track id — consumers (recommendations/automix) subscribe. */
    val analyses = _analyses.asStateFlow()

    // A dedicated low-priority daemon thread: the orchestrator worker never competes with playback.
    private val workerDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kasane-analysis").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }.asCoroutineDispatcher()

    private val orchestrator = AnalysisOrchestrator(
        cache = cache,
        neural = neural,
        onReused = { settleJob(it, ok = true) },
        pauseChecks = listOf(
            // Deliberately NOT "playback active": KI-74 closure — the playing track is analyzed
            // during listening (stream follower is network-paced, ~1% CPU; ffmpeg is reniced;
            // the worker thread is MIN_PRIORITY). System-wide pressure still pauses everything.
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
    val runningJob: AnalysisJob? get() = orchestrator.runningJob
    val pendingCount: Int get() = orchestrator.pendingCount
    val paused: Boolean get() = orchestrator.paused

    /** Observability feed for the background-work indicator — wired after construction. */
    var workEvents: cord.kasane.desktop.backgroundwork.DesktopBackgroundWork? = null

    /** Late-wired bridge into the offline store's write-through stream cache — the follower
     *  reads bytes mpv already pulled, never the network. Wired in DesktopApp init. */
    var streamCache: StreamCacheAccess? = null

    /** Observability: the last track the stream follower completed/aborted — distinguishes the
     *  follow path from file-scan decode in live verification. */
    @Volatile var lastFollowEvent: String? = null
        private set

    /** What the follower needs from the offline store — nothing more. */
    interface StreamCacheAccess {
        fun contentLength(videoId: String): Long
        fun contiguousPrefix(videoId: String): Long
        fun streamFile(videoId: String): java.io.File?
    }

    /**
     * Analyze an online track WHILE it plays (KI-74): the decode consumes the write-through
     * cache's contiguous prefix as it grows — zero extra network bytes, the earliest possible
     * completion the no-redownload spec allows. The result is cached only when the whole file
     * was decoded; a truncated session (skip before the tail arrived, long pause) discards the
     * partial work honestly and the track stays analyzable for the next play or cache scan.
     */
    fun submitStreamFollow(
        trackId: String,
        priority: AnalysisPriority = AnalysisPriority.PLAYBACK,
        displayTitle: String? = null,
        displayArtist: String? = null,
    ) {
        if (orchestrator.complete(trackId)) return
        val bridge = streamCache ?: return
        if (inFlight.add(trackId)) workEvents?.jobSubmitted()
        orchestrator.submit(AnalysisJob(trackId, priority, displayTitle = displayTitle, displayArtist = displayArtist) { sink, isCancelled ->
            followStreamDecode(bridge, trackId, sink, isCancelled).also { ok ->
                lastFollowEvent = "$trackId:${if (ok) "completed" else "aborted"}"
            }
        })
    }
    /** Ids already in the queue or in flight — duplicate scan submissions never inflate the counter. */
    private val inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Analyze [file] for [trackId] unless a current-version entry exists. */
    fun submit(
        trackId: String,
        file: File,
        priority: AnalysisPriority = AnalysisPriority.BACKGROUND,
        displayTitle: String? = null,
        displayArtist: String? = null,
    ) {
        if (!file.isFile || file.length() <= 0) return
        if (orchestrator.complete(trackId)) return
        if (inFlight.add(trackId)) workEvents?.jobSubmitted()
        orchestrator.submit(AnalysisJob(
            trackId,
            priority,
            displayTitle = displayTitle,
            displayArtist = displayArtist,
            decode = { sink, isCancelled -> decodeStream(file, sink, isCancelled) },
            decodeExcerpts = { _, dur, isCancelled -> decodeExcerpts(file, dur, isCancelled) },
        ))
    }

    internal fun settleJob(trackId: String, ok: Boolean) {
        lookAheadIds.remove(trackId)
        if (inFlight.remove(trackId)) {
            if (ok) workEvents?.jobCompleted() else workEvents?.jobFailed()
        }
    }

    private val lookAheadIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun requestOnline(
        trackId: String,
        download: cord.kasane.music.analysis.AnalysisDownload,
        allowed: () -> Boolean,
        displayTitle: String? = null,
        displayArtist: String? = null,
        resolve: suspend () -> cord.kasane.music.analysis.AnalysisDownload.Source,
    ) {
        if (orchestrator.complete(trackId) || !allowed() || !lookAheadIds.add(trackId)) return
        if (inFlight.add(trackId)) workEvents?.jobSubmitted()
        orchestrator.submit(AnalysisJob(trackId, AnalysisPriority.FOREGROUND, displayTitle = displayTitle, displayArtist = displayArtist) { sink, cancelled ->
            val stop = { cancelled() || !allowed() }
            if (stop()) false else runCatching {
                val source = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(20000) { resolve() } }
                download.decode(source, stop) { file -> decodeStream(file, sink, stop) }
            }.getOrDefault(false)
        })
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

        fun decodeExcerpts(
            file: File,
            durationSec: Float,
            isCancelled: () -> Boolean,
            ffmpeg: String = "ffmpeg",
        ): FloatArray? {
            if (durationSec < 15f) return null
            val windowSamples = DECODE_RATE * 3
            val out = FloatArray(windowSamples * 3)
            val targets = floatArrayOf(0.25f, 0.50f, 0.75f)
            val byteBuf = ByteArray(4096 * 4)
            val bb = ByteBuffer.wrap(byteBuf).order(ByteOrder.LITTLE_ENDIAN)
            for ((slot, frac) in targets.withIndex()) {
                if (isCancelled()) return null
                val startSec = (durationSec * frac).coerceAtLeast(0f)
                val process = try {
                    ProcessBuilder("nice", "-n", "19", ffmpeg, "-v", "error",
                        "-ss", "%.2f".format(java.util.Locale.US, startSec),
                        "-t", "3.2", "-i", file.absolutePath,
                        "-vn", "-ac", "1", "-ar", DECODE_RATE.toString(), "-f", "f32le", "pipe:1")
                        .redirectErrorStream(false).start()
                } catch (_: Exception) { return null }
                var collected = 0
                val base = slot * windowSamples
                try {
                    val input = process.inputStream
                    while (collected < windowSamples) {
                        if (isCancelled()) { process.destroyForcibly(); return null }
                        val filled = readFully(input, byteBuf)
                        if (filled <= 0) break
                        val count = filled / 4
                        bb.clear()
                        for (i in 0 until count) {
                            val s = bb.getFloat()
                            if (collected < windowSamples) {
                                out[base + collected] = s
                                collected++
                            }
                        }
                        if (filled < byteBuf.size) break
                    }
                } finally {
                    process.destroy()
                }
                if (collected < windowSamples) return null
            }
            return out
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
                ProcessBuilder("nice", "-n", "19", ffmpeg, "-v", "error", "-i", file.absolutePath,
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

        /**
         * Decode the write-through cache of [trackId] as it fills: feed newly contiguous bytes
         * into an ffmpeg pipe (stdin writer thread) while the worker reads PCM blocks off stdout.
         * Verified behavior: itag-140 mp4 through a non-seekable pipe decodes byte-identically to
         * file input, and output appears proportionally as input bytes arrive. Success strictly
         * requires every byte of the stream — partial audio never enters the versioned cache.
         */
        internal fun followStreamDecode(
            bridge: StreamCacheAccess,
            trackId: String,
            sink: (FloatArray) -> Unit,
            isCancelled: () -> Boolean,
            ffmpeg: String = "ffmpeg",
            appearTimeoutMs: Long = 30_000,
            stallTimeoutMs: Long = 120_000,
        ): Boolean {
            val start = System.currentTimeMillis()
            // Wait for the first write-through bytes to create the record.
            var total = bridge.contentLength(trackId)
            while (total <= 0) {
                if (isCancelled() || System.currentTimeMillis() - start > appearTimeoutMs) return false
                Thread.sleep(200)
                total = bridge.contentLength(trackId)
            }
            val process = try {
                ProcessBuilder("nice", "-n", "19", ffmpeg, "-v", "error", "-i", "pipe:0",
                    "-vn", "-ac", "1", "-ar", DECODE_RATE.toString(), "-f", "f32le", "pipe:1")
                    .redirectErrorStream(false).start()
            } catch (_: Exception) { return false }

            val writeFailed = java.util.concurrent.atomic.AtomicBoolean(false)
            val fed = java.util.concurrent.atomic.AtomicLong(0)
            val writer = Thread({
                try {
                    val out = process.outputStream
                    val chunk = ByteArray(64 * 1024)
                    var lastProgressAt = System.currentTimeMillis()
                    while (fed.get() < total) {
                        if (isCancelled()) { writeFailed.set(true); break }
                        val prefix = bridge.contiguousPrefix(trackId)
                        if (prefix > fed.get()) {
                            val file = bridge.streamFile(trackId)
                            if (file == null) { writeFailed.set(true); break }
                            java.io.RandomAccessFile(file, "r").use { raf ->
                                raf.seek(fed.get())
                                val want = minOf(chunk.size.toLong(), prefix - fed.get())
                                var read = 0L
                                while (read < want) {
                                    val n = raf.read(chunk, read.toInt(), (want - read).toInt())
                                    if (n < 0) break
                                    read += n
                                }
                                if (read > 0) {
                                    out.write(chunk, 0, read.toInt())
                                    out.flush()
                                    fed.addAndGet(read)
                                    lastProgressAt = System.currentTimeMillis()
                                }
                            }
                        } else {
                            if (System.currentTimeMillis() - lastProgressAt > stallTimeoutMs) {
                                // Playback paused/seeked away before the tail arrived — the partial
                                // decode is discarded; nothing cached, the track stays analyzable.
                                writeFailed.set(true); break
                            }
                            Thread.sleep(150)
                        }
                    }
                    runCatching { out.close() }
                } catch (_: Exception) { writeFailed.set(true) }
            }, "kasane-stream-follow").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
            writer.start()

            return try {
                val input = process.inputStream
                val byteBuf = ByteArray(BLOCK_FLOATS * 4)
                val floats = FloatArray(BLOCK_FLOATS)
                val bb = java.nio.ByteBuffer.wrap(byteBuf).order(java.nio.ByteOrder.LITTLE_ENDIAN)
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
                writer.join(10_000)
                val rc = process.waitFor()
                !writeFailed.get() && fed.get() >= total && rc == 0
            } catch (_: Exception) {
                process.destroyForcibly()
                false
            } finally {
                runCatching { process.destroyForcibly() }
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
