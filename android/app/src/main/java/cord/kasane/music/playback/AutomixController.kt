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
    private var watcherJob: Job? = null
    private var internalSeekDepth = 0
    val isInternalHandoff: Boolean get() = internalSeekDepth > 0
    private var handoffStandby: ExoPlayer? = null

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
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || internalSeekDepth > 0) {
                // The natural EOF advance during an overlap — the handoff moment.
                val sb = standby
                if (sb != null) {
                    // Clamp inside the incoming item: an overlap that consumed the whole
                    // (short) incoming track must not seek past EOF — that ends the queue
                    // outright instead of letting the tail finish and the chain continue.
                    val raw = AutomixTiming.handoffPositionMs(sb.currentPosition)
                    val incomingDur = player.duration
                    val target = if (incomingDur > 400) raw.coerceAtMost(incomingDur - 200) else raw
                    android.util.Log.i("KasaneAutomix", "handoff outgoing=$outgoing seek=${target}ms standbyPos=${sb.currentPosition} dur=${incomingDur}ms")
                    // The ramp belongs to the outgoing pair — once the EOF transition fires it
                    // must die first: otherwise it keeps ticking after the restore and writes
                    // the main volume back down toward zero on the INCOMING track (live-caught:
                    // "ramp complete out=0,00" lines landing after the handoff).
                    rampJob?.cancel()
                    internalSeekDepth++
                    try { player.seekTo(target) } finally { internalSeekDepth-- }
                    // Tempo-release: the overlap ran with the incoming deck stretched onto the
                    // outgoing groove; snapping back to 1.0 mid-track is an audible pitch-corrected
                    // jump, so the main player inherits the ratio and glides back over ~5s.
                    val syncedSpeed = activePlan?.takeIf { it.tempoSynced }?.incomingSpeed ?: 1f
                    if (syncedSpeed != 1f) {
                        player.setPlaybackSpeed(syncedSpeed)
                        scope.launch {
                            val steps = 20
                            for (i in 1..steps) {
                                delay(250)
                                if (!player.isPlaying) break
                                player.setPlaybackSpeed((syncedSpeed + (1f - syncedSpeed) * i / steps))
                            }
                            player.setPlaybackSpeed(1f)
                        }
                    }
                    // Continuity handoff: the incoming deck is ALREADY audible on the standby at
                    // lastInFraction of the user volume — a fade completed healthy means 1.0, a
                    // mid-fade EOF means a partial level. The main player inherits exactly that
                    // level (never a dip to zero, which punches a hole; never an instant jump to
                    // full, which slams the loudness) and glides to full over a short settle.
                    val inFr = lastInFraction.coerceIn(0f, 1f)
                    // Keep the already audible copy alone until the main decoder advances.
                    player.volume = 0f
                    val released = sb
                    standby = null
                    handoffStandby = released
                    mainDsp.gainTarget = activePlan?.incomingGain ?: 1f
                    handoffJob = scope.launch {
                        // Standby stays audible until the main player is truly rendering the
                        // incoming item — a resolution/buffer stall never becomes a gap.
                        var waited = 0L
                        val initialPosition = player.currentPosition
                        while (isActive && waited < 8000) {
                            released.playWhenReady = player.playWhenReady
                            val st = player.playbackState
                            // READY alone does not establish progress after the handoff seek.
                            if ((st == Player.STATE_READY && player.currentPosition > initialPosition + 40) ||
                                st == Player.STATE_ENDED || st == Player.STATE_IDLE) break
                            delay(50); waited += 50
                        }
                        // Main is rendering: the standby copy bows out over the same short window
                        // the main volume glides to full — two aligned copies never sum harshly
                        // because their levels move in opposite directions.
                        val startIn = inFr
                        val steps = 8
                        for (i in 1..steps) {
                            val f = i / steps.toFloat()
                            player.volume = userVolumeAtFade * f
                            released.volume = userVolumeAtFade * inFr * (1f - f)
                            delay(50)
                        }
                        player.volume = userVolumeAtFade
                        runCatching { released.stop(); released.release() }
                        handoffStandby = null
                        android.util.Log.i("KasaneAutomix", "handoff complete volume restored=${userVolumeAtFade} waited=${waited}ms inFrom=%.2f".format(startIn))
                    }
                } else {
                    player.volume = userVolumeAtFade
                }
                activePlan?.let { lastPlan = it }
                activePlan = null
                clearOverlap()
            } else {
                // Manual skip/seek/track change mid-overlap: clean cancel, honest restart.
                if (player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f)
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

    fun start() {
        player.addListener(listener)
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
        cancelOverlap("service stop")
        player.removeListener(listener)
    }

    private fun cancelOverlap(why: String) {
        val wasMixing = overlapOutgoing != null || handoffStandby != null
        if (overlapOutgoing != null || standby != null)
            android.util.Log.i("KasaneAutomix", "overlap cancelled: $why")
        rampJob?.cancel(); handoffJob?.cancel()
        standby?.let { runCatching { it.stop(); it.release() } }
        standby = null
        handoffStandby?.let { runCatching { it.stop(); it.release() } }
        handoffStandby = null
        if (wasMixing) player.volume = userVolumeAtFade
        handoffJob = null
        standbyDsp?.gainTarget = 1f
        mainDsp.echoMix = 0f
        mainDsp.inputEngaged = false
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
            val ahead = (i + 1 until minOf(player.mediaItemCount, i + 4)).map { PlaybackService.mediaItemToTrack(player.getMediaItemAt(it)) }
            val key = listOf(current.mediaId) + ahead.map { it.id }
            if (key != prefetchKey) { prefetchKey = key; automix.prefetchAnalysis(ahead) }
        }
        // Automix never reorders the queue; Smart Mix maintains only its own system-generated tail.
        if (mode == MixMode.SMART_MIX && standby == null && !player.shuffleModeEnabled) maintainSmartTail(current)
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
        val fadeSec = settings().crossfadeSec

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

        val schedule = AutomixTiming.schedule(
            points.outroStartSec, points.introStartSec, fadeSec, durationMs / 1000.0)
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
                android.util.Log.i("KasaneAutomix", "toolStats session: crossfade=${toolCounts[cord.kasane.music.automix.AutomixTools.TransitionTool.CROSSFADE] ?: 0} " +
                    "beat_cut=${toolCounts[cord.kasane.music.automix.AutomixTools.TransitionTool.BEAT_CUT] ?: 0} " +
                    "echo_out=${toolCounts[cord.kasane.music.automix.AutomixTools.TransitionTool.ECHO_OUT] ?: 0} " +
                    "transitions=$explainedCount unanalyzedOut=$unanalyzedOutCount unanalyzedIn=$unanalyzedInCount")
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
            cord.kasane.music.automix.TransitionPoints(0.0, 0.0, schedule.fadeSec, false, "no plan"))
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
            while (isActive) {
                sb.playWhenReady = player.playWhenReady
                val position = sb.currentPosition
                if (player.playWhenReady && sb.isPlaying)
                    elapsed += (position - previousPosition).coerceAtLeast(0) / 1000.0 / plan.incomingSpeed
                previousPosition = position
                val t = (elapsed / schedule.fadeSec).coerceIn(0.0, 1.0)
                val outF = cord.kasane.music.automix.AutomixTools.gainOut(plan.tool, elapsed, schedule.fadeSec)
                val inF = cord.kasane.music.automix.AutomixTools.gainIn(plan.tool, elapsed, schedule.fadeSec)
                val old = player.currentMediaItem?.let(PlaybackService::mediaItemToTrack)
                val next = player.getMediaItemAt(incomingIndex).let(PlaybackService::mediaItemToTrack)
                if (old != null) AutomixLiveBadgeBus.transition = cord.kasane.music.automix.LiveTransition(old, next, t.toFloat())
                player.volume = (userVolumeAtFade * outF).toFloat()
                sb.volume = (userVolumeAtFade * inF).toFloat()
                lastInFraction = inF.toFloat()
                // loudness scalar rides the fade: neutral at the start, full correction by the end
                standbyDsp?.gainTarget = 1f + (plan.incomingGain - 1f) * t.toFloat()
                if (t >= 1.0) {
                    lastRampLog = "ramp complete tool=${plan.tool} out=%.2f in=%.2f after %.1fs".format(outF, inF, elapsed)
                    android.util.Log.i("KasaneAutomix", lastRampLog)
                    val echoPlan = plan.echo
                    if (echoPlan != null) {
                        // close the input — the tail keeps ringing through feedback alone,
                        // then decays below audibility inside ~8 beats (feedback^8 < -50dB)
                        mainDsp.inputEngaged = false
                        scope.launch {
                            delay((echoPlan.delayMs * 8).toLong().coerceAtMost(6000))
                            if (mainDsp.echoMix == echoPlan.mix) mainDsp.echoMix = 0f
                        }
                    }
                    if (player.currentMediaItem?.mediaId == overlapOutgoing &&
                        incomingIndex in 0 until player.mediaItemCount) {
                        internalSeekDepth++
                        try { player.seekTo(incomingIndex, sb.currentPosition.coerceAtLeast(0)) }
                        finally { internalSeekDepth-- }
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
    private var prefetchKey: List<String>? = null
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
        val currentTrack = PlaybackService.mediaItemToTrack(current)
        val upcomingIds = upcoming.map { it.mediaId }
        smartJob = scope.launch {
            val now = System.currentTimeMillis()
            val recent = mutableListOf<Triple<String, String, Long>>()
            app.profileManager.profile.value.recentPlays.forEach { (id, stamps) ->
                stamps.lastOrNull()?.let { ts -> recent += Triple(id, "", now - ts) }
            }
            val userIds = slots.filter { !it.system }.map { it.id }.toSet()
            val exclude = (0..index).map { player.getMediaItemAt(it).mediaId }.toSet() + userIds
            val queuedSystem = upcoming.filter { isSystemItem(it) }.map(PlaybackService::mediaItemToTrack)
            val picks = runCatching { automix.rankTail(currentTrack, cfg, recent, exclude, SmartMixQueue.LOOKAHEAD, queuedSystem) }.getOrDefault(emptyList())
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
                val pickById = picks.associate { it.first.id to it }
                val head = desired.take(userIds.size + SmartMixQueue.LOOKAHEAD).toSet()
                for (edit in SmartMixQueue.edits(upcomingIds, desired)) when (edit) {
                    is SmartMixQueue.Edit.Move -> player.moveMediaItem(i + 1 + edit.from, i + 1 + edit.to)
                    is SmartMixQueue.Edit.Remove -> player.removeMediaItem(i + 1 + edit.at)
                    is SmartMixQueue.Edit.Insert -> pickById[edit.id]?.let { (track, scored) -> player.addMediaItem(i + 1 + edit.at, autoItem(currentTrack, track, scored)) }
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
            val fadeSec = settings().crossfadeSec
            val pts = automix.pointsFor(currentTrack.id, track.id, fadeSec)
            val (outA, inA) = automix.honestAnalyses(currentTrack.id, track.id)
            val plan = cord.kasane.music.automix.AutomixTools.planExecution(outA, inA, pts)
            // Never fight the user's radio machinery — the pick appends past everything and is
            // marked so the queue can honestly show it was chosen, not asked for.
            val cfg = settings()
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
