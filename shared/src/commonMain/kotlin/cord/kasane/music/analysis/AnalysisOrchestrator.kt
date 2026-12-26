package cord.kasane.music.analysis

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Priority of an analysis job: a track about to play outranks library background scans.
 */
enum class AnalysisPriority { PLAYBACK, FOREGROUND, BACKGROUND }

/**
 * One unit of analysis work. [decode] streams mono PCM blocks into the analyzer — the
 * platform adapter owns decoding (ffmpeg pipe, Media3, whatever) and must honor
 * [isCancelled] between blocks so playback-priority jobs preempt promptly.
 */
data class AnalysisJob(
    val trackId: String,
    val priority: AnalysisPriority = AnalysisPriority.BACKGROUND,
    /** Metadata duration when the caller knows it — the poison guard: a finished analysis whose
     *  measured length contradicts the track's real length is a partial decode, never a valid
     *  analysis, and must not be cached. 0.0 = unknown, no guard. */
    val expectedDurationSec: Double = 0.0,
    /** Display metadata for the analysis-activity UI contract — the orchestrator does not use it,
     *  controllers surface it so a dialog can name the track currently being analyzed. */
    val displayTitle: String? = null,
    val displayArtist: String? = null,
    /** Optional seek-only fast path for neural excerpt extraction when DSP is already cached. */
    val decodeExcerpts: ((trackId: String, durationSec: Float, isCancelled: () -> Boolean) -> FloatArray?)? = null,
    /** Stream-decode hook: feed mono float blocks into [sink], return false to abort early.
     *  Runs on the single worker — never block on network outside this hook. */
    val decode: (sink: (FloatArray) -> Unit, isCancelled: () -> Boolean) -> Boolean,
)

/** Platform hook: true pauses the worker — battery saver, thermal pressure, playback under load. */
fun interface PauseCheck { fun shouldPause(): Boolean }

/**
 * The single background analyzer of the app: a priority queue, one worker (the DSP core is
 * single-threaded by design — parallelizing it buys heat, not latency), pause hooks the
 * platforms wire to battery/thermal/playback state. Cancellation is cooperative through the
 * decode hook. The never-reanalyze invariant is enforced here: a track with a current-version
 * cache entry is dropped on submission. Pure Kotlin, zero dependencies beyond coroutines.
 */
class AnalysisOrchestrator(
    private val cache: AnalysisCache,
    private val sampleRate: Int = 22050,
    private val pauseChecks: List<PauseCheck> = emptyList(),
    /** Checks that pause only BACKGROUND-priority work (bulk catalog scans). PLAYBACK-priority
     *  jobs — the few tracks immediately ahead in the queue — ignore these: their whole purpose
     *  is finishing before the boundary regardless of foreground state, and they are bounded
     *  work (a handful of tracks), unlike the unbounded scan. Battery/thermal hard checks
     *  still apply to everything. */
    private val opportunisticPauseChecks: List<PauseCheck> = emptyList(),
    private val pausePollMs: Long = 500,
    private val onResult: (trackId: String, analysis: TrackAnalysis) -> Unit = { _, _ -> },
    /** Terminal failure or cancellation — the job will never produce a result. For observability feeds. */
    private val onFailure: (trackId: String) -> Unit = {},
    externalScope: CoroutineScope? = null,
    private val neural: cord.kasane.music.neural.NeuralControl? = null,
    private val onReused: (String) -> Unit = {},
) {
    private val ownScope = externalScope == null
    private val scope = externalScope ?: CoroutineScope(Dispatchers.Default)

    private val lock = Mutex()
    private val queue = ArrayList<Pair<Long, AnalysisJob>>() // (seq, job), kept priority-sorted
    private val cancelled = mutableSetOf<String>()
    /** Ids whose in-flight decode should abort cooperatively and be REQUEUED (not dropped) —
     *  set when a PLAYBACK-priority job arrives behind a long background decode. */
    private val preempted = mutableSetOf<String>()
    private var seq = 0L
    private var worker: Job? = null

    @Volatile var runningTrackId: String? = null
        private set
    /** The job currently decoding (or null when idle) — carries displayTitle/displayArtist for
     *  the analysis-activity UI contract. Read-only snapshot; updated around each decode. */
    @Volatile var runningJob: AnalysisJob? = null
        private set
    @Volatile var paused = false
        private set

    val pendingCount: Int get() = queue.size

    fun complete(id: String) = cache.has(id) && neural?.needs(id) != true

    fun submit(job: AnalysisJob) {
        if (complete(job.trackId)) return
        scope.launch {
            lock.withLock {
                if (queue.any { it.second.trackId == job.trackId }) return@withLock
                queue += (seq++ to job)
                queue.sortWith(compareBy({ it.second.priority }, { it.first }))
                // Priority inversion break: a bulk decode already in flight would otherwise hold
                // the single worker for minutes while the queue-ahead window starves behind it.
                if (job.priority == AnalysisPriority.PLAYBACK) {
                    runningJob?.takeIf { it.priority == AnalysisPriority.BACKGROUND }?.let { preempted += it.trackId }
                }
                // Enqueue and worker ownership must be atomic: simultaneous submissions
                // otherwise both observe no worker and start two concurrent decoders.
                if (worker == null) worker = scope.launch { run() }
            }
        }
    }

    fun cancel(trackId: String) {
        scope.launch {
            lock.withLock {
                cancelled += trackId
                queue.removeAll { it.second.trackId == trackId }
            }
        }
    }

    fun shutdown() {
        scope.launch { lock.withLock { queue.clear() } }
        worker?.cancel()
        if (ownScope) scope.cancel()
    }

    private suspend fun run() {
        while (true) {
            val job = lock.withLock {
                queue.removeFirstOrNull()?.second.also { if (it == null) worker = null }
            } ?: break
            if (lock.withLock { job.trackId in cancelled }) {
                lock.withLock { cancelled -= job.trackId }
                continue
            }
            if (complete(job.trackId)) {
                onReused(job.trackId)
                continue
            }
            // cooperative pause: hard checks gate everything; opportunistic checks (foreground
            // state) gate only bulk background work — never the queue-ahead window
            while (pauseChecks.any { it.shouldPause() } ||
                (job.priority != AnalysisPriority.PLAYBACK && opportunisticPauseChecks.any { it.shouldPause() })) {
                paused = true
                delay(pausePollMs)
            }
            paused = false
            runningTrackId = job.trackId
            runningJob = job
            val cached = cache.get(job.trackId)
            val reuse = cached != null
            if (reuse && neural?.needs(job.trackId) != true) {
                runningTrackId = null
                runningJob = null
                onReused(job.trackId)
                continue
            }
            val fastExcerpts = if (cached != null && cached.durationSec >= 15f && job.decodeExcerpts != null) {
                runCatching {
                    job.decodeExcerpts.invoke(job.trackId, cached.durationSec) {
                        job.trackId in cancelled || job.trackId in preempted ||
                            (neural?.state?.value?.enabled != true && neural?.vadState?.value?.enabled != true && neural?.setoState?.value?.enabled != true)
                    }
                }.getOrNull()
            } else null
            if (fastExcerpts != null && cached != null) {
                runningTrackId = null
                runningJob = null
                val wasPreempted = lock.withLock { (job.trackId in preempted).also { if (it) preempted -= job.trackId } }
                val wasCancelled = lock.withLock { (job.trackId in cancelled).also { if (it) cancelled -= job.trackId } }
                if (wasPreempted && job.trackId !in cancelled && !complete(job.trackId)) {
                    lock.withLock {
                        if (queue.none { it.second.trackId == job.trackId }) {
                            queue += (seq++ to job)
                            queue.sortWith(compareBy({ it.second.priority }, { it.first }))
                        }
                    }
                    continue
                }
                if (!wasCancelled && !wasPreempted) {
                    val refined = refineVocalsFromExcerpts(cached, fastExcerpts)
                    if (refined != null) {
                        onResult(job.trackId, refined)
                    } else {
                        onReused(job.trackId)
                    }
                    neural?.process(job.trackId, fastExcerpts)
                } else {
                    onReused(job.trackId)
                }
                continue
            }
            val analyzer = if (reuse) null else StreamingAnalyzer(sampleRate)
            val needVad = neural?.vadState?.value?.enabled == true
            val clip = if (neural?.needs(job.trackId) == true) cord.kasane.music.neural.MusicExcerpts(sampleRate) else null
            val vocalWin = if (needVad) cord.kasane.music.neural.VocalWindows(sampleRate) else null
            var failed = false
            try {
                if (!job.decode({ block ->
                        analyzer?.feed(block)
                        clip?.feed(block)
                        vocalWin?.feed(block)
                    },
                        { job.trackId in cancelled || job.trackId in preempted ||
                            (reuse && neural?.state?.value?.enabled != true && !needVad && neural?.setoState?.value?.enabled != true) })) failed = true
            } catch (_: Throwable) { failed = true }
            runningTrackId = null
            runningJob = null
            val wasPreempted = lock.withLock { (job.trackId in preempted).also { if (it) preempted -= job.trackId } }
            if (wasPreempted && job.trackId !in cancelled && !complete(job.trackId)) {
                // aborted for priority traffic — requeue behind it, never lose the work
                lock.withLock {
                    if (queue.none { it.second.trackId == job.trackId }) {
                        queue += (seq++ to job)
                        queue.sortWith(compareBy({ it.second.priority }, { it.first }))
                    }
                }
                continue
            }
            val wasCancelled = lock.withLock { (job.trackId in cancelled).also { if (it) cancelled -= job.trackId } }
            if (cached != null) {
                val selected = if (!failed && !wasCancelled && !wasPreempted) clip?.select(cached) else null
                val refined = if (!failed && !wasCancelled && !wasPreempted && vocalWin != null) {
                    refineVocalsFromWindows(cached, vocalWin)
                } else null
                if (refined != null) {
                    onResult(job.trackId, refined)
                } else {
                    onReused(job.trackId)
                }
                if (selected != null) neural?.process(job.trackId, selected)
                continue
            }
            val result = if (!failed && !wasCancelled) analyzer?.result() else null
            // Poison guard: partial decodes must never become cache entries. A measured length far
            // short of the known track length means the stream/decode died early — caching it would
            // poison every downstream consumer (live-caught: 0.65s and 18.9s analyses of 128s/288s
            // tracks silently killing every transition they touched).
            val expected = job.expectedDurationSec
            val poisoned = result != null && expected > 0 && result.durationSec > 0 &&
                kotlin.math.abs(result.durationSec - expected) > maxOf(6.0, expected * 0.08)
            if (result != null && !poisoned) {
                val selected = clip?.select(result)
                val finalResult = (if (vocalWin != null) refineVocalsFromWindows(result, vocalWin) else null) ?: result
                onResult(job.trackId, finalResult)
                if (selected != null && neural?.needs(job.trackId) == true) neural.process(job.trackId, selected)
            }
            else onFailure(job.trackId)
        }
    }

    /**
     * Runs FireRedVAD AED on full 16 kHz intro (up to 24 s) and outro (up to 36 s) windows,
     * merging detections back into [analysis] while preserving unmeasured middle sections.
     */
    private suspend fun refineVocalsFromWindows(
        analysis: TrackAnalysis,
        windows: cord.kasane.music.neural.VocalWindows,
    ): TrackAnalysis? {
        if (neural?.vadState?.value?.enabled != true) return null
        val intro = windows.intro16k()
        val outroPair = windows.outro16k(analysis.durationSec)
        val measured = mutableListOf<VocalSection>()
        val ranges = mutableListOf<Pair<Float, Float>>()

        if (intro.size >= 400) {
            neural.detectVocals(intro, offsetSec = 0f)?.let {
                measured += it
                ranges += 0f to (intro.size.toFloat() / cord.kasane.music.neural.VocalWindows.TARGET_RATE)
            }
        }
        if (outroPair != null && outroPair.second.size >= 400) {
            val (off, pcm) = outroPair
            neural.detectVocals(pcm, offsetSec = off)?.let {
                measured += it
                ranges += off to (off + pcm.size.toFloat() / cord.kasane.music.neural.VocalWindows.TARGET_RATE)
            }
        }
        if (ranges.isEmpty()) return null
        return analysis.copy(
            vocalSections = cord.kasane.music.neural.VocalWindows.mergeSections(
                existing = analysis.vocalSections,
                measured = measured,
                measuredRanges = ranges,
            )
        )
    }

    /**
     * Maps FireRedVAD AED detections from cached-DSP excerpt fast path (resampled to 16 kHz)
     * onto [analysis]'s timeline without discarding unmeasured heuristic sections.
     */
    private suspend fun refineVocalsFromExcerpts(analysis: TrackAnalysis, excerptsPcm: FloatArray): TrackAnalysis? {
        if (neural?.vadState?.value?.enabled != true) return null
        val chunk = sampleRate * 3
        if (excerptsPcm.size < chunk) return null
        val dur = analysis.durationSec
        val offsets: List<Float> = when (excerptsPcm.size / chunk) {
            2 -> listOf((dur * 0.25f - 1.5f).coerceAtLeast(0f), (dur * 0.75f - 1.5f).coerceAtLeast(0f))
            3 -> listOf((dur * 0.25f - 1.5f).coerceAtLeast(0f), (dur * 0.5f - 1.5f).coerceAtLeast(0f), (dur * 0.75f - 1.5f).coerceAtLeast(0f))
            else -> listOf(0f)
        }
        val measured = mutableListOf<VocalSection>()
        val ranges = mutableListOf<Pair<Float, Float>>()
        for ((idx, off) in offsets.withIndex()) {
            val from = idx * chunk
            val to = minOf(from + chunk, excerptsPcm.size)
            if (to - from < 400) continue
            val slice16k = cord.kasane.music.neural.VocalWindows.resampleTo16k(
                excerptsPcm.copyOfRange(from, to),
                inputRate = sampleRate,
            )
            neural.detectVocals(slice16k, offsetSec = off)?.let {
                measured += it
                ranges += off to (off + slice16k.size.toFloat() / cord.kasane.music.neural.VocalWindows.TARGET_RATE)
            }
        }
        if (ranges.isEmpty()) return null
        return analysis.copy(
            vocalSections = cord.kasane.music.neural.VocalWindows.mergeSections(
                existing = analysis.vocalSections,
                measured = measured,
                measuredRanges = ranges,
            )
        )
    }
}
