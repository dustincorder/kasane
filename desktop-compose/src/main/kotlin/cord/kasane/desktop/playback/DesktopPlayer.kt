package cord.kasane.desktop.playback

import cord.kasane.desktop.audio.AudioEngine
import cord.kasane.desktop.library.LocalLibrary
import cord.kasane.music.model.Track
import cord.kasane.desktop.audio.OverlapEngine
import cord.kasane.music.automix.AutomixSettings
import cord.kasane.music.automix.SmartMixQueue
import cord.kasane.music.automix.MixMode
import cord.kasane.music.playback.QueuePolicy
import cord.kasane.music.provider.RadioPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

/** Radio paging for radio contexts; `SharedOnlineCatalog::radioPage` in the app, a fake in tests. */
fun interface RadioSource {
    suspend fun radioPage(videoId: String, continuation: String?): RadioPage
}

enum class RepeatMode { OFF, ALL, ONE }

data class PlayerState(
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val volume: Float = 1f,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val error: String? = null,
    /** A short, self-clearing message, e.g. that another device changed the volume. */
    val notice: String? = null,
    /** Confident leading-silence of the playing file; lyrics shift by this much (music-video intros). */
    val introOffsetMs: Long = 0,
    /** Queue entries Smart Mix picked itself — marked so the UI can show they were auto-added. */
    val autoAddedIds: Set<String> = emptySet(),
    /** The tool executing/executed at the current boundary (UI badge data), null when none. */
    val liveTransition: cord.kasane.music.automix.LiveTransition? = null,
    val transitionTool: String? = null,
    /** Pair compatibility percent for the transition badge ("% Match"), -1 when unknown. */
    val transitionMatchPct: Int = -1,
    /** Active Automix overlap progress (0f..1f), null when not transitioning. */
    val transitionProgress: Float? = null,
    /** Incoming track during an active Automix overlap transition. */
    val transitionNext: Track? = null,
    /** Per-track queue transition explainability (BPM, % Match, tool, autoAdded) for Queue UI. */
    val queueTransitionInfo: Map<String, cord.kasane.music.automix.AutomixTools.QueueTransitionInfo> = emptyMap(),
    /** Radio tuner filter chips (`All`, `Familiar`, `Discover`, ...) for the active radio context. */
    val radioChips: List<cord.kasane.music.provider.RadioChip> = emptyList(),
) {
    val current: Track? get() = queue.getOrNull(index)
    val canNext: Boolean get() = index + 1 < queue.size || (repeat == RepeatMode.ALL && queue.isNotEmpty())
    val canPrevious: Boolean get() = index > 0 || positionSec > 3
}

/** Maps the desktop owner's state to the platform-neutral player contract used by every player surface. */
fun PlayerState.toPlayerUiState(remoteDeviceName: String? = null): cord.kasane.music.presentation.PlayerUiState =
    cord.kasane.music.presentation.PlayerUiState(
        track = current,
        isPlaying = isPlaying,
        isLoading = isLoading,
        positionMs = (positionSec * 1000).toLong(),
        durationMs = (durationSec * 1000).toLong(),
        queue = queue,
        queueIndex = index,
        upcomingOrder = if (index in queue.indices) ((index + 1) until queue.size).toList() else emptyList(),
        autoAddedIndices = queue.indices.filter { queue[it].id in autoAddedIds }.toSet(),
        transitions = queue.indices.mapNotNull { i -> queueTransitionInfo[queue[i].id]?.let { i to it } }.toMap(),
        liveTransition = liveTransition,
        shuffle = shuffle,
        repeat = when (repeat) { RepeatMode.ALL -> cord.kasane.music.presentation.PlayerRepeat.All; RepeatMode.ONE -> cord.kasane.music.presentation.PlayerRepeat.One; RepeatMode.OFF -> cord.kasane.music.presentation.PlayerRepeat.Off },
        canSkipNext = canNext,
        canSkipPrevious = canPrevious,
        error = error,
        notice = notice,
        volume = volume,
        introOffsetMs = introOffsetMs,
        remoteDeviceName = remoteDeviceName,
        radioChips = radioChips,
    )

/**
 * The desktop playback owner: Kasane's queue semantics (shared [QueuePolicy]),
 * YouTube radio for single-track starts, and one URL at a time handed to mpv.
 */
class DesktopPlayer(
    private val scope: CoroutineScope,
    private val engine: AudioEngine,
    private val streams: StreamSource,
    private val radio: RadioSource,
    private val library: LocalLibrary,
    /** Fired when a track actually begins loading, for the write-through offline cache. */
    private val onPlayed: (Track) -> Unit = {},
    /** Fired once per track when the listen crosses the shared count threshold (history + watch report). */
    private val onCountedPlay: (track: Track, stream: PlaybackStream?, positionSec: Double, durationSec: Double) -> Unit = { _, _, _, _ -> },
    /** User-chosen scrobble pump; null keeps the feature inert. */
    private val scrobbler: cord.kasane.music.scrobble.Scrobbler? = null,
    /** Raw listening facts for the intelligence layer (MI-2): PLAY when playback of a track
     *  actually starts, SKIP on a manual jump away before the end, COMPLETION on natural end.
     *  Facts only — replay detection and session grouping are the sink's job. */
    private val listenSink: (cord.kasane.music.profile.ListeningEvent) -> Unit = {},
    /** Present when the engine is the dual-mpv overlap facade — enables true crossfade modes. */
    private val overlap: OverlapEngine? = null,
    /** Shared-automix glue: candidates, selection, transition points. Null keeps every mode inert. */
    private val automix: DesktopAutomix? = null,
    private val skippedIntervals: (String, Double) -> List<cord.kasane.music.playback.SkipInterval> = { _, _ -> emptyList() },
    private val requestSegments: (String) -> Unit = {},
    private val explicitRadio: (suspend (String) -> RadioPage)? = null,
    private val radioTuner: (suspend (videoId: String, playlistId: String, params: String) -> RadioPage)? = null,
    private val preferAudioTracks: () -> Boolean = { false },
    private val resolveRadioAudio: (suspend (List<Track>, String?) -> List<Track>)? = null,
    private val resolveTrackAudio: (suspend (Track) -> Track)? = null,
) {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    /** Artwork refresh changes presentation only; it never reloads the stream or timeline. */
    fun refreshArtwork(overrides: Map<String, String>) {
        fun art(t: Track) = overrides[t.id]?.let { t.copy(thumbnailUri = it) } ?: t
        _state.update { s -> s.copy(queue = s.queue.map(::art), liveTransition = s.liveTransition?.let {
            it.copy(outgoing = art(it.outgoing), incoming = art(it.incoming)) }) }
    }

    /** Queue entries started as a radio context, and the context that may still append to it. */
    private var radioContext: String? = null
    private var radioContinuation: String? = null
    private var radioSeed: Track? = null
    private var lastRadioExplicit: Boolean = false
    private var radioJob: Job? = null
    private var loadJob: Job? = null
    private var unshuffled: List<Track>? = null
    private var refreshedFor: String? = null
    /** The stream that fed the engine for the current track; its tracking URLs report the counted play. */
    private var lastStream: PlaybackStream? = null
    /** Track ids already counted toward history this run — a repeat does not recount. */
    @Volatile private var countedPlay: String? = null
    /** Which path served the current track (verified, ios-hls, guest); for diagnostics. */
    val lastSource: String get() = streams.lastSource
    /** Why the verified path was skipped for the current track, if it was (no URLs or credentials in it). */
    val lastSourceNote: String get() = streams.lastSourceNote

    // ---------------------------------------------------------------
    // Automix stage 2 — true overlap transitions over the dual-mpv facade
    // ---------------------------------------------------------------

    private val mixLock: Any = this
    /** Settings changes must cancel even when a paused engine emits no status ticks. */
    @Volatile var mixSettings: AutomixSettings = AutomixSettings()
        set(value) {
            synchronized(mixLock) {
                if (field == value) return@synchronized
                field = value
                if (value.mode == MixMode.OFF) cancelMix()
            }
        }
    /** Observability for verification: the last transition/pick decision, explainable. */
    @Volatile var lastMixEvent: String = ""
        private set
    @Volatile private var seeking = false
    @Volatile private var seekTarget: Double? = null
    @Volatile private var seekRequestedAt = 0L
    private val autoSkip = cord.kasane.music.playback.AutoSkipGuard()
    private var mixGeneration = 0L
    private var preparedIdentity: String? = null
    private var preparedStream: PlaybackStream? = null
    private var smartSignature: String? = null
    private var prefetchKey: List<String>? = null
    /** No retries before this time after an empty pick: an unreachable radio or an empty library must not be polled every tick. */
    @Volatile private var smartBackoffUntil = 0L
    private var smartAnalyzedKey: Set<String> = emptySet()
    private var smartLastRankMs: Long = 0L
    private var previewBadgeKey: Any? = null
    /** Tracks the radio appended — system entries Smart Mix may re-rank (never user-queued ones). */
    private val radioAdded = mutableSetOf<String>()
    private var mixPlan: cord.kasane.music.automix.AutomixTools.ExecutionPlan? = null
    private var mixSafeGeometry: cord.kasane.music.automix.TransitionPoints? = null
    private var mixPlanFor: Pair<String, String>? = null
    private var plannedOut: cord.kasane.music.analysis.TrackAnalysis? = null
    private var plannedIn: cord.kasane.music.analysis.TrackAnalysis? = null
    private var mixPrimingFor: String? = null
    private var mixPreparedFor: String? = null
    private var mixOverlapStartedFor: String? = null
    private var lastTransitionTool: cord.kasane.music.automix.AutomixTools.TransitionTool? = null
    private var mixPrepJob: Job? = null
    private var mixTriggerJob: Job? = null
    private var smartPickJob: Job? = null
    /** Anti-loop input for the engine: (trackId, artist, timestampMs) of recent starts. */
    private val recentListens = ArrayDeque<Triple<String, String, Long>>()

    /**
     * The transition watcher, fed by engine status ticks. Modes:
     *  - GAPLESS: the next track waits primed+paused on the standby instance; the EOF advance
     *    flips in place — the gap is the IPC round trip, not a stream resolve
     *  - CROSSFADE: time-based points, the user queue's order
     *  - AUTOMIX: rank forthcoming entries using pair/mood quality, then analysis-derived
     *    outro/intro points; honest time-based fallback when analysis is unavailable
     *  - SMART_MIX: AUTOMIX transitions plus engine-driven continuation at the end of a
     *    finite queue; the pick is appended and marked auto-added
     * Manual skips/seeks pass through loadCurrent/seek and cancel cleanly inside the facade.
     */
    private fun maybeMix(s: AudioEngine.Status) { synchronized(mixLock) {
        if (seeking || seekTarget != null) return
        val ov = overlap ?: return
        val mix = automix ?: return
        val settings = mixSettings
        val incoming = _state.value.queue.getOrNull(_state.value.index + 1)
        val progress = ov.transitionProgress ?: if (mixPreparedFor != null) 0f else null
        val outgoing = _state.value.current
        if (progress != null && outgoing != null && incoming != null)
            _state.update { it.copy(liveTransition = cord.kasane.music.automix.LiveTransition(outgoing, incoming, progress)) }
        if (settings.mode == MixMode.OFF) {
            if (mixPreparedFor != null || mixPrimingFor != null) { resetMix(); ov.cancelOverlap() }
            return
        }
        if (s.idle || s.paused || s.durationSec <= 0) return
        val st = _state.value
        val track = st.current ?: return
        if (st.repeat == RepeatMode.ONE) return
        if (settings.mode == MixMode.AUTOMIX || settings.mode == MixMode.SMART_MIX) {
            val ahead = st.queue.asSequence().drop(st.index + 1).take(15)
                .filter { mix.analysisFor(it.id) == null }.take(3).toList()
            val key = listOf(track.id) + ahead.map { it.id }
            if (key != prefetchKey) { prefetchKey = key; mix.prefetchAnalysis(ahead) }
            // Keep BPM / % match / planned transition pills up to date for the next 5 tracks,
            // including already-analyzed user-queued playlist tracks ahead of the system tail.
            val next5 = st.queue.drop(st.index + 1).take(5)
            val analyzedFlags = (listOf(track.id) + next5.map { it.id }).map { mix.analysisFor(it) != null }
            val pKey = listOf(track.id, next5.map { it.id }, analyzedFlags, settings.mode, settings.vibe, settings.crossfadeSec)
            if (pKey != previewBadgeKey && next5.isNotEmpty()) {
                previewBadgeKey = pKey
                val previews = next5.mapIndexed { idx, t ->
                    val prev = if (idx == 0) track else next5[idx - 1]
                    val outA = analysisOfPair(prev.id)
                    val inA = analysisOfPair(t.id)
                    val pairFade = if (settings.mode == MixMode.SMART_MIX) {
                        cord.kasane.music.automix.AutomixEngine.autoFadeSec(outA, inA, prev.durationSeconds)
                    } else settings.crossfadeSec
                    val pts = mix.pointsFor(prev.id, t.id, pairFade)
                    val plan = cord.kasane.music.automix.AutomixTools.planExecution(outA, inA, pts)
                    val pct = cord.kasane.music.automix.AutomixTools.measuredMatchPercent(outA, inA, mix.scorePair(prev, t, settings))
                    t.id to cord.kasane.music.automix.AutomixTools.buildQueueTransitionInfo(
                        outA = outA, inA = inA, plan = plan, matchPercent = pct,
                        autoAdded = t.id in st.autoAddedIds, mode = settings.mode, vibe = settings.vibe, fadeSec = pairFade,
                    )
                }.toMap()
                _state.update { it.copy(queueTransitionInfo = it.queueTransitionInfo + previews) }
            }
        }
        // Automix never reorders the queue; Smart Mix maintains only its own system-generated tail.
        if (settings.mode == MixMode.SMART_MIX && mixPrimingFor == null && mixPreparedFor == null && mixOverlapStartedFor == null) {
            val analyzedNow = (listOf(track.id) + st.queue.asSequence().drop(st.index + 1).take(15).map { it.id })
                .filter { mix.analysisFor(it) != null }.toSet()
            if (smartSignature != null && analyzedNow != smartAnalyzedKey &&
                ((track.id in analyzedNow && track.id !in smartAnalyzedKey) || System.currentTimeMillis() - smartLastRankMs >= 1_500L)
            ) {
                smartSignature = null
            }
            maintainSmartTail(track, settings)
        }
        var next = st.queue.getOrNull(st.index + 1)
        if (next == null && st.repeat == RepeatMode.ALL && st.queue.size > 1) next = st.queue[0]
        if (next == null) {
            if (mixPreparedFor != null || mixPrimingFor != null) { resetMix(); ov.cancelOverlap() }
            if (settings.mode == MixMode.SMART_MIX) triggerSmartPick(track, settings)
            return
        }
        if ((mixPreparedFor != null && mixPreparedFor != next.id) ||
            (mixPrimingFor != null && mixPrimingFor != next.id)) {
            resetMix(); ov.cancelOverlap(); return
        }
        if (settings.mode == MixMode.GAPLESS) {
            if (remaining(s) <= PREP_LEAD_SEC && mixPrimingFor != next.id && mixPreparedFor != next.id)
                primeOverlap(track, next, cord.kasane.music.playback.MusicTimeline.skipTarget(0.0, next.durationSeconds,
                    skippedIntervals(next.id, next.durationSeconds)) ?: 0.0)
            return
        }
        // The transition plan: tool auto-selection + tempo-sync + loudness from the shared
        // AutomixTools core (Sona-wave). Computed once per pair — analyses are stable.
        val measured = settings.mode != MixMode.CROSSFADE
        val outA = if (measured) analysisOfPair(track.id) else null
        val inA = if (measured) analysisOfPair(next.id) else null
        val baseFade = if (settings.mode == MixMode.SMART_MIX) {
            cord.kasane.music.automix.AutomixEngine.autoFadeSec(outA, inA, s.durationSec)
        } else settings.crossfadeSec
        val needReplan = mixPlan == null || mixPlanFor != (track.id to next.id) || plannedOut !== outA || plannedIn !== inA
        val pointsObj = if (!needReplan && mixSafeGeometry != null) {
            mixSafeGeometry!!
        } else {
            val rawPoints = if (!measured) {
                cord.kasane.music.automix.TransitionPoints(
                    outroStartSec = (s.durationSec - baseFade - cord.kasane.music.automix.AutomixEngine.EOF_SAFETY_MARGIN_SEC).coerceAtLeast(0.0),
                    introStartSec = 0.0,
                    fadeSec = baseFade,
                    structureBased = false,
                    reason = "crossfade mode — uniform time geometry",
                )
            } else {
                cord.kasane.music.automix.AutomixEngine.transitionPoints(outA, inA, baseFade, s.durationSec)
            }
            mix.safePoints(rawPoints, track, next, s.durationSec) ?: return
        }
        if (mixSafeGeometry != null && mixSafeGeometry != pointsObj && mixOverlapStartedFor == null) cancelMix()
        mixSafeGeometry = pointsObj
        if (mixOverlapStartedFor != null) return
        if (needReplan) {
            plannedOut = outA
            plannedIn = inA
            mixPlan = cord.kasane.music.automix.AutomixTools.planExecution(outA, inA, pointsObj, previousTool = lastTransitionTool)
            mixPlanFor = track.id to next.id
            // Surface planned transition explainability to the Queue UI right away
            val pct = cord.kasane.music.automix.AutomixTools.measuredMatchPercent(outA, inA, mix.scorePair(track, next, settings))
            val info = cord.kasane.music.automix.AutomixTools.buildQueueTransitionInfo(
                outA = outA,
                inA = inA,
                plan = mixPlan,
                matchPercent = pct,
                autoAdded = next.id in st.autoAddedIds,
                mode = settings.mode,
                vibe = settings.vibe,
                fadeSec = baseFade,
            )
            _state.update { it.copy(queueTransitionInfo = it.queueTransitionInfo + (next.id to info)) }
        }
        val plan = mixPlan!!
        val fadeSec = plan.effectiveFadeSec.takeIf { it > 0.0 } ?: baseFade
        if (s.durationSec < fadeSec + 6.0 && plan.tool == cord.kasane.music.automix.AutomixTools.TransitionTool.CROSSFADE) return // too short to mix meaningfully — plain cut
        val points = pointsObj
        val outroStart = points.outroStartSec.takeIf { it > 0.25 }
            ?: (s.durationSec - fadeSec - cord.kasane.music.automix.AutomixEngine.EOF_SAFETY_MARGIN_SEC).coerceAtLeast(0.0)
        val introStart = points.introStartSec
        if (mixPrimingFor != next.id && mixPreparedFor != next.id && s.positionSec >= (outroStart - PREP_LEAD_SEC).coerceAtLeast(0.0))
            primeOverlap(track, next, introStart)
        if (mixPreparedFor == next.id && mixOverlapStartedFor != next.id) {
            if (s.positionSec >= outroStart - 0.03) {
                fireOverlapNow(track, next, plan, fadeSec, points)
            } else if (s.positionSec >= outroStart - 0.40 && mixTriggerJob?.isActive != true) {
                val waitMs = ((outroStart - s.positionSec - 0.025) * 1000.0).toLong().coerceAtLeast(1L)
                val gen = mixGeneration
                mixTriggerJob = scope.launch {
                    kotlinx.coroutines.delay(waitMs)
                    if (gen != mixGeneration) return@launch
                    fireOverlapNow(track, next, plan, fadeSec, points)
                }
            }
        }
    }

    }

    private fun fireOverlapNow(
        track: Track,
        next: Track,
        plan: cord.kasane.music.automix.AutomixTools.ExecutionPlan,
        fadeSec: Double,
        points: cord.kasane.music.automix.TransitionPoints?,
    ) = synchronized(mixLock) {
        val ov = overlap ?: return@synchronized
        val mix = automix ?: return@synchronized
        val settings = mixSettings
        val st = _state.value
        val s = engine.status.value
        if (seeking || seekTarget != null || st.current?.id != track.id || s.paused || s.idle || s.durationSec <= 0) return@synchronized
        if (mixPreparedFor != next.id || mixOverlapStartedFor == next.id) return@synchronized
        val ready = ov.standbyStatus() ?: return@synchronized
        if (ready.idle || ready.buffering || ready.durationSec <= 0) return@synchronized
        val remainingFade = minOf(fadeSec, s.durationSec - s.positionSec - .1,
            (ready.durationSec - ready.positionSec) / plan.incomingSpeed - .1)
        if (remainingFade < .1) return@synchronized
        mixOverlapStartedFor = next.id
        lastTransitionTool = plan.tool
        // DSP execution of the shared plan — smooth asendcmd sweeps, bidirectional tempo-sync, and beat phase lock.
        if (plan.outgoingSpeed != 1.0f) ov.applyOutgoingTempoSync(plan.outgoingSpeed.toDouble())
        if (plan.incomingSpeed != 1.0f) ov.applyTempoSync(plan.incomingSpeed.toDouble())
        if (plan.incomingGain != 1.0f) ov.applyIncomingGain(20.0 * kotlin.math.log10(plan.incomingGain.toDouble()))
        val incomingPts = points?.introStartSec?.takeIf { ready.positionSec < 0.05 && it > 0.05 } ?: ready.positionSec
        ov.applyTransitionEq(plan.tool, plan.vocalDucking, remainingFade, plan.handoffFraction, s.positionSec, incomingPts, energyLift = plan.energyLift)
        plan.echo?.let { ov.applyEchoOut(it.delayMs, it.feedback.toDouble()) }
        val beatPeriodSec = analysisOfPair(track.id)?.let { a ->
            (a.localBpm(s.positionSec.toFloat()) ?: a.bpm)?.takeIf { it > 0f }?.let { bpm -> 60.0 / (bpm * plan.outgoingSpeed) }
        } ?: 0.0
        ov.beginOverlap(remainingFade, plan.tool, plan.handoffFraction, outroStartSec = s.positionSec, introStartSec = incomingPts, beatPeriodSec = beatPeriodSec)
        val pct = cord.kasane.music.automix.AutomixTools.measuredMatchPercent(analysisOfPair(track.id), analysisOfPair(next.id), mix.scorePair(track, next, settings)) ?: -1
        _state.update { it.copy(transitionTool = plan.tool.name, transitionMatchPct = pct, transitionProgress = 0f, transitionNext = next) }
        val outroS = points?.outroStartSec ?: s.positionSec
        lastMixEvent = "overlap ${track.id}->${next.id} tool=${plan.tool} fade=${"%.2f".format(remainingFade)}s outro=${"%.1f".format(outroS)}s structure=${points?.structureBased == true} match=$pct% why=[${plan.reason}] gap=${"%.3f".format(plan.tempoGapRel)} vocal=${"%.2f".format(plan.vocalConflict)}"
        cord.kasane.music.diagnostics.DiagLog.i("Automix", lastMixEvent)
    }

    private fun nextQueuedId(s: PlayerState): String? = s.queue.getOrNull(s.index + 1)?.id
        ?: s.queue.firstOrNull()?.id?.takeIf { s.repeat == RepeatMode.ALL && s.queue.size > 1 }

    private fun remaining(s: AudioEngine.Status) = s.durationSec - s.positionSec

    /** Analysis-cache passthrough for plan computation — the glue owns the cache access. */
    private fun analysisOfPair(trackId: String): cord.kasane.music.analysis.TrackAnalysis? =
        automix?.analysisFor(trackId)

    /** Resolve-and-prime the incoming track on the standby instance; staleness-checked. */
    private fun primeOverlap(current: Track, next: Track, introStartSec: Double) {
        if (seeking || seekTarget != null) return
        val ov = overlap ?: return
        mixPrepJob?.cancel()
        // `mixPreparedFor` is set ONLY after the standby instance is actually loaded — the
        // overlap gate keys off it, and priming-in-flight must never satisfy it (race: the
        // mix point arriving mid-resolve would fire beginOverlap against a null standby).
        mixPrimingFor = next.id
        val generation = mixGeneration
        mixPrepJob = scope.launch {
            val stream = try { streams.resolve(next.id, false) } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (mixPrimingFor == next.id) mixPrimingFor = null
                lastMixEvent = "prepare-failed ${next.id}: ${e.message}"
                return@launch
            }
            synchronized(mixLock) {
                val st = _state.value
                val stillNext = st.queue.getOrNull(st.index + 1)?.id == next.id ||
                    (st.repeat == RepeatMode.ALL && st.index + 1 == st.queue.size && st.queue.firstOrNull()?.id == next.id)
                if (generation != mixGeneration || st.current?.id != current.id || !stillNext || mixPrimingFor != next.id ||
                    st.repeat == RepeatMode.ONE || mixSettings.mode == MixMode.OFF || seeking || seekTarget != null) {
                    if (generation == mixGeneration && mixPrimingFor == next.id) mixPrimingFor = null
                    return@launch
                }
                val identity = "$generation:${next.id}"
                preparedIdentity = identity; preparedStream = stream
                ov.prepareOverlap(stream.url, stream.userAgent, introStartSec, identity)
                mixPreparedFor = next.id
                lastMixEvent = "prepared ${next.id} intro=${"%.1f".format(introStartSec)}s"
            }
        }
    }

    /**
     * Smart Mix (docs/PRODUCT_SPEC.md, `SmartMixQueue`): when the current track, the mood or the mixing settings change, the head
     * of the system region of the upcoming queue becomes the best chain of picks and the rest keeps its order behind it. The
     * current track and everything the listener queued stay untouched.
     */
    internal fun onMoodChanged() = synchronized(mixLock) {
        val current = _state.value.current ?: return@synchronized
        if (mixSettings.mode != MixMode.SMART_MIX || mixOverlapStartedFor != null) return@synchronized
        smartPickJob?.cancel()
        smartBackoffUntil = 0L
        smartSignature = null
        smartAnalyzedKey = emptySet()
        maintainSmartTail(current, mixSettings)
    }

    private fun maintainSmartTail(current: Track, settings: AutomixSettings) {
        val mix = automix ?: return
        if (smartPickJob?.isActive == true || System.currentTimeMillis() < smartBackoffUntil) return
        val trigger = SmartMixQueue.trigger(current.id, mix.signature(settings))
        if (trigger == smartSignature) return
        val st = _state.value
        val upcoming = st.queue.drop(st.index + 1)
        val systemIds = st.autoAddedIds + synchronized(radioAdded) { radioAdded.toSet() }
        val slots = upcoming.map { SmartMixQueue.Slot(it.id, it.id in systemIds) }
        smartSignature = trigger
        smartAnalyzedKey = (listOf(current.id) + upcoming.take(15).map { it.id }).filter { mix.analysisFor(it) != null }.toSet()
        smartLastRankMs = System.currentTimeMillis()
        smartPickJob = scope.launch {
            val recent = synchronized(recentListens) { recentListens.toList() }
            val userIds = slots.filter { !it.system }.map { it.id }.toSet()
            val exclude = setOf(current.id) + userIds
            val picks = runCatching { mix.rankTail(current, settings, recent, exclude, SmartMixQueue.LOOKAHEAD,
                queuedSystem = upcoming.filter { it.id in systemIds },
                prefetchCandidates = userIds.size < SmartMixQueue.LOOKAHEAD) }.getOrDefault(emptyList())
            if (!isActive || trigger != SmartMixQueue.trigger(current.id, mix.signature(mixSettings))) return@launch
            if (picks.isEmpty()) { smartBackoffUntil = System.currentTimeMillis() + 30_000; smartSignature = null; lastMixEvent = "smarttail:none"; return@launch }
            val now = _state.value
            if (now.current?.id != current.id || now.queue.drop(now.index + 1).map { it.id } != upcoming.map { it.id }) { smartSignature = null; return@launch }
            val merged = SmartMixQueue.merge(slots, picks.map { it.first.id })
            val byId = (upcoming + picks.map { it.first }).associateBy { it.id }
            val newUpcoming = merged.mapNotNull { byId[it.id] }
            val badges = picks.mapIndexed { idx, (track, scored) ->
                val prev = if (idx == 0) current else picks[idx - 1].first
                val outA = analysisOfPair(prev.id); val inA = analysisOfPair(track.id)
                val pairFade = cord.kasane.music.automix.AutomixEngine.autoFadeSec(outA, inA, prev.durationSeconds)
                val pts = mix.pointsFor(prev.id, track.id, pairFade)
                val plan = cord.kasane.music.automix.AutomixTools.planExecution(outA, inA, pts)
                track.id to cord.kasane.music.automix.AutomixTools.buildQueueTransitionInfo(outA = outA, inA = inA, plan = plan,
                    matchPercent = cord.kasane.music.automix.AutomixTools.measuredMatchPercent(outA, inA, scored.score), autoAdded = true,
                    mode = settings.mode, vibe = settings.vibe, fadeSec = pairFade)
            }.toMap()
            val head = merged.filter { it.system }.take(SmartMixQueue.LOOKAHEAD).map { it.id }.toSet()
            synchronized(radioAdded) { radioAdded.retainAll(newUpcoming.map { it.id }.toSet()) }
            _state.update {
                if (it.current?.id != current.id) it else it.copy(
                    queue = it.queue.take(it.index + 1) + newUpcoming,
                    autoAddedIds = (it.autoAddedIds.filter { id -> newUpcoming.any { t -> t.id == id } } + picks.map { p -> p.first.id }.filter { id -> id in head }).toSet(),
                    queueTransitionInfo = it.queueTransitionInfo + badges)
            }
            lastMixEvent = "smarttail head=${picks.size} of ${newUpcoming.size} upcoming | ${mix.lastPickLog}"
        }
    }

    /** End of a finite queue in SMART_MIX: the engine picks, the pick is appended and marked. */
    private fun triggerSmartPick(current: Track, settings: AutomixSettings) {
        val mix = automix ?: return
        if (smartPickJob?.isActive == true) return
        smartPickJob = scope.launch {
            val exclude = setOf(current.id)
            val recent = synchronized(recentListens) { recentListens.toList() }
            val picked = runCatching { mix.pickNext(current, settings, recent, exclude) }.getOrNull()
            if (picked == null) { lastMixEvent = "smartpick:none"; return@launch }
            val st = _state.value
            if (st.current?.id != current.id || st.index + 1 < st.queue.size) return@launch
            val outA = analysisOfPair(current.id)
            val inA = analysisOfPair(picked.first.id)
            val pairFade = cord.kasane.music.automix.AutomixEngine.autoFadeSec(outA, inA, current.durationSeconds)
            val pts = mix.pointsFor(current.id, picked.first.id, pairFade)
            val plan = cord.kasane.music.automix.AutomixTools.planExecution(outA, inA, pts)
            val pct = cord.kasane.music.automix.AutomixTools.measuredMatchPercent(outA, inA, picked.second.score)
            val badge = cord.kasane.music.automix.AutomixTools.buildQueueTransitionInfo(
                outA = outA,
                inA = inA,
                plan = plan,
                matchPercent = pct,
                autoAdded = true,
                mode = settings.mode,
                vibe = settings.vibe,
                fadeSec = pairFade,
            )
            _state.update {
                it.copy(
                    queue = it.queue + picked.first,
                    autoAddedIds = it.autoAddedIds + picked.first.id,
                    queueTransitionInfo = it.queueTransitionInfo + (picked.first.id to badge),
                )
            }
            lastMixEvent = "smartpick ${picked.first.id} | ${mix.lastPickLog}"
        }
    }

    private companion object {
        /** Seconds before the mix point when the incoming stream must already wait primed —
         *  a resolve can take seconds and must never be on the transition's critical path. */
        const val PREP_LEAD_SEC = 6.0
        const val VOLUME_RAMP_THRESHOLD = 0.20f
        const val VOLUME_RAMP_MS = 200L
        const val VOLUME_RAMP_STEPS = 10
    }

    init {
        scope.launch {
            _state.map { s -> Triple(s.current?.id, nextQueuedId(s), s.repeat) }
                .distinctUntilChanged().collect {
                    synchronized(mixLock) {
                        val current = _state.value
                        val next = nextQueuedId(current)
                        val planned = mixPlanFor
                        if (current.repeat == RepeatMode.ONE ||
                            (planned != null && planned != (current.current?.id to next)) ||
                            (mixPreparedFor != null && mixPreparedFor != next) ||
                            (mixPrimingFor != null && mixPrimingFor != next)) cancelMix()
                    }
                }
        }
        scope.launch {
            engine.status.collect { s ->
                val target = seekTarget
                if (seeking) return@collect
                if (target != null) {
                    // mpv seek is asynchronous: ignore old-position ticks until acknowledgment.
                    if (kotlin.math.abs(s.positionSec - target) > 0.35 &&
                        System.nanoTime() - seekRequestedAt < 2_000_000_000L) return@collect
                    seekTarget = null
                }
                val liveProgress = overlap?.transitionProgress
                val liveNext = if (liveProgress != null) {
                    val targetId = synchronized(mixLock) { mixOverlapStartedFor }
                    _state.value.queue.firstOrNull { it.id == targetId }
                } else null
                _state.update { it.copy(
                    // An idle engine reports positionSec=0: keep the player's own — it may be
                    // a restored position waiting for the user to press play. While a new track
                    // is loading, the dying stream's status is stale — keep our position too.
                    positionSec = if (s.idle || it.isLoading) it.positionSec else s.positionSec,
                    durationSec = if (s.durationSec > 0) s.durationSec else it.durationSec,
                    isPlaying = !s.paused && !s.idle, isLoading = it.isLoading && s.idle || s.buffering,
                    volume = (s.volume / 100.0).toFloat(), introOffsetMs = s.introSilenceMs,
                    transitionProgress = liveProgress,
                    transitionNext = liveNext)
                }
                if (crossfadeSec > 0 && mixSettings.mode == MixMode.OFF && !s.idle && s.durationSec > 0 && !s.paused) {
                    val remaining = s.durationSec - s.positionSec
                    val edge = minOf(s.positionSec, remaining)
                    val factor = (edge / crossfadeSec).coerceIn(0.0, 1.0)
                    // NOT `_state.value.volume` as the base: that mirrors the engine level the fade
                    // itself just scaled — feeding it back collapses the volume to zero within seconds.
                    // No `factor < 1` gate either: at factor 1 the target IS the user volume, which
                    // is what restores full level after the fade instead of sticking at ~96%.
                    val scaled = (userVolumeLevel * 100 * factor).toInt()
                    if (kotlin.math.abs(scaled - s.volume) > 2) engine.setVolume(scaled.toDouble())
                }
                if (!s.idle && !s.buffering) _state.update { it.copy(isLoading = false) }
                val current = _state.value.current
                if (current != null) {
                    requestSegments(current.id)
                    _state.value.queue.getOrNull(_state.value.index + 1)?.let { requestSegments(it.id) }
                    val skipTo = if (overlap?.transitionProgress == null) {
                        synchronized(mixLock) {
                            autoSkip.target(current.id, s.positionSec, s.durationSec, skippedIntervals(current.id, s.durationSec))
                        }
                    } else null
                    if (skipTo != null && !s.paused && !s.idle && !s.buffering) {
                        seekInternal(skipTo.coerceAtMost((s.durationSec - 0.01).coerceAtLeast(0.0)))
                        return@collect
                    }
                }
                maybeMix(s)
                if (!s.paused && !s.idle) scrobbler?.playbackProgress(s.positionSec, s.durationSec)
                // A listen counts once the position crosses the shared threshold — never on load or a skip.
                val track = _state.value.current
                if (track != null && !s.idle && !s.paused && track.id != countedPlay &&
                    cord.kasane.music.playback.PlayThreshold.counts(s.positionSec, track.durationSeconds)) {
                    countedPlay = track.id
                    library.recordPlayed(track)
                    onCountedPlay(track, lastStream, s.positionSec, s.durationSec.takeIf { it > 0 } ?: track.durationSeconds)
                }
            }
        }
        scope.launch {
            engine.events.collect { event ->
                when (event) {
                    AudioEngine.Event.Ended -> onEnded()
                    is AudioEngine.Event.TransitionComplete -> completeMix(event.identity)
                    is AudioEngine.Event.Failed -> onFailed(event.reason)
                }
            }
        }
    }

    /** A track from search/home: a new context of its own, followed by its radio. */
    @Synchronized
    fun playTrack(track: Track) {
        cancelScheduledMix()
        val current = _state.value.current
        if (!QueuePolicy.startsNewContext(current?.id, track.id, forcedRadio = false)) { if (!_state.value.isPlaying) toggle(); return }
        startRadioInternal(track, explicit = false)
    }

    @Synchronized
    fun startRadio(track: Track) = startRadioInternal(track, explicit = true)

    private fun startRadioInternal(track: Track, explicit: Boolean) {
        cancelScheduledMix()
        val s = _state.value
        unshuffled = null
        if (QueuePolicy.anchoredRadio(s.queue, s.index, track.id) != null) {
            // Radio on the playing track: it keeps playing at its position, the feed replaces the tail.
            _state.update { it.copy(queue = it.queue.take(it.index + 1), shuffle = false, error = null, radioChips = emptyList()) }
        } else {
            val start = QueuePolicy.newContext(track)
            setQueue(start.items, start.startIndex, shuffle = false)
            _state.update { it.copy(radioChips = emptyList()) }
        }
        val activeSeed = _state.value.current ?: track
        val context = UUID.randomUUID().toString()
        radioContext = context
        radioSeed = activeSeed
        lastRadioExplicit = explicit
        radioContinuation = null
        // A mix entry in history, relaunchable later like on Android.
        library.recordPlayed(activeSeed, kind = "mix")
        loadRadio(context, activeSeed.id, null, explicit = explicit)
    }

    /** A fresh shuffle has no played prefix. Preserve the original for unshuffle. */
    fun playCollection(tracks: List<Track>, startIndex: Int = 0, shuffle: Boolean = false) {
        val start = QueuePolicy.collectionStart(tracks, shuffle) { (0 until it).random() } ?: return
        radioContext = null
        radioSeed = null
        unshuffled = null
        synchronized(radioAdded) { radioAdded.clear() }
        smartSignature = null
        smartAnalyzedKey = emptySet()
        _state.update { it.copy(radioChips = emptyList()) }
        if (shuffle) {
            unshuffled = start.items
            setQueue(start.items.shuffled(), 0, shuffle = true)
        } else setQueue(start.items, startIndex.coerceIn(0, start.items.lastIndex), shuffle = false)
    }

    @Synchronized
    private fun setQueue(items: List<Track>, index: Int, shuffle: Boolean) {
        cancelScheduledMix()
        _state.update { it.copy(queue = items, index = index, shuffle = shuffle, error = null, autoAddedIds = emptySet()) }
        loadCurrent(0.0, play = true)
    }

    private fun loadRadio(context: String, videoId: String, continuation: String?, explicit: Boolean = false) {
        radioJob?.cancel()
        radioJob = scope.launch {
            val page = try {
                if (continuation == null && explicit && explicitRadio != null) explicitRadio.invoke(videoId)
                else radio.radioPage(videoId, continuation)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
            if (!QueuePolicy.acceptRadioPage(context, setOf(radioContext))) return@launch
            val tracks = if (preferAudioTracks() && resolveRadioAudio != null) {
                try { resolveRadioAudio.invoke(page.tracks, videoId) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { page.tracks }
            } else page.tracks
            if (!QueuePolicy.acceptRadioPage(context, setOf(radioContext))) return@launch
            radioContinuation = page.continuation
            _state.update { s ->
                val queue = QueuePolicy.enrichFromRadio(s.queue, tracks)
                radioSeed = radioSeed?.let { seed -> queue.firstOrNull { it.id == seed.id } ?: seed }
                val additions = QueuePolicy.radioAppend(queue.map { it.id }.toSet(),
                    QueuePolicy.dropSeedAliases(tracks, radioSeed), QueuePolicy.LIMIT - queue.size)
                synchronized(radioAdded) { additions.forEach { radioAdded += it.id } }
                s.copy(
                    queue = queue + additions,
                    autoAddedIds = s.autoAddedIds + additions.map { it.id },
                    radioChips = if (continuation == null && page.chips.isNotEmpty()) page.chips else s.radioChips,
                )
            }
            val queue = _state.value
            if (radioContext == context && mixSettings.mode in setOf(MixMode.AUTOMIX, MixMode.SMART_MIX)) {
                automix?.prefetchAnalysis(queue.queue.drop(queue.index + 1).take(3))
            }
        }
    }

    /** Switches the active radio tuner filter (`All`, `Familiar`, `Discover`, ...), replacing only future radio entries. */
    @Synchronized
    fun selectRadioChip(chip: cord.kasane.music.provider.RadioChip) {
        val context = radioContext ?: return
        val seed = radioSeed ?: _state.value.current ?: return
        val tuner = radioTuner ?: return
        cancelScheduledMix()
        radioJob?.cancel()
        _state.update { s ->
            s.copy(radioChips = s.radioChips.map { c ->
                c.copy(selected = c.playlistId == chip.playlistId && c.params == chip.params)
            })
        }
        radioJob = scope.launch {
            val page = try {
                tuner(seed.id, chip.playlistId, chip.params)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
            if (!QueuePolicy.acceptRadioPage(context, setOf(radioContext))) return@launch
            val tracks = if (preferAudioTracks() && resolveRadioAudio != null) {
                try { resolveRadioAudio.invoke(page.tracks, seed.id) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { page.tracks }
            } else page.tracks
            if (!QueuePolicy.acceptRadioPage(context, setOf(radioContext))) return@launch
            radioContinuation = page.continuation
            smartSignature = null
            smartAnalyzedKey = emptySet()
            _state.update { s ->
                val prefix = if (s.index in s.queue.indices) s.queue.take(s.index + 1) else emptyList()
                val systemIds = s.autoAddedIds + synchronized(radioAdded) { radioAdded.toSet() }
                val userUpcoming = if (s.index in s.queue.indices) s.queue.drop(s.index + 1).filter { it.id !in systemIds } else emptyList()
                val kept = QueuePolicy.enrichFromRadio(prefix + userUpcoming, tracks)
                val additions = QueuePolicy.radioAppend(
                    kept.map { it.id }.toSet(),
                    QueuePolicy.dropSeedAliases(tracks, seed),
                    QueuePolicy.LIMIT - kept.size,
                )
                synchronized(radioAdded) {
                    radioAdded.clear()
                    additions.forEach { radioAdded += it.id }
                }
                val chips = if (page.chips.isNotEmpty()) {
                    val hasSelected = page.chips.any { it.selected }
                    if (hasSelected) page.chips else page.chips.map { c ->
                        c.copy(selected = c.playlistId == chip.playlistId && c.params == chip.params)
                    }
                } else s.radioChips
                s.copy(
                    queue = kept + additions,
                    autoAddedIds = (s.autoAddedIds.filter { id -> prefix.any { it.id == id } } + additions.map { it.id }).toSet(),
                    radioChips = chips,
                )
            }
        }
    }

    private fun maybeExtendRadio() {
        val s = _state.value
        val context = radioContext ?: return
        val seed = radioSeed ?: return
        if (s.queue.size - s.index <= 3 && radioJob?.isActive != true && radioContinuation != null) {
            loadRadio(context, seed.id, radioContinuation)
        }
    }

    private fun loadCurrent(startSec: Double, play: Boolean, forceRefresh: Boolean = false) {
        val track = _state.value.current ?: return
        loadJob?.cancel()
        seekTarget = null
        synchronized(mixLock) { autoSkip.reset(track.id) }
        // Explicit load starts a new run. Automatic handoff bypasses this path entirely.
        cancelMix()
        _state.update { it.copy(isLoading = true, error = null, positionSec = startSec, durationSec = track.durationSeconds) }
        // Cut the outgoing stream BEFORE resolving the new one: the resolve can take seconds
        // (verified path, dead keep-alive) and the UI already names the new track — silence is
        // better than the old song playing on. Every no-op case (ended/failed/idle) is harmless.
        runCatching { engine.stop() }
        loadJob = scope.launch {
            var activeTrack = track
            try {
                if (!forceRefresh && !track.isLocal && preferAudioTracks() &&
                    resolveTrackAudio != null && cord.kasane.music.provider.RadioAudioMatcher.isVideoTrack(track)
                ) {
                    val swapped = try {
                        resolveTrackAudio.invoke(track)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        track
                    }
                    if (swapped.id != track.id) {
                        val st = _state.value
                        val idx = st.index
                        if (st.queue.getOrNull(idx)?.id != track.id) return@launch
                        val updatedQueue = st.queue.toMutableList().apply { this[idx] = swapped }
                        _state.update { it.copy(queue = updatedQueue, durationSec = swapped.durationSeconds) }
                        synchronized(mixLock) { autoSkip.reset(swapped.id) }
                        if (radioSeed?.id == track.id) {
                            radioSeed = swapped
                            radioContext?.let { ctx -> loadRadio(ctx, swapped.id, null, explicit = lastRadioExplicit) }
                        }
                        activeTrack = swapped
                    }
                }
                val stream = streams.resolve(activeTrack.id, forceRefresh)
                if (_state.value.current?.id != activeTrack.id) return@launch
                lastStream = stream
                if (!forceRefresh) countedPlay = null
                engine.load(stream.url, stream.userAgent, startSec, play)
                if (streams.lastSource != "verified" && streams.lastSource != "offline") {
                    val why = streams.lastSourceNote.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    notify("Verified playback unavailable$why — playing the ${streams.lastSource} stream instead.")
                }
                recordStarted(activeTrack)
            } catch (e: CancellationException) { throw e
            } catch (e: IOException) {
                // The state already names the new track; without a stop, mpv keeps streaming the
                // previous one to its end (and under repeat-one the stale end-of-file then reloads
                // the new track — "the old song plays out, the pick starts only after").
                runCatching { engine.stop() }
                cord.kasane.music.diagnostics.PlaybackErrorReporter.report(
                    cord.kasane.music.diagnostics.PlaybackErrorReporter.Stage.RESOLVE,
                    activeTrack.id, e.message ?: "stream resolution failed")
                _state.update { it.copy(isLoading = false, isPlaying = false, error = e.message ?: "This track could not be played.") }
            }
        }
    }

    private fun recordStarted(track: Track) {
        onPlayed(track)
        runCatching {
            listenSink(cord.kasane.music.profile.ListeningEvent(
                type = cord.kasane.music.profile.ListenEventType.PLAY,
                trackId = track.id, artist = track.artist,
                positionMs = 0, durationMs = (track.durationSeconds * 1000).toLong(),
                source = cord.kasane.music.profile.ListenSource.OTHER,
                timestampMs = System.currentTimeMillis()))
        }
        scrobbler?.trackStarted(cord.kasane.music.scrobble.ScrobbleTrack.of(track))
        synchronized(recentListens) {
            recentListens.addLast(Triple(track.id, track.artist, System.currentTimeMillis()))
            while (recentListens.size > 50) recentListens.removeFirst()
        }
        maybeExtendRadio()
    }

    private fun recordCompletion(track: Track) {
        scrobbler?.trackStopped()
        runCatching {
            val durationMs = (track.durationSeconds * 1000).toLong()
            listenSink(cord.kasane.music.profile.ListeningEvent(
                type = cord.kasane.music.profile.ListenEventType.COMPLETION,
                trackId = track.id, artist = track.artist,
                positionMs = durationMs, durationMs = durationMs,
                source = cord.kasane.music.profile.ListenSource.OTHER,
                timestampMs = System.currentTimeMillis()))
        }
    }

    private fun resetMix() = synchronized(mixLock) {
        mixGeneration++
        mixPrimingFor = null; mixPreparedFor = null; mixOverlapStartedFor = null
        mixPrepJob?.cancel(); mixTriggerJob?.cancel(); mixTriggerJob = null; mixPlan = null; mixPlanFor = null; mixSafeGeometry = null
        preparedIdentity = null; preparedStream = null
        _state.update { it.copy(liveTransition = null) }
    }

    private fun cancelMix() = synchronized(mixLock) {
        val pending = preparedIdentity
        val committed = overlap?.cancelOverlap()
        // Cancellation racing a committed handoff must first adopt the audible deck.
        if (pending != null && committed == pending) completeMix(pending)
        resetMix()
        _state.update { it.copy(transitionProgress = null, transitionNext = null) }
    }

    private fun cancelScheduledMix() {
        if (mixPlan != null || mixPrimingFor != null || mixPreparedFor != null) cancelMix()
    }

    private fun completeMix(identity: String) { synchronized(mixLock) {
        if (identity != preparedIdentity) return // stale run after seek/skip/queue mutation
        val st = _state.value
        val target = mixPreparedFor ?: return
        val nextIndex = if (st.queue.getOrNull(st.index + 1)?.id == target) st.index + 1
            else if (st.repeat == RepeatMode.ALL && st.queue.firstOrNull()?.id == target) 0 else return
        val stream = preparedStream
        st.current?.let(::recordCompletion)
        resetMix()
        synchronized(mixLock) { autoSkip.reset(target) }
        lastStream = stream
        countedPlay = null
        val status = engine.status.value
        _state.update { it.copy(index = nextIndex, positionSec = status.positionSec,
            durationSec = status.durationSec, isLoading = status.buffering, error = null,
            transitionProgress = null, transitionNext = null) }
        _state.value.current?.let(::recordStarted)
    }

    }

    private fun onEnded() {
        _state.value.current?.let(::recordCompletion)
        val s = _state.value
        val id = s.current?.id
        if (id != null && streams.consumeCutOff(id)) {
            val why = lastSourceNote.takeIf { it.isNotBlank() }?.let { " Verified playback was unavailable ($it)." }.orEmpty()
            cord.kasane.music.diagnostics.PlaybackErrorReporter.report(
                cord.kasane.music.diagnostics.PlaybackErrorReporter.Stage.CUT_OFF,
                id, "guest stream cut off$why")
            _state.update { it.copy(isPlaying = false, isLoading = false, error = "YouTube stopped this guest stream after its first part.$why") }
            return
        }
        when {
            s.repeat == RepeatMode.ONE -> loadCurrent(0.0, play = true)
            s.index + 1 < s.queue.size -> moveTo(s.index + 1)
            s.repeat == RepeatMode.ALL && s.queue.isNotEmpty() -> moveTo(0)
            else -> _state.update { it.copy(isPlaying = false) }
        }
    }

    /** A signed URL can expire mid-session; reload it once at the same position, then report. */
    private fun onFailed(reason: String) {
        val s = _state.value
        val id = s.current?.id ?: return
        if (refreshedFor != id) {
            refreshedFor = id
            loadCurrent(s.positionSec, play = true, forceRefresh = true)
        } else {
            cord.kasane.music.diagnostics.PlaybackErrorReporter.report(
                cord.kasane.music.diagnostics.PlaybackErrorReporter.Stage.STREAM,
                id, reason)
            _state.update { it.copy(isLoading = false, isPlaying = false, error = "Playback failed: $reason") }
        }
    }

    @Synchronized
    private fun moveTo(index: Int, play: Boolean = true) {
        cancelScheduledMix()
        _state.update { it.copy(index = index) }
        refreshedFor = null
        loadCurrent(0.0, play)
    }

    fun toggle() {
        val s = _state.value
        if (s.current == null) return
        if (s.error != null || (!s.isPlaying && engine.status.value.idle)) loadCurrent(s.positionSec, play = true)
        else engine.setPaused(s.isPlaying)
    }

    fun pause() { if (_state.value.isPlaying) engine.setPaused(true) }

    fun play() {
        val s = _state.value
        if (s.current == null) return
        if (s.error != null || (!s.isPlaying && engine.status.value.idle)) loadCurrent(s.positionSec, play = true)
        else if (!s.isPlaying) engine.setPaused(false)
    }

    @Volatile var playbackSpeed: Double = 1.0
        private set

    fun setPlaybackSpeed(speed: Double) {
        val clamped = speed.coerceIn(0.5, 1.5)
        playbackSpeed = clamped
        engine.setProperty("speed", clamped)
    }

    @Synchronized
    fun next() {
        cancelScheduledMix()
        val s = _state.value
        // A manual jump away before the shared fraction counts as a skip for the offline
        // recommender; letting the track end naturally never does.
        val current = s.current
        if (current != null && s.durationSec > 0 && s.positionSec < s.durationSec * 0.5 && s.isPlaying) {
            library.recordSkip(current)
        }
        if (current != null && s.durationSec > 0 && s.positionSec < s.durationSec - 1.0 && s.isPlaying) {
            // Any manual jump away before the natural end is a skip fact for the profile —
            // early vs late classification is derived inside the shared model.
            runCatching {
                listenSink(cord.kasane.music.profile.ListeningEvent(
                    type = cord.kasane.music.profile.ListenEventType.SKIP,
                    trackId = current.id, artist = current.artist,
                    positionMs = (s.positionSec * 1000).toLong(), durationMs = (s.durationSec * 1000).toLong(),
                    source = cord.kasane.music.profile.ListenSource.OTHER,
                    timestampMs = System.currentTimeMillis()))
            }
        }
        if (s.index + 1 < s.queue.size) moveTo(s.index + 1)
        else if (s.repeat == RepeatMode.ALL && s.queue.isNotEmpty()) moveTo(0)
    }

    @Synchronized
    fun previous() {
        cancelScheduledMix()
        val s = _state.value
        if (s.positionSec > 3 || s.index <= 0) seek(0.0) else moveTo(s.index - 1)
    }

    // Position samples cannot distinguish a short seek from normal playback.
    private val _seeks = MutableSharedFlow<Double>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal val seeks = _seeks.asSharedFlow()

    fun seek(sec: Double) {
        synchronized(mixLock) { autoSkip.onUserSeek(sec.coerceAtLeast(0.0)) }
        seekInternal(sec)
    }

    private fun seekInternal(sec: Double) {
        val target = sec.coerceAtLeast(0.0)
        seeking = true
        seekTarget = target
        seekRequestedAt = System.nanoTime()
        try {
            synchronized(mixLock) {
                cancelMix()
                engine.seek(target)
                _state.update { it.copy(positionSec = target) }
                _seeks.tryEmit(target)
            }
        } finally { seeking = false }
    }

    /** Groundwork crossfade (spec §6): seconds of fade-out/fade-in around a track change, 0 = off.
     *  mpv plays one file per instance — true overlapping crossfade is impossible without a second
     *  decoder; this is the honest fade-out→fade-in minimum, opt-in via settings. */
    @Volatile var crossfadeSec: Double = 0.0
    /** The user's chosen volume, written only by user-facing entry points — never by engine
     *  feedback — so the crossfade scaler always multiplies the intended level, not its own output. */
    @Volatile private var userVolumeLevel: Float = 1f
    private var volumeJob: Job? = null
    /** The track whose muted intro was already skipped — the seek must fire once, not fight the user. */

    /**
     * Small steps apply at once; a jump past [VOLUME_RAMP_THRESHOLD] glides to the
     * target over [VOLUME_RAMP_MS] — a remote slider slam from near-mute to full
     * must not blast instantly. A newer call restarts the glide from the level
     * the engine last reported, so the latest target always wins mid-ramp.
     */
    fun setVolume(volume: Float) {
        val target = volume.coerceIn(0f, 1f)
        userVolumeLevel = target
        val from = _state.value.volume
        volumeJob?.cancel()
        if (kotlin.math.abs(target - from) <= VOLUME_RAMP_THRESHOLD) {
            engine.setVolume(target * 100.0)
            return
        }
        volumeJob = scope.launch {
            repeat(VOLUME_RAMP_STEPS) { i ->
                engine.setVolume((from + (target - from) * (i + 1) / VOLUME_RAMP_STEPS) * 100.0)
                if (i + 1 < VOLUME_RAMP_STEPS) kotlinx.coroutines.delay(VOLUME_RAMP_MS / VOLUME_RAMP_STEPS)
            }
        }
    }

    fun playIndex(index: Int) { if (index in _state.value.queue.indices) moveTo(index) }

    fun addToQueue(track: Track) {
        val s = _state.value
        if (s.queue.isEmpty()) return playCollection(listOf(track))
        if (s.queue.none { it.id == track.id }) _state.update { it.copy(queue = it.queue + track) }
    }

    @Synchronized
    fun playNext(track: Track) {
        cancelScheduledMix()
        val s = _state.value
        if (s.queue.isEmpty()) return playCollection(listOf(track))
        val existing = s.queue.indexOfFirst { it.id == track.id }.takeIf { it >= 0 }
        if (existing == s.index) return
        val target = QueuePolicy.nextInsertionIndex(s.index, existing, s.queue.size)
        val without = s.queue.toMutableList().apply { if (existing != null) removeAt(existing) }
        val current = s.queue[s.index]
        without.add(target.coerceIn(0, without.size), track)
        synchronized(radioAdded) { radioAdded.remove(track.id) }
        _state.update { it.copy(queue = without, index = without.indexOfFirst { t -> t.id == current.id },
            autoAddedIds = it.autoAddedIds - track.id) }
    }

    @Synchronized
    fun removeAt(index: Int) {
        cancelScheduledMix()
        val s = _state.value
        if (index !in s.queue.indices) return
        if (index != s.index) {
            _state.update { it.copy(queue = s.queue.filterIndexed { i, _ -> i != index }, index = QueuePolicy.indexAfterRemove(s.index, index)) }
            return
        }
        // Removing the track that is playing: the item after it takes its place, like Media3 on Android.
        val queue = s.queue.filterIndexed { i, _ -> i != index }
        if (queue.isEmpty()) {
            engine.stop()
            unshuffled = null
            _state.update { it.copy(queue = emptyList(), index = -1, isPlaying = false, isLoading = false, positionSec = 0.0, durationSec = 0.0) }
            return
        }
        val nextIndex = index.coerceAtMost(queue.lastIndex)
        _state.update { it.copy(queue = queue, index = nextIndex) }
        refreshedFor = null
        loadCurrent(0.0, play = s.isPlaying || s.isLoading)
    }

    @Synchronized
    fun move(from: Int, to: Int) {
        cancelScheduledMix()
        val s = _state.value
        val (f, t) = QueuePolicy.validMove(s.queue.size, from, to) ?: return
        val moved = s.queue[f]
        val list = s.queue.toMutableList().apply { add(t, removeAt(f)) }
        synchronized(radioAdded) { radioAdded.remove(moved.id) }
        previewBadgeKey = null
        _state.update {
            it.copy(
                queue = list,
                index = QueuePolicy.indexAfterMove(s.index, f, t),
                autoAddedIds = it.autoAddedIds - moved.id,
            )
        }
    }

    /** Removes every queue occurrence of [trackId], skipping immediately if it is currently playing. */
    @Synchronized
    fun removeTrack(trackId: String) {
        val indices = _state.value.queue.indices.filter { _state.value.queue[it].id == trackId }
        indices.asReversed().forEach(::removeAt)
    }

    /** Shuffle reorders what is still to come, keeping the current track; turning it off restores the order. */
    @Synchronized
    fun toggleShuffle() {
        cancelScheduledMix()
        val s = _state.value
        val current = s.current ?: return
        if (!s.shuffle) {
            unshuffled = s.queue
            val upcoming = s.queue.drop(s.index + 1).shuffled()
            _state.update { it.copy(queue = s.queue.take(s.index + 1) + upcoming, shuffle = true) }
        } else {
            val original = unshuffled?.filter { t -> s.queue.any { it.id == t.id } }
                ?.let { base -> base + s.queue.filter { t -> base.none { it.id == t.id } } } ?: s.queue
            unshuffled = null
            _state.update { it.copy(queue = original, index = original.indexOfFirst { it.id == current.id }, shuffle = false) }
        }
    }

    @Synchronized
    fun cycleRepeat() {
        val next = RepeatMode.entries[(_state.value.repeat.ordinal + 1) % 3]
        if (next == RepeatMode.ONE) cancelMix()
        _state.update { it.copy(repeat = next) }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    private var noticeJob: Job? = null
    fun notify(message: String) {
        _state.update { it.copy(notice = message) }
        noticeJob?.cancel()
        noticeJob = scope.launch { kotlinx.coroutines.delay(3_000); _state.update { s -> if (s.notice == message) s.copy(notice = null) else s } }
    }

    /** Connect handoff target: start a queue at a position, resolving media locally. */
    @Synchronized
    fun startHandoff(queue: List<Track>, index: Int, positionSec: Double, play: Boolean, shuffle: Boolean, repeat: RepeatMode) {
        cancelScheduledMix()
        radioContext = null
        unshuffled = null
        _state.update { it.copy(queue = queue, index = index.coerceIn(0, queue.lastIndex), shuffle = shuffle, repeat = repeat, error = null, radioChips = emptyList()) }
        refreshedFor = null
        loadCurrent(positionSec, play)
    }

    /**
     * Startup restore: the saved queue, position and modes land in state without resolving
     * media — offline-safe, so the restored Now Playing shows before any network is ready.
     * Playback stays paused; [toggle] then reloads the current track from [positionSec].
     */
    @Synchronized
    fun restore(queue: List<Track>, index: Int, positionSec: Double, shuffle: Boolean, repeat: RepeatMode, volume: Float,
        autoAddedIds: Set<String> = emptySet()) {
        cancelScheduledMix()
        radioContext = null
        unshuffled = null
        _state.update {
            it.copy(
                queue = queue,
                index = index.coerceIn(-1, queue.lastIndex),
                autoAddedIds = autoAddedIds.intersect(queue.map { it.id }.toSet()),
                positionSec = positionSec.coerceAtLeast(0.0),
                durationSec = queue.getOrNull(index)?.durationSeconds ?: 0.0,
                isPlaying = false, isLoading = false,
                volume = volume.coerceIn(0f, 1f),
                shuffle = shuffle, repeat = repeat, error = null, radioChips = emptyList(),
            )
        }
        userVolumeLevel = volume.coerceIn(0f, 1f)
        engine.setVolume(volume.coerceIn(0f, 1f) * 100.0)
    }
}
