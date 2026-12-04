package cord.kasane.music.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import cord.kasane.music.KasaneApplication
import cord.kasane.music.automix.AutomixTiming
import cord.kasane.music.automix.MixMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Android stage-2 automix (spec §4): overlapping transitions on Media3.
 *
 * Media3 plays one timeline position per player, so true overlap means a second ExoPlayer —
 * the standby — mirroring the desktop's two-mpv OverlapEngine. The design avoids every
 * timeline mutation and every audible artifact by construction:
 *
 *  - priming: when the outgoing track approaches the fade start, the standby resolves,
 *    prepares and pre-rolls paused at the incoming track's intro point
 *  - fade start: standby plays; an equal-power ramp (cos/sin, [AutomixTiming.rampFactors])
 *    drives the main player's volume down and the standby's up over the fade length —
 *    the ramp writes the MAIN player's volume, so at fade end the outgoing is silent
 *  - the outgoing then keeps playing muted until its natural EOF — the main player's own
 *    advance enters the incoming item AT MUTED VOLUME: no position-0 artifact is audible
 *    even before the handoff lands, and any resolution stall is covered because the
 *    standby is the one actually audible
 *  - handoff: on the automatic EOF transition the main player seeks onto the standby's
 *    LIVE position ([AutomixTiming.handoffPositionMs]); the standby is stopped only when
 *    the main player reports READY — then the main volume is restored. No doubling, no gap.
 *  - manual skip/seek mid-overlap is a clean cancel: standby dies, volume restores, the
 *    incoming track starts from its true beginning — exactly what a plain skip means.
 *
 * GAPLESS needs no machinery on Media3: consecutive same-format timeline items already play
 * gaplessly — the honest platform truth, documented in the matrix.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AutomixController(
    private val app: KasaneApplication,
    private val player: ExoPlayer,
    private val scope: CoroutineScope,
    private val automix: AndroidAutomix,
    private val standbyFactory: () -> ExoPlayer,
) {
    private var standby: ExoPlayer? = null
    private var rampJob: Job? = null
    private var handoffJob: Job? = null
    private var watcherJob: Job? = null

    /** Boundary state — keyed by the outgoing media id + window pairing so every boundary
     *  primes/fades exactly once even when the watcher ticks hundreds of times over it. */
    private var primedFor: String? = null
    private var fadeStartedFor: String? = null
    private var overlapOutgoing: String? = null
    private var overlapIncomingIndex: Int = -1
    private var userVolumeAtFade: Float = 1f
    private var fadeStartRealtimeMs: Long = 0L
    private var fadeSecActive: Double = 0.0
    private val smartPickedFor = mutableSetOf<String>()

    /** The volume the user actually chose, while an overlap is ramping the real player volume.
     *  Null outside overlaps — persistence reads this so a crash mid-fade never restores a
     *  partially faded volume as the user's preference. */
    fun userVolumeDuringOverlap(): Float? =
        if (overlapOutgoing != null) userVolumeAtFade else null

    /** Observability for verification: last transition decisions and live ramp samples. */
    @Volatile var lastDecisionLog: String = ""
        private set
    @Volatile var lastRampLog: String = ""
        private set

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val outgoing = overlapOutgoing ?: return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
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
                    player.seekTo(target)
                    // Restore synchronously, not in the job: the next boundary's fade can start
                    // within milliseconds on short chained tracks, and it must never capture
                    // the ramped-down residue as the user's volume (live-caught: userVol=6e-17).
                    player.volume = userVolumeAtFade
                    val released = sb
                    handoffJob = scope.launch {
                        // Standby stays audible until the main player is truly rendering the
                        // incoming item — a resolution/buffer stall never becomes a gap.
                        var waited = 0L
                        while (isActive && waited < 8000) {
                            val st = player.playbackState
                            // READY means truly rendering; ENDED/IDLE mean the tail finished
                            // or the seek degenerated — holding the standby any longer helps no one.
                            if (st == Player.STATE_READY || st == Player.STATE_ENDED || st == Player.STATE_IDLE) break
                            delay(50); waited += 50
                        }
                        runCatching { released.stop(); released.release() }
                        android.util.Log.i("KasaneAutomix", "handoff complete volume restored=${userVolumeAtFade} waited=${waited}ms")
                    }
                } else {
                    player.volume = userVolumeAtFade
                }
                clearOverlap()
            } else {
                // Manual skip/seek/track change mid-overlap: clean cancel, honest restart.
                cancelOverlap("manual transition reason=$reason")
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && overlapOutgoing != null)
                cancelOverlap("user seek")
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
        if (overlapOutgoing != null || standby != null)
            android.util.Log.i("KasaneAutomix", "overlap cancelled: $why")
        rampJob?.cancel(); handoffJob?.cancel()
        standby?.let { runCatching { it.stop(); it.release() } }
        standby = null
        if (overlapOutgoing != null) player.volume = userVolumeAtFade
        clearOverlap()
    }

    private fun clearOverlap() {
        overlapOutgoing = null; overlapIncomingIndex = -1
        primedFor = null; fadeStartedFor = null
    }

    private fun settings() = app.settings.automixSettings()

    private fun tick() {
        val mode = settings().mode
        if (mode == MixMode.OFF || mode == MixMode.GAPLESS) {
            // GAPLESS is native Media3 timeline behavior — nothing to schedule, nothing to fake.
            if (overlapOutgoing != null) cancelOverlap("mode off")
            return
        }
        if (!player.isPlaying || player.mediaItemCount == 0) return
        val current = player.currentMediaItem ?: return
        val durationMs = player.duration
        if (durationMs <= 0) return

        // Smart Mix: the queue runs out — the engine picks what continues it. Once per boundary.
        val timeline = player.currentTimeline
        val nextIndex = timeline.getNextWindowIndex(
            player.currentMediaItemIndex, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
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

        val boundaryKey = "${current.mediaId}->$nextIndex"
        val incoming = player.getMediaItemAt(nextIndex)
        val incomingTrack = PlaybackService.mediaItemToTrack(incoming)
        val outgoingTrack = PlaybackService.mediaItemToTrack(current)
        val fadeSec = settings().crossfadeSec

        // Transition geometry: AUTOMIX/SMART_MIX read structure; CROSSFADE is honest fallback.
        val points = if (mode == MixMode.CROSSFADE)
            cord.kasane.music.automix.TransitionPoints(
                outroStartSec = (durationMs / 1000.0) - fadeSec - 0.25, introStartSec = 0.0,
                fadeSec = fadeSec, structureBased = false, reason = "crossfade mode — uniform time geometry")
        else automix.pointsFor(outgoingTrack.id, incomingTrack.id, fadeSec, durationMs / 1000.0)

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
            points.outroStartSec, points.introStartSec, fadeSec, durationMs / 1000.0) ?: return
        val positionSec = player.currentPosition / 1000.0

        if (positionSec >= schedule.primeAtSec && primedFor != boundaryKey && fadeStartedFor != boundaryKey) {
            primedFor = boundaryKey
            primeStandby(incoming, schedule.introStartSec)
            lastDecisionLog = "primed $boundaryKey outro=%.1f intro=%.1f fade=%.1fs structure=${points.structureBased} (${points.reason})".format(
                points.outroStartSec, points.introStartSec, fadeSec)
            android.util.Log.i("KasaneAutomix", lastDecisionLog)
        }

        if (positionSec >= schedule.fadeStartSec && fadeStartedFor != boundaryKey && primedFor == boundaryKey) {
            fadeStartedFor = boundaryKey
            beginFade(boundaryKey, nextIndex, schedule)
        }
    }

    private fun primeStandby(incoming: MediaItem, introStartSec: Double) {
        runCatching { standby?.release() }
        val sb = standbyFactory()
        sb.volume = 0f
        sb.setMediaItem(incoming)
        sb.seekTo((introStartSec * 1000).toLong())
        sb.prepare()
        sb.playWhenReady = false
        standby = sb
    }

    private fun beginFade(boundaryKey: String, incomingIndex: Int, schedule: AutomixTiming.Schedule) {
        val sb = standby ?: return
        overlapOutgoing = boundaryKey.substringBefore("->")
        overlapIncomingIndex = incomingIndex
        userVolumeAtFade = player.volume
        fadeSecActive = schedule.fadeSec
        fadeStartRealtimeMs = System.currentTimeMillis()
        sb.playWhenReady = true
        android.util.Log.i("KasaneAutomix", "fade start $boundaryKey fade=${schedule.fadeSec}s userVol=$userVolumeAtFade")
        rampJob = scope.launch {
            while (isActive) {
                val elapsed = (System.currentTimeMillis() - fadeStartRealtimeMs) / 1000.0
                val t = (elapsed / schedule.fadeSec).coerceIn(0.0, 1.0)
                val (outF, inF) = AutomixTiming.rampFactors(t)
                player.volume = userVolumeAtFade * outF.toFloat()
                sb.volume = userVolumeAtFade * inF.toFloat()
                if (t >= 1.0) {
                    lastRampLog = "ramp complete out=%.2f in=%.2f after %.1fs".format(outF, inF, elapsed)
                    android.util.Log.i("KasaneAutomix", lastRampLog)
                    break
                }
                if ((elapsed * 10).toInt() % 10 == 0) {  // ~1Hz observability sample
                    lastRampLog = "ramp t=%.2f out=%.2f in=%.2f".format(t, outF, inF)
                    android.util.Log.i("KasaneAutomix", lastRampLog)
                }
                delay(AutomixTiming.RAMP_TICK_MS)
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
            // Never fight the user's radio machinery — the pick appends past everything and is
            // marked so the queue can honestly show it was chosen, not asked for.
            val item = PlaybackService.trackToMediaItem(track).buildUpon()
                .setMediaMetadata(PlaybackService.trackToMediaItem(track).mediaMetadata.buildUpon()
                    .setExtras(android.os.Bundle(PlaybackService.trackToMediaItem(track).mediaMetadata.extras ?: android.os.Bundle()).apply {
                        putBoolean("automix", true)
                    }).build())
                .build()
            player.addMediaItem(item)
            android.util.Log.i("KasaneAutomix", "smart mix appended ${track.id} \"${track.title}\" score=%.2f moodMode=${session.mode}".format(scored.score))
        }
    }
}
