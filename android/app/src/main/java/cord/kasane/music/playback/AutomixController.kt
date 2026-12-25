package cord.kasane.music.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import cord.kasane.music.KasaneApplication
import cord.kasane.music.automix.AutomixTiming
import cord.kasane.music.automix.MixMode
import cord.kasane.music.automix.ScoredCandidate
import cord.kasane.music.automix.SmartMixQueue
import cord.kasane.music.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Two-player overlap on Media3. The standby prepares at its cue and audio-position-driven
 * envelopes mix it with the main deck. At fade completion (or natural EOF) the main timeline
 * seeks to the standby's live position. Internal handoff seeks are distinct from user seeks;
 * standby remains audible until the main playhead begins progressing.
 *
 * The service's fixed MediaSession player means this is still a position transfer, not an
 * instance promotion. Physical-device gap/jitter verification remains necessary. GAPLESS
 * uses the native Media3 timeline without the overlap machinery.
 */
/** Shared live transition badge bus so [PlaybackManager] surfaces both Smart Mix picks and immediate upcoming transitions. */
object AutomixLiveBadgeBus {
    @Volatile var transition: cord.kasane.music.automix.LiveTransition? = null
    @Volatile var upcoming: Pair<Int, cord.kasane.music.automix.AutomixTools.QueueTransitionInfo>? = null
    val byMediaId: java.util.concurrent.ConcurrentHashMap<String, cord.kasane.music.automix.AutomixTools.QueueTransitionInfo> =
        java.util.concurrent.ConcurrentHashMap()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AutomixController(
    private val app: KasaneApplication,
    private val player: ExoPlayer,
    private val scope: CoroutineScope,
    private val automix: AndroidAutomix,
    private val mainDsp: AutomixEchoProcessor,
    private val standbyFactory: () -> ExoPlayer,
) {
    /** The standby deck's own DSP stage — wired by the service when the factory builds one. */
    @Volatile var standbyDsp: AutomixEchoProcessor? = null
    private var standby: ExoPlayer? = null
    private var rampJob: Job? = null
    private var handoffJob: Job? = null
    private var tempoReleaseJob: Job? = null
    private var gainReleaseJob: Job? = null
    private var echoDecayJob: Job? = null
    private var moodObserverJob: Job? = null
    private var watcherJob: Job? = null
    private var internalSeekDepth = 0
    val isInternalHandoff: Boolean get() = internalSeekDepth > 0
    private var handoffStandby: ExoPlayer? = null
    private var handoffStartedFor: String? = null

    /** Boundary state — keyed by the outgoing media id + window pairing so every boundary
     *  primes/fades exactly once even when the watcher ticks hundreds of times over it. */
    private var primedGeometry: cord.kasane.music.automix.TransitionPoints? = null
    private var primedFor: String? = null
    private var fadeStartedFor: String? = null
    private var badgePlannedFor: String? = null
    private var overlapOutgoing: String? = null
    private var overlapIncomingIndex: Int = -1
    private var userVolumeAtFade: Float = 1f
    private var fadeStartRealtimeMs: Long = 0L
    private var fadeSecActive: Double = 0.0
    /** Last applied incoming gain fraction 0..1 — the handoff continuity anchor: a mid-fade EOF
     *  must pick the incoming loudness up from HERE, never dip to zero and never jump to full. */
    @Volatile private var lastInFraction: Float = 0f
    /** Publishes the honest plain-boundary state so the queue badge stops pretending. */
    private fun publishNoMix(outgoingTrack: Track, reason: String) {
        AutomixLiveBadgeBus.byMediaId[outgoingTrack.id] =
            cord.kasane.music.automix.AutomixTools.QueueTransitionInfo(noMixReason = reason)
    }

    private val smartPickedFor = mutableSetOf<String>()
    /** Boundaries already explained as impossible — the no-mix log fires once per boundary. */
    private var unexplainedFor: String? = null
    /** Session tool histogram — the owner's "why is everything a crossfade" answer in aggregate. */
    private val toolCounts = mutableMapOf<cord.kasane.music.automix.AutomixTools.TransitionTool, Int>()
    private var unanalyzedOutCount = 0
    private var unanalyzedInCount = 0
    private var explainedCount = 0

    /** The execution plan of the active (or last completed) transition — observability for
     *  verification and the queue badge data source. */
    @Volatile var lastPlan: cord.kasane.music.automix.AutomixTools.ExecutionPlan? = null
        private set
    @Volatile var activePlan: cord.kasane.music.automix.AutomixTools.ExecutionPlan? = null
        private set

    /** The volume the user actually chose, while an overlap is ramping the real player volume.
     *  Null outside overlaps — persistence reads this so a crash mid-fade never restores a
     *  partially faded volume as the user's preference. */
    fun userVolumeDuringOverlap(): Float? =
        if (overlapOutgoing != null || handoffStandby != null) userVolumeAtFade else null

    /** Observability for verification: last transition decisions and live ramp samples. */
    @Volatile var lastDecisionLog: String = ""
        private set
    @Volatile var lastRampLog: String = ""
        private set

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val outgoing = overlapOutgoing ?: return
            if (handoffStartedFor == outgoing || handoffJob?.isActive == true) return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || internalSeekDepth > 0) {
                val sb = standby
                if (sb != null) {
                    val raw = AutomixTiming.handoffPositionMs(sb.currentPosition)
                    val incomingDur = player.duration
                    val target = if (incomingDur > 400) raw.coerceAtMost(incomingDur - 200) else raw
                    android.util.Log.i("KasaneAutomix", "handoff eof outgoing=$outgoing seek=${target}ms standbyPos=${sb.currentPosition} dur=${incomingDur}ms")
                    rampJob?.cancel()
                    performHandoff(outgoing, sb, -1, target, seekToIndex = false)
                } else {
                    player.volume = userVolumeAtFade
                    activePlan?.let { lastPlan = it }
                    activePlan = null
                    clearOverlap()
                }
            } else {
                // Manual skip/seek/track change mid-overlap: clean cancel, honest restart.
                tempoReleaseJob?.cancel()
                gainReleaseJob?.cancel()
                if (player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f)
                mainDsp.gainTarget = 1f
                cancelOverlap("manual transition reason=$reason")
            }
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) validatePreparedTarget()
        }
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = validatePreparedTarget()
        override fun onRepeatModeChanged(repeatMode: Int) {
            if (repeatMode == Player.REPEAT_MODE_ONE) cancelOverlap("repeat one") else validatePreparedTarget()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && internalSeekDepth == 0) {
                cancelOverlap("user seek")
            }
        }
    }

    private fun performHandoff(
        outgoing: String,
        sb: ExoPlayer,
        incomingIndex: Int,
        targetPosMs: Long,
        seekToIndex: Boolean,
    ) {
        handoffStartedFor = outgoing
        val planSnapshot = activePlan
        val inFr = lastInFraction.coerceIn(0f, 1f)
        player.volume = 0f
        internalSeekDepth++
        try {
            if (seekToIndex && incomingIndex in 0 until player.mediaItemCount) {
                player.seekTo(incomingIndex, targetPosMs.coerceAtLeast(0L))
            } else {
                player.seekTo(targetPosMs.coerceAtLeast(0L))
            }
        } finally {
            internalSeekDepth--
        }

        val syncedSpeed = planSnapshot?.takeIf { it.tempoSynced }?.incomingSpeed ?: 1f
        tempoReleaseJob?.cancel()
        if (syncedSpeed != 1f) {
            player.setPlaybackSpeed(syncedSpeed)
            tempoReleaseJob = scope.launch {
                val steps = 20
                for (i in 1..steps) {
                    delay(250)
                    if (!player.isPlaying) break
                    player.setPlaybackSpeed(syncedSpeed + (1f - syncedSpeed) * i / steps)
                }
                player.setPlaybackSpeed(1f)
            }
        }

        val rawGain = planSnapshot?.incomingGain ?: 1f
        val postGain = rawGain.coerceIn(0.5f, 1.0f)
        mainDsp.releaseTransition()
        standbyDsp?.releaseTransition()
        mainDsp.gainTarget = postGain
        gainReleaseJob?.cancel()
        if (postGain < 0.99f) {
            gainReleaseJob = scope.launch {
                delay(400)
                val steps = 20
                for (i in 1..steps) {
                    delay(250)
                    mainDsp.gainTarget = postGain + (1f - postGain) * i / steps
                }
                mainDsp.gainTarget = 1f
            }
        }

        val released = sb
        standby = null
        handoffStandby = released
        handoffJob = scope.launch {
            var waited = 0L
            val initialPosition = player.currentPosition
            while (isActive && waited < 2500) {
                released.playWhenReady = player.playWhenReady
                val st = player.playbackState
                if ((st == Player.STATE_READY && player.currentPosition > initialPosition + 20) ||
                    st == Player.STATE_ENDED || st == Player.STATE_IDLE) break
                delay(30); waited += 30
            }
            // Crisp 60 ms equal-power cutover minimizes comb-filtering between decks.
            val steps = 3
            for (i in 1..steps) {
                val f = i / steps.toFloat()
                player.volume = userVolumeAtFade * f
                released.volume = userVolumeAtFade * inFr * (1f - f)
                delay(20)
            }
            player.volume = userVolumeAtFade
            runCatching { released.stop(); released.release() }
            handoffStandby = null
            handoffStartedFor = null
            android.util.Log.i("KasaneAutomix", "handoff complete volume=${userVolumeAtFade} waited=${waited}ms inFrom=%.2f".format(inFr))
        }
        planSnapshot?.let { lastPlan = it }
        activePlan = null
        clearOverlap()
    }

    fun start() {
        player.addListener(listener)
        moodObserverJob = scope.launch {
            combine(
                app.profileManager.sessionMood,
                app.settings.automixMode,
                app.settings.automixVibe,
                app.settings.automixAggression,
                app.settings.automixMoodStrictness,
            ) { _, _, _, _, _ -> Unit }
                .drop(1)
                .collect {
                    smartSignature = null
                    smartAnalyzedKey = emptySet()
                    smartBackoffUntil = 0L
                    if (fadeStartedFor == null && standby != null) {
                        cancelOverlap("mood or automix settings changed")
                    }
                    if (settings().mode == MixMode.SMART_MIX && !player.shuffleModeEnabled) {
                        player.currentMediaItem?.let { maintainSmartTail(it) }
                    }
                }
        }
        watcherJob = scope.launch {
            while (isActive) {
                delay(250)
                runCatching { tick() }.onFailure {
                    android.util.Log.w("KasaneAutomix", "tick failure: ${it.message}")
                }
            }
        }
    }

    fun stop() {
        watcherJob?.cancel()
        moodObserverJob?.cancel()
        cancelOverlap("service stop")
        player.removeListener(listener)
    }

    private fun cancelOverlap(why: String) {
        val wasMixing = overlapOutgoing != null || handoffStandby != null
        if (overlapOutgoing != null || standby != null)
            android.util.Log.i("KasaneAutomix", "overlap cancelled: $why")
        rampJob?.cancel(); handoffJob?.cancel()
        tempoReleaseJob?.cancel(); gainReleaseJob?.cancel(); echoDecayJob?.cancel()
        standby?.let { runCatching { it.stop(); it.release() } }
        standby = null
        handoffStandby?.let { runCatching { it.stop(); it.release() } }
        handoffStandby = null
        handoffStartedFor = null
        if (wasMixing) {
            player.volume = userVolumeAtFade
            if (player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f)
        }
        handoffJob = null
        standbyDsp?.gainTarget = 1f
        standbyDsp?.releaseTransition()
        mainDsp.gainTarget = 1f
        mainDsp.releaseTransition()
        activePlan?.let { lastPlan = it }
        activePlan = null
        if (overlapOutgoing != null) player.volume = userVolumeAtFade
        clearOverlap()
    }

    private fun clearOverlap() {
        overlapOutgoing = null; overlapIncomingIndex = -1
        primedGeometry = null
        primedFor = null; fadeStartedFor = null; badgePlannedFor = null; unexplainedFor = null
        AutomixLiveBadgeBus.upcoming = null
        AutomixLiveBadgeBus.transition = null
    }

    private fun validatePreparedTarget() {
        if (isInternalHandoff || handoffJob?.isActive == true) return
        val preparedId = standby?.currentMediaItem?.mediaId ?: return
        val index = player.currentTimeline.getNextWindowIndex(
            player.currentMediaItemIndex, player.repeatMode, player.shuffleModeEnabled)
        if (index == C.INDEX_UNSET || player.getMediaItemAt(index).mediaId != preparedId)
            cancelOverlap("upcoming queue changed")
    }

    private fun settings() = app.settings.automixSettings()

    private fun tick() {
        val skipSilence = app.settings.skipSilence.value
        standby?.let { if (it.skipSilenceEnabled != skipSilence) it.skipSilenceEnabled = skipSilence }
        handoffStandby?.let { if (it.skipSilenceEnabled != skipSilence) it.skipSilenceEnabled = skipSilence }
        val mode = settings().mode
        if (mode == MixMode.OFF || mode == MixMode.GAPLESS) {
            // GAPLESS is native Media3 timeline behavior — nothing to schedule, nothing to fake.
            if (overlapOutgoing != null || standby != null) cancelOverlap("mode off")
            return
        }
        if (player.repeatMode == Player.REPEAT_MODE_ONE) {
            if (standby != null) cancelOverlap("repeat one")
            return
        }
        if (handoffJob?.isActive == true) return
        if (!player.isPlaying || player.mediaItemCount == 0) return
        val current = player.currentMediaItem ?: return
        val durationMs = player.duration
        if (durationMs <= 0) return

        if (mode == MixMode.AUTOMIX || mode == MixMode.SMART_MIX) {
            val i = player.currentMediaItemIndex
            val ahead = (i + 1 until minOf(player.mediaItemCount, i + 16))
                .map { PlaybackService.mediaItemToTrack(player.getMediaItemAt(it)) }
                .filter { app.analysisController.analysis(it.id) == null }
                .take(3)
            val key = listOf(current.mediaId) + ahead.map { it.id }
            if (key != prefetchKey) { prefetchKey = key; automix.prefetchAnalysis(ahead) }
        }
        // Automix never reorders the queue; Smart Mix maintains only its own system-generated tail.
        if (mode == MixMode.SMART_MIX && standby == null && fadeStartedFor == null && !player.shuffleModeEnabled) {
            val i = player.currentMediaItemIndex
            val analyzedNow = buildSet {
                if (app.analysisController.analysis(current.mediaId) != null) add(current.mediaId)
                for (k in i + 1 until minOf(player.mediaItemCount, i + 16)) {
                    val id = player.getMediaItemAt(k).mediaId
                    if (app.analysisController.analysis(id) != null) add(id)
                }
            }
            if (smartSignature != null && analyzedNow != smartAnalyzedKey &&
                ((current.mediaId in analyzedNow && current.mediaId !in smartAnalyzedKey) || System.currentTimeMillis() - smartLastRankMs >= 1_500L)
            ) {
                smartSignature = null
            }
            maintainSmartTail(current)
        }
        val timeline = player.currentTimeline
        val nextIndex = timeline.getNextWindowIndex(
            player.currentMediaItemIndex, player.repeatMode, player.shuffleModeEnabled)
        if (mode == MixMode.SMART_MIX && nextIndex == C.INDEX_UNSET) {
            smartPick(current)
            return  // after the append the next tick sees the new boundary and schedules normally
        }
        if (nextIndex == C.INDEX_UNSET) return  // finite queue ending — nothing to mix into

        // Look-ahead: when the NEXT item is the queue's last, its end is already visible —
        // start the pick now, not when it starts playing. On short tracks the playing-window
        // alone can be shorter than the pick latency; the append must beat the EOF.
        if (mode == MixMode.SMART_MIX && nextIndex == player.mediaItemCount - 1)
            smartPick(player.getMediaItemAt(nextIndex))

        val incoming = player.getMediaItemAt(nextIndex)
        val boundaryKey = "${current.mediaId}->$nextIndex:${incoming.mediaId}"
        if (primedFor != null && primedFor != boundaryKey) cancelOverlap("upcoming pair changed")
        val incomingTrack = PlaybackService.mediaItemToTrack(incoming)
        val outgoingTrack = PlaybackService.mediaItemToTrack(current)
        val fadeSec = if (mode == MixMode.SMART_MIX) {
            val (outA, inA) = automix.honestAnalyses(outgoingTrack.id, incomingTrack.id, durationMs / 1000.0)
            cord.kasane.music.automix.AutomixEngine.autoFadeSec(outA, inA, durationMs / 1000.0)
        } else settings().crossfadeSec

        // Automix boundary regions, three independent sources:
        //  - own-DSP silence: UNCONDITIONAL in automix — a mix that lands in digital silence is
        //    never what the listener wants, and trimming it alters no linear playback (the
        //    skipSilence setting governs Media3's linear skip-silence only);
        //  - SponsorBlock music_offtopic: behind its setting (community data, opt-in by design);
        //  - video margins: synthetic boundary skips for video-content tracks (OMV/UGC clips open
        //    with skits/logos and close with end cards) — heuristic, no measured data needed.
        fun intervals(track: Track, duration: Double): List<cord.kasane.music.playback.SkipInterval> {
            val base = (if (app.settings.skipNonMusic.value) app.musicSegments.intervals(track.id, duration) else emptyList()) +
                app.analysisController.analysis(track.id)?.silence.orEmpty()
            return if (track.needsVideoMargin) base + cord.kasane.music.playback.MusicTimeline.videoMargins(duration) else base
        }
        if (app.settings.skipNonMusic.value) app.musicSegments.request(incomingTrack.id)
        // Transition geometry: AUTOMIX/SMART_MIX read structure; CROSSFADE is honest fallback.
        val rawPoints = if (mode == MixMode.CROSSFADE)
            cord.kasane.music.automix.TransitionPoints(
                outroStartSec = (durationMs / 1000.0) - fadeSec - cord.kasane.music.automix.AutomixEngine.EOF_SAFETY_MARGIN_SEC,
                introStartSec = 0.0,
                fadeSec = fadeSec, structureBased = false, reason = "crossfade mode — uniform time geometry")
        else automix.pointsFor(outgoingTrack.id, incomingTrack.id, fadeSec, durationMs / 1000.0)

        // The analysis duration is evidence only when it agrees with the track's own metadata:
        // partial decodes (poisoned entries) carry a fraction of the real length, and feeding one
        // here collapses the incoming musical regions to nothing — the boundary then dies silently
        // in constrain() with no prime at all (live-caught: analysisDur 0.65s on a 128s track).
        val analysisDur = app.analysisController.analysis(incomingTrack.id)?.durationSec?.toDouble() ?: 0.0
        val metadataDur = incomingTrack.durationSeconds
        val incomingDuration = when {
            analysisDur > 0 && metadataDur > 0 &&
                kotlin.math.abs(analysisDur - metadataDur) <= maxOf(6.0, metadataDur * 0.08) -> analysisDur
            analysisDur > 0 && metadataDur <= 0 -> analysisDur
            else -> metadataDur
        }
        val points = cord.kasane.music.playback.MusicTimeline.constrain(rawPoints, durationMs / 1000.0,
            incomingDuration, intervals(outgoingTrack, durationMs / 1000.0), intervals(incomingTrack, incomingDuration))
        if (points == null) {
            // Was a silent return — the boundary died with zero evidence (ПРИЁМКА-5).
            if (unexplainedFor != boundaryKey) {
                unexplainedFor = boundaryKey
                android.util.Log.i("KasaneAutomix", "no-mix $boundaryKey: no musical region survives constraints " +
                    "(silence/video margins/sponsorblock span the whole overlap window) — plain boundary")
                publishNoMix(outgoingTrack, "no musical overlap region")
            }
            return
        }
        if (primedGeometry != null && primedGeometry != points && fadeStartedFor == null) cancelOverlap("music boundaries updated")

        // An overlap that would consume the entire incoming track is not a mix — it is a
        // skip with extra steps: the standby finishes before the handoff and the tail race
        // can end the queue before Smart Mix appends. Honest answer: play the boundary plain.
        val incomingDurSec = incomingTrack.durationSeconds.toDouble()
        if (incomingDurSec > 0 && points.introStartSec + fadeSec >= incomingDurSec - 0.5) {
            if (primedFor != boundaryKey) {
                primedFor = boundaryKey  // once per boundary — no log spam
                android.util.Log.i("KasaneAutomix",
                    "skip mix $boundaryKey: incoming ${incomingDurSec}s too short for intro=${points.introStartSec}+fade=${fadeSec}s — plain boundary")
            }
            return
        }

        val rawEffectiveFade = if (mode == MixMode.CROSSFADE) fadeSec else run {
            val (outA, inA) = automix.honestAnalyses(outgoingTrack.id, incomingTrack.id, durationMs / 1000.0)
            cord.kasane.music.automix.AutomixTools.planExecution(outA, inA, points).effectiveFadeSec.takeIf { it > 0.0 } ?: fadeSec
        }
        val schedule = AutomixTiming.schedule(
            points.outroStartSec, points.introStartSec, rawEffectiveFade, durationMs / 1000.0)
        if (schedule == null) {
            if (unexplainedFor != boundaryKey) {
                unexplainedFor = boundaryKey
                android.util.Log.i("KasaneAutomix", "no-mix $boundaryKey: transition geometry impossible " +
                    "(tail shorter than a second or fade longer than the track) — plain boundary")
                publishNoMix(outgoingTrack, "transition geometry impossible")
            }
            return
        }
        val positionSec = player.currentPosition / 1000.0

        // Seek-truthfulness (ПРИЁМКА-5): when the position is already past the fade window —
        // classically after the user scrubbed into the last seconds — priming now would run a
        // compressed instant-duck that reads as a hard skip, not a mix. The honest degradation
        // is the plain natural end of the track. Inside the window the machinery still works:
        // the ramp is media-clock driven, so a late start simply blends what remains.
        val fadeWindowEnd = schedule.fadeStartSec + schedule.fadeSec
        if (primedFor != boundaryKey && fadeStartedFor == null &&
            AutomixTiming.fadeWindowPassed(positionSec, schedule)) {
            if (unexplainedFor != boundaryKey) {
                unexplainedFor = boundaryKey
                android.util.Log.i("KasaneAutomix", "no-mix $boundaryKey: fade window passed " +
                    "(pos=${"%.1f".format(positionSec)}s > window end ${"%.1f".format(fadeWindowEnd)}s, likely seeked past) — plain natural end")
                publishNoMix(outgoingTrack, "fade window passed")
            }
            return
        }

        // Publish transition explainability for the upcoming pair right away (once per boundary+vibe/mode)
        // so opening Queue at any point in the song shows the planned tool, % match, and measured BPM.
        val badgeKey = "$boundaryKey:${mode.name}:${settings().vibe.name}"
        if (badgePlannedFor != badgeKey) {
            badgePlannedFor = badgeKey
            val (outA, inA) = if (mode == MixMode.CROSSFADE) null to automix.honestAnalyses(outgoingTrack.id, incomingTrack.id).second
            else automix.honestAnalyses(outgoingTrack.id, incomingTrack.id, durationMs / 1000.0)
            val previewPlan = if (mode == MixMode.CROSSFADE) {
                cord.kasane.music.automix.AutomixTools.planExecution(null, null, points)
            } else {
                cord.kasane.music.automix.AutomixTools.planExecution(outA, inA, points)
            }
            val cfg = settings()
            val pct = cord.kasane.music.automix.AutomixTools.measuredMatchPercent(outA, inA, automix.scorePair(outgoingTrack, incomingTrack, cfg))
            val isAuto = incoming.mediaMetadata.extras?.getBoolean("automix") == true ||
                AutomixLiveBadgeBus.byMediaId[incoming.mediaId]?.autoAdded == true
            AutomixLiveBadgeBus.upcoming = nextIndex to cord.kasane.music.automix.AutomixTools.buildQueueTransitionInfo(
                outA = outA,
                inA = inA,
                plan = previewPlan,
                matchPercent = pct,
                autoAdded = isAuto,
                mode = mode,
                vibe = cfg.vibe,
                fadeSec = fadeSec,
            )
        }

        if (positionSec >= schedule.primeAtSec && primedFor != boundaryKey && fadeStartedFor != boundaryKey) {
            primedFor = boundaryKey
            primedGeometry = points
            // Execution planning (wave 3): the tool, tempo-sync ratio, loudness scalar and echo
            // parameters derive from the SAME honest analyses as the geometry — computed once
            // per boundary at prime time, never re-decided mid-overlap.
            val (outA, inA) = automix.honestAnalyses(outgoingTrack.id, incomingTrack.id, durationMs / 1000.0)
            val plan = cord.kasane.music.automix.AutomixTools.planExecution(outA, inA, points)
            activePlan = plan
            val cfg = settings()
            val pct = cord.kasane.music.automix.AutomixTools.measuredMatchPercent(outA, inA, automix.scorePair(outgoingTrack, incomingTrack, cfg))
            val isAuto = incoming.mediaMetadata.extras?.getBoolean("automix") == true ||
                AutomixLiveBadgeBus.byMediaId[incoming.mediaId]?.autoAdded == true
            AutomixLiveBadgeBus.upcoming = nextIndex to cord.kasane.music.automix.AutomixTools.buildQueueTransitionInfo(
                outA = outA,
                inA = inA,
                plan = plan,
                matchPercent = pct,
                autoAdded = isAuto,
                mode = mode,
                vibe = cfg.vibe,
                fadeSec = fadeSec,
            )
            // Transition diagnostics (the "why everything is a crossfade" answer, per boundary):
            // which sides were measured at all, grid confidence and tempo on both ends — the exact
            // inputs the tool rule consumed. Absence of analysis is the expected dominant cause.
            run {
                val gridOut = outA?.beatSectionAt(points.outroStartSec.toFloat())?.confidence ?: 0f
                val gridIn = inA?.beatSectionAt(points.introStartSec.toFloat())?.confidence ?: 0f
                val bpmOut = outA?.let { it.localBpm(points.outroStartSec.toFloat()) ?: it.bpm }
                val bpmIn = inA?.let { it.localBpm(points.introStartSec.toFloat()) ?: it.bpm }
                explainedCount++
                if (outA == null) unanalyzedOutCount++
                if (inA == null) unanalyzedInCount++
                toolCounts[plan.tool] = (toolCounts[plan.tool] ?: 0) + 1
                fun num(v: Float?) = v?.let { "%.2f".format(it) } ?: "?"
                fun presence(a: cord.kasane.music.analysis.TrackAnalysis?) = when {
                    a == null -> "absent"
                    a.durationSec <= 0f -> "empty"
                    else -> "measured"
                }
                android.util.Log.i("KasaneAutomix", "explain $boundaryKey: out=${presence(outA)} in=${presence(inA)} " +
                    "gridOut=${num(gridOut)} gridIn=${num(gridIn)} bpmOut=${num(bpmOut)} bpmIn=${num(bpmIn)} " +
                    "vocalSectionsOut=${outA?.vocalSections?.size ?: 0} vocalSectionsIn=${inA?.vocalSections?.size ?: 0} " +
                    "structure=${points.structureBased} → ${plan.tool}")
                android.util.Log.i("KasaneAutomix", "toolStats session: " +
                    toolCounts.entries.joinToString(" ") { "${it.key.name.lowercase()}=${it.value}" } +
                    " transitions=$explainedCount unanalyzedOut=$unanalyzedOutCount unanalyzedIn=$unanalyzedInCount")
            }
            primeStandby(incoming, schedule.introStartSec, plan)
            AutomixLiveBadgeBus.transition = cord.kasane.music.automix.LiveTransition(outgoingTrack, incomingTrack, 0f)
            // NOTE: never run composite strings containing plan.reason through .format() again —
            // the reason text carries literal '%' characters ("gap 45.9% beyond sync range")
            // which a second format pass misreads as conversions (live-caught "Conversion = b").
            val outroS = "%.1f".format(points.outroStartSec)
            val introS = "%.1f".format(points.introStartSec)
            val fadeS = "%.1f".format(fadeSec)
            lastDecisionLog = "primed $boundaryKey outro=$outroS intro=$introS fade=${fadeS}s structure=${points.structureBased} tool=${plan.tool} (${plan.reason})"
            android.util.Log.i("KasaneAutomix", lastDecisionLog)
            val inGainS = "%.2f".format(plan.incomingGain)
            val gapS = "%.1f".format(plan.tempoGapRel * 100)
            val vocalS = "%.2f".format(plan.vocalConflict)
            android.util.Log.i("KasaneAutomix", "plan $boundaryKey: tool=${plan.tool} sync=${plan.incomingSpeed} synced=${plan.tempoSynced} " +
                "inGain=$inGainS gap=$gapS% vocal=$vocalS echo=${plan.echo?.delayMs ?: 0}ms")
        }

        if (positionSec >= schedule.fadeStartSec && fadeStartedFor != boundaryKey && primedFor == boundaryKey) {
            if (standby?.playbackState != Player.STATE_READY) return
            val available = minOf(schedule.fadeSec, durationMs / 1000.0 - positionSec - .1)
            if (available < .1) return
            fadeStartedFor = boundaryKey
            beginFade(boundaryKey, nextIndex, schedule.copy(fadeSec = available))
        }
    }

    private fun primeStandby(incoming: MediaItem, introStartSec: Double,
        plan: cord.kasane.music.automix.AutomixTools.ExecutionPlan) {
        runCatching { standby?.release() }
        val sb = standbyFactory()
        sb.volume = 0f
        // Tempo-sync BEFORE prepare: Sonic pitch-preserving stretch locks the incoming groove
        // onto the outgoing tempo for the overlap — 1.0 honestly when the ≤1% rule failed.
        sb.setPlaybackSpeed(plan.incomingSpeed)
        sb.setMediaItem(incoming)
        sb.seekTo((introStartSec * 1000).toLong())
        sb.prepare()
        sb.playWhenReady = false
        standby = sb
        // Loudness normalization starts neutral and ramps toward the scalar over the fade —
        // the gain stage is in the standby's own DSP processor (player.volume can't boost).
        standbyDsp?.gainTarget = 1f
    }

    private fun beginFade(boundaryKey: String, incomingIndex: Int, schedule: AutomixTiming.Schedule) {
        val sb = standby ?: return
        overlapOutgoing = player.currentMediaItem?.mediaId
        overlapIncomingIndex = incomingIndex
        userVolumeAtFade = player.volume
        fadeSecActive = schedule.fadeSec
        fadeStartRealtimeMs = System.currentTimeMillis()
        val plan = activePlan ?: cord.kasane.music.automix.AutomixTools.planExecution(null, null,
            cord.kasane.music.automix.TransitionPoints(0.0, 0.0, schedule.fadeSec, false, "no plan"), previousTool = lastTransitionTool)
        lastTransitionTool = plan.tool
        if (plan.outgoingSpeed != 1f) player.setPlaybackSpeed(plan.outgoingSpeed)
        val outStartPosMs = player.currentPosition
        val inStartPosMs = sb.currentPosition
        val beatPeriodMs = player.currentMediaItem?.let { item ->
            app.analysisController.analysis(item.mediaId)?.let { a ->
                (a.localBpm((outStartPosMs / 1000.0).toFloat()) ?: a.bpm)?.takeIf { it > 0f }?.let { bpm ->
                    (60_000.0 / (bpm * plan.outgoingSpeed)).toLong()
                }
            }
        } ?: 0L
        // ECHO_OUT engages the main deck's feedback echo: input feeds the line while the
        // direct voice ducks, then the input closes at fade end and the tail rings out in tempo.
        plan.echo?.let { ep ->
            mainDsp.applyDelay(ep.delayMs)
            mainDsp.echoFeedback = ep.feedback
            mainDsp.echoDamping = ep.damping
            mainDsp.echoMix = ep.mix
            mainDsp.inputEngaged = true
        }
        sb.playWhenReady = true
        android.util.Log.i("KasaneAutomix", "fade start $boundaryKey fade=${schedule.fadeSec}s tool=${plan.tool} userVol=$userVolumeAtFade")
        rampJob = scope.launch {
            var elapsed = 0.0
            var previousPosition = sb.currentPosition
            var nudging = false
            while (isActive) {
                sb.playWhenReady = player.playWhenReady
                val position = sb.currentPosition
                if (player.playWhenReady && sb.isPlaying)
                    elapsed += (position - previousPosition).coerceAtLeast(0) / 1000.0 / plan.incomingSpeed
                previousPosition = position
                // Closed-loop DJ jog-wheel phase nudge during the first 650ms of a beat-locked overlap.
                if (plan.tempoSynced && beatPeriodMs in 250L..1200L) {
                    if (elapsed in 0.08..0.65 && player.isPlaying && sb.isPlaying) {
                        val outElapsedMs = player.currentPosition - outStartPosMs
                        val inElapsedMs = position - inStartPosMs
                        if (outElapsedMs > 0L && inElapsedMs > 0L) {
                            val expectedInMs = outElapsedMs * (plan.incomingSpeed / plan.outgoingSpeed.coerceAtLeast(0.5f))
                            var errMs = inElapsedMs - expectedInMs
                            while (errMs > beatPeriodMs * 0.5) errMs -= beatPeriodMs
                            while (errMs < -beatPeriodMs * 0.5) errMs += beatPeriodMs
                            if (kotlin.math.abs(errMs) in 20.0..350.0) {
                                val nudge = (plan.incomingSpeed * (1.0 - (errMs / 1000.0) * 1.1)).toFloat().coerceIn(0.90f, 1.10f)
                                sb.setPlaybackSpeed(nudge)
                                nudging = true
                            } else if (nudging) {
                                sb.setPlaybackSpeed(plan.incomingSpeed)
                                nudging = false
                            }
                        }
                    } else if (nudging) {
                        sb.setPlaybackSpeed(plan.incomingSpeed)
                        nudging = false
                    }
                }
                val t = (elapsed / schedule.fadeSec).coerceIn(0.0, 1.0)
                val outF = cord.kasane.music.automix.AutomixTools.gainOut(plan.tool, elapsed, schedule.fadeSec, plan.handoffFraction)
                val inF = cord.kasane.music.automix.AutomixTools.gainIn(plan.tool, elapsed, schedule.fadeSec, plan.handoffFraction)
                mainDsp.updateOutgoing(t.toFloat(), plan.tool, plan.vocalDucking, energyLift = plan.energyLift)
                standbyDsp?.updateIncoming(t.toFloat(), plan.tool, plan.vocalDucking)
                val old = player.currentMediaItem?.let(PlaybackService::mediaItemToTrack)
                val next = if (incomingIndex in 0 until player.mediaItemCount) {
                    player.getMediaItemAt(incomingIndex).let(PlaybackService::mediaItemToTrack)
                } else null
                if (old != null && next != null) AutomixLiveBadgeBus.transition = cord.kasane.music.automix.LiveTransition(old, next, t.toFloat())
                player.volume = (userVolumeAtFade * outF).toFloat()
                sb.volume = (userVolumeAtFade * inF).toFloat()
                lastInFraction = inF.toFloat()
                // Incoming gain starts matched at t=0; gentle boosts settle back to 1.0 before the
                // handoff so there is never a volume drop when the mix ends.
                val effGain = plan.incomingGain.coerceIn(0.5f, 1.26f)
                standbyDsp?.gainTarget = if (effGain > 1f) {
                    val rel = ((t - 0.30) / 0.70).coerceIn(0.0, 1.0).toFloat()
                    effGain + (1f - effGain) * rel
                } else {
                    effGain
                }
                if (t >= 1.0) {
                    lastRampLog = "ramp complete tool=${plan.tool} out=%.2f in=%.2f after %.1fs".format(outF, inF, elapsed)
                    android.util.Log.i("KasaneAutomix", lastRampLog)
                    val echoPlan = plan.echo
                    if (echoPlan != null) {
                        mainDsp.inputEngaged = false
                        echoDecayJob?.cancel()
                        echoDecayJob = scope.launch {
                            delay((echoPlan.delayMs * 8).toLong().coerceAtMost(6000))
                            if (mainDsp.echoMix == echoPlan.mix) mainDsp.echoMix = 0f
                        }
                    }
                    val outId = overlapOutgoing
                    if (outId != null && player.currentMediaItem?.mediaId == outId &&
                        incomingIndex in 0 until player.mediaItemCount) {
                        performHandoff(outId, sb, incomingIndex, sb.currentPosition + 70L, seekToIndex = true)
                    }
                    break
                }
                if ((elapsed * 10).toInt() % 10 == 0) {  // ~1Hz observability sample
                    lastRampLog = "ramp t=%.2f tool=${plan.tool} out=%.2f in=%.2f gain=%.2f".format(t, outF, inF,
                        standbyDsp?.gainTarget ?: 1f)
                    android.util.Log.i("KasaneAutomix", lastRampLog)
                }
                delay(AutomixTiming.RAMP_TICK_MS)
            }
        }
    }

    private var smartSignature: String? = null
    private var smartAnalyzedKey: Set<String> = emptySet()
    private var smartLastRankMs: Long = 0L
    private var prefetchKey: List<String>? = null
    private var lastTransitionTool: cord.kasane.music.automix.AutomixTools.TransitionTool? = null
    private var smartJob: kotlinx.coroutines.Job? = null
    @Volatile private var smartBackoffUntil = 0L

    private fun isSystemItem(item: MediaItem): Boolean {
        val extras = item.mediaMetadata.extras
        return extras?.getBoolean("automix", false) == true || extras?.getString("radioMode") == "radio"
    }

    /**
     * Smart Mix (docs/PRODUCT_SPEC.md, `SmartMixQueue`): when the current track, the mood or the mixing settings change, the head
     * of the system region of the upcoming queue becomes the best chain of picks and the rest keeps its order behind it. The
     * playing item and everything the listener queued stay untouched; the queue is edited in place with the shared edit plan.
     */
    private fun maintainSmartTail(current: MediaItem) {
        if (smartJob?.isActive == true || System.currentTimeMillis() < smartBackoffUntil) return
        val cfg = settings()
        val trigger = SmartMixQueue.trigger(current.mediaId, automix.signature(cfg))
        if (trigger == smartSignature) return
        val index = player.currentMediaItemIndex
        val upcoming = (index + 1 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        val slots = upcoming.map { SmartMixQueue.Slot(it.mediaId, isSystemItem(it)) }
        smartSignature = trigger
        smartAnalyzedKey = buildSet {
            if (app.analysisController.analysis(current.mediaId) != null) add(current.mediaId)
            upcoming.take(15).forEach { m -> if (app.analysisController.analysis(m.mediaId) != null) add(m.mediaId) }
        }
        smartLastRankMs = System.currentTimeMillis()
        val currentTrack = PlaybackService.mediaItemToTrack(current)
        val upcomingIds = upcoming.map { it.mediaId }
        smartJob = scope.launch {
            val now = System.currentTimeMillis()
            val artistById = buildMap {
                for (qIdx in 0 until player.mediaItemCount) {
                    val m = player.getMediaItemAt(qIdx)
                    m.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }?.let { put(m.mediaId, it) }
                }
            }
            val recent = mutableListOf<Triple<String, String, Long>>()
            app.profileManager.profile.value.recentPlays.forEach { (id, stamps) ->
                stamps.lastOrNull()?.let { ts -> recent += Triple(id, artistById[id].orEmpty(), now - ts) }
            }
            val userIds = slots.filter { !it.system }.map { it.id }.toSet()
            val exclude = setOf(current.mediaId) + userIds
            val queuedSystem = upcoming.filter { isSystemItem(it) }.map(PlaybackService::mediaItemToTrack)
            val picks = runCatching { automix.rankTail(currentTrack, cfg, recent, exclude, SmartMixQueue.LOOKAHEAD, queuedSystem,
                prefetchCandidates = userIds.size < SmartMixQueue.LOOKAHEAD) }.getOrDefault(emptyList())
            if (picks.isEmpty()) {
                smartBackoffUntil = System.currentTimeMillis() + 30_000
                smartSignature = null
                return@launch
            }
            withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                val i = player.currentMediaItemIndex
                val still = (i + 1 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
                if (player.currentMediaItem?.mediaId != current.mediaId || still != upcomingIds) { smartSignature = null; return@withContext }
                val desired = SmartMixQueue.merge(slots, picks.map { it.first.id }).map { it.id }
                val pickById = picks.mapIndexed { idx, pair ->
                    val prev = if (idx == 0) currentTrack else picks[idx - 1].first
                    pair.first.id to Triple(prev, pair.first, pair.second)
                }.toMap()
                val head = desired.take(userIds.size + SmartMixQueue.LOOKAHEAD).toSet()
                for (edit in SmartMixQueue.edits(upcomingIds, desired)) when (edit) {
                    is SmartMixQueue.Edit.Move -> player.moveMediaItem(i + 1 + edit.from, i + 1 + edit.to)
                    is SmartMixQueue.Edit.Remove -> player.removeMediaItem(i + 1 + edit.at)
                    is SmartMixQueue.Edit.Insert -> pickById[edit.id]?.let { (prev, track, scored) -> player.addMediaItem(i + 1 + edit.at, autoItem(prev, track, scored)) }
                }
                android.util.Log.i("KasaneAutomix", "smart tail head=${picks.size} of ${desired.size} upcoming | ${automix.lastPickLog}")
            }
        }
    }

    /** Smart Mix continuation: pick once per queue-end boundary, append past the manual queue. */
    private fun smartPick(current: MediaItem) {
        // Keyed by queue position, not just track id: in small libraries the same track ends
        // the queue again and again (live-caught stall — the id-keyed guard blocked every
        // re-pick and the chain starved after one lap). The queue only grows, so a positional
        // key fires exactly once per end-of-queue instance and never twice for the same one
        // (the look-ahead and the playing-window calls share a count).
        val key = "end:${player.mediaItemCount}:${current.mediaId}"
        if (!smartPickedFor.add(key)) return
        val currentTrack = PlaybackService.mediaItemToTrack(current)
        scope.launch {
            val now = System.currentTimeMillis()
            val recent = mutableListOf<Triple<String, String, Long>>()
            app.profileManager.profile.value.recentPlays.forEach { (id, stamps) ->
                stamps.lastOrNull()?.let { ts ->
                    val artist = (0 until player.mediaItemCount)
                        .map { player.getMediaItemAt(it) }.firstOrNull { it.mediaId == id }
                        ?.mediaMetadata?.artist?.toString() ?: ""
                    recent += Triple(id, artist, now - ts)
                }
            }
            // Hard-exclude only what is still ahead in the queue — replaying what is already
            // queued is a bug, but what already PLAYED is the diversity penalty's job; counting
            // it here starved a 7-track library to "no candidate" within minutes (live-caught).
            val cur = player.currentMediaItemIndex.coerceAtLeast(0)
            val queued = (cur until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
            // Session mood is read at pick time, not cached: the user's manual override
            // steers the very next pick — the spec-honest immediate effect. What is already
            // queued (manually or by earlier picks) is never retrofitted.
            val session = app.profileManager.sessionMood.value
            val result = automix.pickNext(currentTrack, settings(), recent, queued,
                targetMood = session.vector.takeIf { it.confidence > 0f },
                targetManual = session.mode == cord.kasane.music.profile.MoodMode.MANUAL)
            if (result == null) {
                android.util.Log.i("KasaneAutomix", "smart mix: no candidate — queue ends honestly")
                return@launch
            }
            val (track, scored) = result
            val item = autoItem(currentTrack, track, scored)
            player.addMediaItem(item)
            android.util.Log.i("KasaneAutomix", "smart mix appended ${track.id} \"${track.title}\" score=%.2f moodMode=${session.mode}".format(scored.score))
        }
    }

    /** The queue entry for a Smart Mix pick, with the explainability the queue UI shows (tool, % match, BPM). */
    private fun autoItem(currentTrack: Track, track: Track, scored: ScoredCandidate): MediaItem {
        // Explainability outward (spec: tool + % match available to the queue UI): the plan
            // is pair-specific and computable right now — the pick knows both sides. An unanalyzed
            // side honestly degrades to the plain crossfade, which is exactly what will execute.
            val cfg = settings()
            val (outA, inA) = automix.honestAnalyses(currentTrack.id, track.id, currentTrack.durationSeconds)
            val fadeSec = if (cfg.mode == MixMode.SMART_MIX) {
                cord.kasane.music.automix.AutomixEngine.autoFadeSec(outA, inA, currentTrack.durationSeconds)
            } else cfg.crossfadeSec
            val pts = automix.pointsFor(currentTrack.id, track.id, fadeSec)
            val plan = cord.kasane.music.automix.AutomixTools.planExecution(outA, inA, pts)
            // Never fight the user's radio machinery — the pick appends past everything and is
            // marked so the queue can honestly show it was chosen, not asked for.
            val pickPct = cord.kasane.music.automix.AutomixTools.measuredMatchPercent(outA, inA, scored.score)
            AutomixLiveBadgeBus.byMediaId[track.id] = cord.kasane.music.automix.AutomixTools.buildQueueTransitionInfo(
                outA = outA,
                inA = inA,
                plan = plan,
                matchPercent = pickPct,
                autoAdded = true,
                mode = cfg.mode,
                vibe = cfg.vibe,
                fadeSec = fadeSec,
            )
            val item = PlaybackService.trackToMediaItem(track).buildUpon()
                .setMediaMetadata(PlaybackService.trackToMediaItem(track).mediaMetadata.buildUpon()
                    .setExtras(android.os.Bundle(PlaybackService.trackToMediaItem(track).mediaMetadata.extras ?: android.os.Bundle()).apply {
                        putBoolean("automix", true)
                        putString("mixTool", plan.tool.name)
                        if (pickPct != null) putFloat("mixMatch", scored.score.toFloat())
                        inA?.bpm?.takeIf { it > 0f }?.let { putInt("mixBpm", kotlin.math.round(it).toInt()) }
                    }).build())
                .build()
        return item
    }
}
