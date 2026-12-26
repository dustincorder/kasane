package cord.kasane.desktop.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.sin

/**
 * Two mpv decks with user-volume-preserving transition envelopes. A tagged prepared run
 * is promoted at fade completion (or natural outgoing EOF) without resolving/reloading its
 * stream. Promotion emits TransitionComplete; the queue owner adopts the live position.
 * Untagged URL-based load promotion remains for explicit legacy callers.
 *
 * Deck collectors verify instance identity, so a retired deck cannot overwrite active status.
 * Pause freezes the ramp; seek cancels preparation and restores the active deck. EQ filters
 * are named separately from transition echo so bypass does not remove unrelated processing.
 */
class OverlapEngine(
    private val audioOutput: String? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /** Instance factory — real mpv in the app, fakes in tests. Internal, not part of the API. */
    internal val instanceFactory: (String?) -> AudioEngine = { MpvEngine(it) },
) : AudioEngine {

    private inner class Instance(val engine: AudioEngine) {
        @Volatile var url: String? = null
        var identity: String? = null
        @Volatile var fadeFactor: Double = 1.0
        /** Loudness-normalization linear gain for the transition — multiplies the user level
         *  alongside the ramp factor. Reset on every load: normalization is per-transition. */
        @Volatile var gainLinear: Double = 1.0
        var speed: Double = 1.0
        @Volatile var targetGainLinear: Double = 1.0
        @Volatile var echoActive: Boolean = false
    }

    @Volatile private var active = Instance(instanceFactory(audioOutput))
    @Volatile private var standby: Instance? = null
    private var rampJob: Job? = null
    private var tempoReleaseJob: Job? = null
    private var gainReleaseJob: Job? = null
    @Volatile private var paused = true
    private var rampOutgoing: Instance? = null
    private var rampIncoming: Instance? = null
    @Volatile var transitionProgress: Float? = null
        private set
    @Volatile private var userVolumePercent: Double = 100.0
    @Volatile private var closed = false

    private val _status = MutableStateFlow(AudioEngine.Status())
    override val status: StateFlow<AudioEngine.Status> = _status.asStateFlow()
    private val _events = MutableSharedFlow<AudioEngine.Event>(extraBufferCapacity = 16)
    override val events: SharedFlow<AudioEngine.Event> = _events.asSharedFlow()

    /** Observability for verification: volume commands actually sent, per instance role. */
    @Volatile var lastRampLog: String = ""
        private set

    private var statusJob: Job? = null
    private var eventsJob: Job? = null

    init {
        rebind(active)
    }

    /** Re-point forwarding after a flip: exactly one collector pair at a time — a stale
     *  collector on the outgoing instance would keep writing its dying (idle, stopped)
     *  status over the incoming track's, wedging isPlaying false after every transition. */
    private fun rebind(inst: Instance) {
        statusJob?.cancel()
        eventsJob?.cancel()
        statusJob = scope.launch {
            inst.engine.status.collect { s ->
                synchronized(this@OverlapEngine) {
                    if (!closed && active === inst) _status.value = s.copy(volume = userVolumePercent)
                }
            }
        }
        eventsJob = scope.launch {
            inst.engine.events.collect { e ->
                synchronized(this@OverlapEngine) {
                    if (!closed && active === inst) {
                        val prepared = standby
                        if (e == AudioEngine.Event.Ended && prepared?.identity != null &&
                            !prepared.engine.status.value.buffering && !prepared.engine.status.value.idle) {
                            finishPrepared(prepared)
                        } else _events.tryEmit(e)
                    }
                }
            }
        }
    }

    /**
     * mpv's `volume` property is strictly cubic (amplitude = (vol/100)^3, measured in PCM on mpv 0.40).
     * Taking the cube root of our linear transition gain keeps equal-power crossfades flat at -3 dB
     * instead of punching a -9 dB hole or blowing past user volume on loud->quiet transitions.
     */
    private fun applyVolume(inst: Instance) {
        val linear = (inst.fadeFactor * inst.gainLinear).coerceAtLeast(0.0)
        val mpvVol = (userVolumePercent * kotlin.math.cbrt(linear)).coerceIn(0.0, 100.0)
        inst.engine.setVolume(mpvVol)
    }

    /** Observability for verification: the DSP commands actually sent, per transition. */
    @Volatile var lastDspLog: String = ""
        private set

    /**
     * Echo-out on the OUTGOING deck: mpv `aecho` with the tempo-synced delay/feedback —
     * the tail recirculates while the volume ramp carries it out, so the exit keeps its
     * rhythm instead of clamping shut. mpv applies af at runtime without a reload —
     * the control granularity (whole-filter add/remove, no per-sample envelopes) is the
     * documented limit of the mpv path: within it, this is the faithful execution.
     */
    fun applyEchoOut(delayMs: Int, feedback: Double) {
        active.echoActive = true
        active.engine.command("af", "add", "@kasane-echo:lavfi=[aecho=0.95:0.85:$delayMs:$feedback]")
        lastDspLog = "echo-out aecho=${delayMs}ms/${"%.2f".format(feedback)} on outgoing"
    }

    /**
     * Smooth sample-accurate DJ filter sweeps executed inside mpv's audio thread via FFmpeg
     * `asendcmd` at stream PTS timestamps (verified in PCM on mpv 0.40 / FFmpeg 7.1.6).
     * Both decks enter at their musical starting state with zero brickwall reload clicks.
     */
    fun applyTransitionEq(
        tool: cord.kasane.music.automix.AutomixTools.TransitionTool,
        vocalDucking: Boolean,
        fadeSec: Double = 4.0,
        handoffFraction: Float = 0.5f,
        outgoingStartPtsSec: Double = active.engine.status.value.positionSec,
        incomingStartPtsSec: Double = standby?.engine?.status?.value?.positionSec ?: 0.0,
        energyLift: Boolean = true,
    ) {
        active.engine.command("af", "remove", "@kasane-mix-eq")
        standby?.engine?.command("af", "remove", "@kasane-mix-eq")
        val outGraph = buildTransitionLavfi(
            outgoing = true, tool = tool, vocalDucking = vocalDucking,
            startPtsSec = outgoingStartPtsSec, fadeSec = fadeSec, handoffFraction = handoffFraction,
            energyLift = energyLift,
        )
        val inGraph = buildTransitionLavfi(
            outgoing = false, tool = tool, vocalDucking = vocalDucking,
            startPtsSec = incomingStartPtsSec, fadeSec = fadeSec, handoffFraction = handoffFraction,
            energyLift = energyLift,
        )
        if (outGraph != null) active.engine.command("af", "add", "@kasane-mix-eq:$outGraph")
        if (inGraph != null) standby?.engine?.command("af", "add", "@kasane-mix-eq:$inGraph")
        lastDspLog = "${tool.name.lowercase()} asendcmd lift=$energyLift out=${outGraph != null} in=${inGraph != null} fade=${"%.2f".format(java.util.Locale.US, fadeSec)}s"
    }

    /** Bidirectional tempo-sync on the OUTGOING deck (Sona `computeTempoSyncRatios`). */
    fun applyOutgoingTempoSync(ratio: Double) {
        active.speed = ratio
        active.engine.setProperty("speed", ratio)
        lastDspLog += " | out-sync speed=${"%.3f".format(java.util.Locale.US, ratio)}"
    }

    /**
     * Tempo-sync on the INCOMING deck: mpv `speed` with pitch correction. rubberband IS
     * present in the system mpv (verified 0.42) but is NOT used — it must sit in the chain
     * before playback starts and reallocating it mid-prime costs a decoder reinit; mpv's
     * default pitch correction (scaletempo2 in 0.42) covers the ±6% window inaudibly for
     * mixed music. Honest quality note in the matrix.
     */
    fun applyTempoSync(ratio: Double) {
        // NO manual scaletempo af: mpv's default pitch correction auto-inserts it when speed
        // departs from 1.0 — a second manual insertion would double-compensate the tempo.
        standby?.let { it.speed = ratio; it.engine.setProperty("speed", ratio) }
        lastDspLog += " | tempo-sync speed=${"%.3f".format(ratio)} on incoming"
    }

    /** Loudness normalization for the transition: starts matched on incoming, clamps boost to +2 dB
     *  so quiet incoming tracks never blast, and settles boosts back to unity before mix end. */
    fun applyIncomingGain(gainDb: Double) {
        standby?.let {
            val clampedDb = gainDb.coerceIn(-6.0, 2.0)
            it.targetGainLinear = Math.pow(10.0, clampedDb / 20.0).coerceIn(0.5, 1.26)
            it.gainLinear = it.targetGainLinear
            lastDspLog += " | loudness ${"%+.1f".format(java.util.Locale.US, clampedDb)}dB on incoming"
        }
    }

    private var equalizer = cord.kasane.music.audio.EqualizerSettings()
    @Synchronized
    fun setEqualizer(settings: cord.kasane.music.audio.EqualizerSettings) {
        val safe = settings.sanitized()
        if (safe == equalizer) return
        equalizer = safe
        applyEqualizer(active)
        standby?.let(::applyEqualizer)
    }
    private fun applyEqualizer(inst: Instance) {
        if (!equalizer.enabled) {
            inst.engine.command("af", "remove", "@kasane-eq")
            return
        }
        val filters = buildList {
            add("volume=${equalizer.effectivePreampDb}dB")
            equalizer.bandsDb.forEachIndexed { i, gain ->
                add("equalizer=f=${cord.kasane.music.audio.EqualizerSettings.frequencies[i]}:t=q:w=1.4:g=$gain")
            }
        }.joinToString(",")
        inst.engine.command("af", "add", "@kasane-eq:lavfi=[$filters]")
    }

    /** A cut-class transition: the fade grid compresses to a beat sliver — same machinery. */

    @Synchronized
    override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {
        val sb = standby
        if (sb != null && sb.url == url) {
            rampJob?.cancel()
            promote(sb, play)
            lastRampLog += "|flip-in-place"
            return
        }
        // Clean cancellation of anything mid-flight (manual skip, new context, error reload).
        rampJob?.cancel()
        tempoReleaseJob?.cancel()
        gainReleaseJob?.cancel()
        standby?.engine?.stop()
        standby?.engine?.close()
        standby = null
        rampOutgoing = null; rampIncoming = null; transitionProgress = null
        active.fadeFactor = 1.0
        active.gainLinear = 1.0
        active.targetGainLinear = 1.0
        active.echoActive = false
        active.speed = 1.0
        active.engine.setProperty("speed", 1.0)
        active.engine.command("af", "remove", "@kasane-echo")
        active.engine.command("af", "remove", "@kasane-mix-eq")
        paused = !play
        active.identity = null
        active.engine.load(url, userAgent, startSec, play)
        applyVolume(active)
        if (equalizer.enabled) applyEqualizer(active)
    }

    @Synchronized
    override fun setProperty(name: String, value: Double) {
        active.engine.setProperty(name, value)
    }

    @Synchronized
    override fun setPaused(paused: Boolean) {
        this.paused = paused
        active.engine.setPaused(paused)
        // A merely prepared deck must stay paused until the overlap actually begins.
        if (rampIncoming != null) rampIncoming?.engine?.setPaused(paused)
        if (rampOutgoing !== active) rampOutgoing?.engine?.setPaused(paused)
    }

    @Synchronized
    override fun seek(sec: Double) {
        // A seek is a manual repositioning — any prepared/ongoing overlap no longer matches the
        // timeline the points were computed for; cancel it cleanly.
        cancelOverlap()
        active.engine.seek(sec)
    }

    @Synchronized
    override fun setVolume(percent: Double) {
        userVolumePercent = percent.coerceIn(0.0, 100.0)
        applyVolume(active)
        standby?.let { applyVolume(it) }
    }

    @Synchronized
    override fun stop() = active.engine.stop()

    /**
     * Resolve-and-load stage of the transition: the incoming stream waits paused on the standby
     * instance at its mix-in point, so the overlap starts sample-ready, not network-bound.
     */
    @Synchronized
    fun prepareOverlap(url: String, userAgent: String?, startSec: Double, identity: String? = null) {
        val inst = standby ?: Instance(instanceFactory(audioOutput)).also { standby = it }
        inst.url = url
        inst.identity = identity
        inst.fadeFactor = 0.0
        inst.gainLinear = 1.0
        inst.targetGainLinear = 1.0
        inst.echoActive = false
        inst.speed = 1.0
        inst.engine.setProperty("speed", 1.0) // the previous tenant's tempo-sync never leaks
        inst.engine.load(url, userAgent, startSec, play = false)
        inst.engine.setVolume(0.0)
        applyEqualizer(inst)
    }

    /** Run audio envelopes against captured decks, then promote the tagged incoming run. */
    @Synchronized
    fun beginOverlap(
        fadeSec: Double,
        tool: cord.kasane.music.automix.AutomixTools.TransitionTool = cord.kasane.music.automix.AutomixTools.TransitionTool.CROSSFADE,
        handoffFraction: Float = 0.5f,
        outroStartSec: Double = -1.0,
        introStartSec: Double = 0.0,
        beatPeriodSec: Double = 0.0,
    ) {
        val sb = standby ?: return
        rampJob?.cancel()
        val out = active
        val inc = sb
        rampOutgoing = out; rampIncoming = inc; transitionProgress = 0f
        rampJob = scope.launch {
            inc.engine.setPaused(false)
            val safeFade = fadeSec.coerceAtLeast(0.1)
            val log = StringBuilder("ramp:")
            var elapsed = 0.0
            var lastWallNs = System.nanoTime()
            var lastPos = inc.engine.status.value.positionSec
            var stepCount = 0
            var lastBrakeSpeed = 1.0
            var nudging = false
            while (isActive && elapsed < safeFade) {
                while (paused || inc.engine.status.value.buffering || inc.engine.status.value.idle) {
                    delay(50)
                    lastWallNs = System.nanoTime()
                    lastPos = inc.engine.status.value.positionSec
                }
                delay(50)
                val nowNs = System.nanoTime()
                val wallDelta = ((nowNs - lastWallNs) / 1_000_000_000.0).coerceIn(0.0, 0.25)
                lastWallNs = nowNs
                val curPos = inc.engine.status.value.positionSec
                val posDelta = (curPos - lastPos).let { d -> if (d > 0.0 && d < 0.5) d / inc.speed else wallDelta }
                lastPos = curPos
                elapsed = (elapsed + posDelta).coerceAtMost(safeFade)
                val progress = (elapsed / safeFade).coerceIn(0.0, 1.0)
                synchronized(this@OverlapEngine) {
                    if (!isActive || rampIncoming !== inc) return@launch
                    // Closed-loop DJ jog-wheel phase nudge during the first 650ms of a beat-locked overlap.
                    if (outroStartSec >= 0.0 && beatPeriodSec in 0.25..1.2 &&
                        tool !in setOf(cord.kasane.music.automix.AutomixTools.TransitionTool.VINYL_BRAKE,
                            cord.kasane.music.automix.AutomixTools.TransitionTool.BEAT_CUT)
                    ) {
                        if (elapsed in 0.08..0.65) {
                            val outPos = out.engine.status.value.positionSec
                            val incPos = inc.engine.status.value.positionSec
                            if (outPos > outroStartSec && incPos > introStartSec) {
                                val expectedInc = introStartSec + (outPos - outroStartSec) * (inc.speed / out.speed.coerceAtLeast(0.5))
                                var err = incPos - expectedInc
                                while (err > beatPeriodSec * 0.5) err -= beatPeriodSec
                                while (err < -beatPeriodSec * 0.5) err += beatPeriodSec
                                if (kotlin.math.abs(err) in 0.020..0.35) {
                                    inc.engine.setProperty("speed", (inc.speed * (1.0 - err * 1.1)).coerceIn(0.90, 1.10))
                                    nudging = true
                                } else if (nudging) {
                                    inc.engine.setProperty("speed", inc.speed)
                                    nudging = false
                                }
                            }
                        } else if (nudging) {
                            inc.engine.setProperty("speed", inc.speed)
                            nudging = false
                        }
                    }
                    if (tool == cord.kasane.music.automix.AutomixTools.TransitionTool.VINYL_BRAKE && progress >= 0.55) {
                        val brakeSpeed = (1.0 - ((progress - 0.55) / 0.45).coerceIn(0.0, 1.0) * 0.55).coerceIn(0.45, 1.0)
                        if (kotlin.math.abs(brakeSpeed - lastBrakeSpeed) >= 0.03) {
                            out.engine.setProperty("speed", brakeSpeed)
                            lastBrakeSpeed = brakeSpeed
                        }
                    }
                    out.fadeFactor = cord.kasane.music.automix.AutomixTools.gainOut(tool, elapsed, safeFade, handoffFraction)
                    inc.fadeFactor = cord.kasane.music.automix.AutomixTools.gainIn(tool, elapsed, safeFade, handoffFraction)
                    inc.gainLinear = if (inc.targetGainLinear > 1.0) {
                        // Gentle boost starts matched at t=0 and settles smoothly back to 1.0 BEFORE mix end.
                        val rel = ((progress - 0.30) / 0.70).coerceIn(0.0, 1.0)
                        inc.targetGainLinear + (1.0 - inc.targetGainLinear) * rel
                    } else {
                        // Attenuation holds through the overlap so a louder incoming track never jumps.
                        inc.targetGainLinear
                    }
                    applyVolume(out)
                    applyVolume(inc)
                    transitionProgress = progress.toFloat()
                    if (stepCount % 5 == 0)
                        log.append("${"%.2f".format(out.fadeFactor)}/${"%.2f".format(inc.fadeFactor)} ")
                    stepCount++
                }
            }
            log.append("end=0.00/1.00")
            if (standby === inc && active === out && inc.identity != null) finishPrepared(inc)
            synchronized(this@OverlapEngine) {
                if (rampIncoming === inc) {
                    rampOutgoing = null; rampIncoming = null; transitionProgress = null
                }
                lastRampLog = log.toString()
            }
        }
    }

    /** Promote by the prepared run token, never by a freshly resolved signed URL. */
    private fun promote(incoming: Instance, play: Boolean) {
        rampJob?.cancel()
        rampOutgoing = null
        rampIncoming = null
        transitionProgress = null
        val outgoing = active
        active = incoming; standby = null
        active.fadeFactor = 1.0
        active.engine.command("af", "remove", "@kasane-mix-eq")
        if (active.gainLinear >= 0.99) {
            active.gainLinear = 1.0
            active.targetGainLinear = 1.0
        }
        paused = !play
        applyVolume(active)
        _status.value = active.engine.status.value.copy(volume = userVolumePercent)
        rebind(active)
        active.engine.setPaused(!play)
        val releaseDelay = if (outgoing.echoActive) 1200L else 0L
        scope.launch(Dispatchers.IO) {
            if (releaseDelay > 0L) delay(releaseDelay)
            runCatching { outgoing.engine.stop(); outgoing.engine.close() }
        }
        if (active.gainLinear < 0.99) {
            gainReleaseJob?.cancel()
            val startGain = active.gainLinear
            gainReleaseJob = scope.launch {
                repeat(20) { step ->
                    while (paused) delay(50)
                    delay(250)
                    if (active !== incoming) return@launch
                    incoming.gainLinear = startGain + (1.0 - startGain) * (step + 1) / 20.0
                    applyVolume(incoming)
                }
                incoming.gainLinear = 1.0
                incoming.targetGainLinear = 1.0
            }
        }
        if (incoming.speed != 1.0) {
            tempoReleaseJob?.cancel()
            val speed = incoming.speed
            tempoReleaseJob = scope.launch {
                repeat(20) { step ->
                    while (paused) delay(50)
                    delay(250)
                    if (active !== incoming) return@launch
                    incoming.engine.setProperty("speed", speed + (1.0 - speed) * (step + 1) / 20)
                }
                incoming.speed = 1.0
            }
        }
    }

    private fun finishPrepared(incoming: Instance) {
        val identity = synchronized(this) {
            val token = incoming.identity ?: return
            if (standby !== incoming) return
            promote(incoming, !paused)
            token
        }
        // Never resume an owner callback while holding the deck monitor.
        _events.tryEmit(AudioEngine.Event.TransitionComplete(identity))
    }

    /** Verification/diagnostics: the standby instance's own playback status, null when none. */
    fun standbyStatus(): AudioEngine.Status? = standby?.engine?.status?.value
    /** Verification: the active instance's raw engine volume (post-ramp), unlike the user-level
     *  volume the merged status reports — proves the automation actually reached the wire. */
    fun rawActiveVolume(): Double = active.engine.status.value.volume

    /** Drop the prepared/ongoing transition without touching the active track. */
    @Synchronized
    fun cancelOverlap(): String? {
        rampJob?.cancel()
        tempoReleaseJob?.cancel()
        gainReleaseJob?.cancel()
        standby?.engine?.stop()
        standby?.engine?.close()
        standby = null
        if (rampOutgoing !== active) rampOutgoing?.engine?.close()
        rampOutgoing = null; rampIncoming = null; transitionProgress = null
        active.fadeFactor = 1.0
        active.gainLinear = 1.0
        active.targetGainLinear = 1.0
        active.echoActive = false
        active.speed = 1.0
        active.engine.setProperty("speed", 1.0)
        active.engine.command("af", "remove", "@kasane-echo")
        active.engine.command("af", "remove", "@kasane-mix-eq")
        applyVolume(active)
        return active.identity
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        rampJob?.cancel()
        tempoReleaseJob?.cancel()
        active.engine.close()
        standby?.engine?.close()
        scope.cancel()
    }

    companion object {
        private fun fmt(v: Double): String = "%.3f".format(java.util.Locale.US, v)

        private fun linearSweep(
            cmds: MutableList<String>,
            startPts: Double,
            fadeSec: Double,
            t0: Double,
            t1: Double,
            steps: Int,
            target: String,
            param: String,
            v0: Double,
            v1: Double,
        ) {
            for (k in 0..steps) {
                val frac = k.toDouble() / steps
                val ts = (startPts + (t0 + (t1 - t0) * frac) * fadeSec).coerceAtLeast(0.0)
                val v = v0 + (v1 - v0) * frac
                cmds += "${fmt(ts)} [enter] $target $param ${fmt(v)}"
            }
        }

        private fun expSweep(
            cmds: MutableList<String>,
            startPts: Double,
            fadeSec: Double,
            t0: Double,
            t1: Double,
            steps: Int,
            target: String,
            param: String,
            f0: Double,
            f1: Double,
        ) {
            for (k in 0..steps) {
                val frac = k.toDouble() / steps
                val ts = (startPts + (t0 + (t1 - t0) * frac) * fadeSec).coerceAtLeast(0.0)
                val f = f0 * Math.pow(f1 / f0, frac)
                cmds += "${fmt(ts)} [enter] $target $param ${fmt(f)}"
            }
        }

        /**
         * Builds a single FFmpeg `lavfi` filter graph driven by `asendcmd` at exact stream PTS
         * timestamps, or null when the deck should stay completely unprocessed.
         */
        internal fun buildTransitionLavfi(
            outgoing: Boolean,
            tool: cord.kasane.music.automix.AutomixTools.TransitionTool,
            vocalDucking: Boolean,
            startPtsSec: Double,
            fadeSec: Double,
            handoffFraction: Float = 0.5f,
            energyLift: Boolean = true,
        ): String? {
            val safeFade = fadeSec.coerceAtLeast(0.5)
            val basePts = startPtsSec.coerceAtLeast(0.0)
            val cmds = mutableListOf<String>()
            val filters = mutableListOf<String>()
            when (tool) {
                cord.kasane.music.automix.AutomixTools.TransitionTool.BASS_SWAP -> {
                    if (outgoing) {
                        filters += "lowshelf@ls=f=200:g=0"
                        filters += "lowpass@lp=f=18000"
                        linearSweep(cmds, basePts, safeFade, 0.35, 0.60, 8, "lowshelf@ls", "g", 0.0, -14.0)
                        expSweep(cmds, basePts, safeFade, 0.70, 0.98, 8, "lowpass@lp", "f", 18000.0, 6500.0)
                        if (vocalDucking) {
                            filters += "equalizer@eq=f=1800:t=q:w=1.0:g=0"
                            linearSweep(cmds, basePts, safeFade, 0.15, 0.35, 4, "equalizer@eq", "g", 0.0, -4.5)
                            cmds += "${fmt(basePts + 0.85 * safeFade)} [enter] equalizer@eq g -2.000"
                        }
                    } else {
                        filters += "lowshelf@ls=f=200:g=-14"
                        linearSweep(cmds, basePts, safeFade, 0.35, 0.60, 8, "lowshelf@ls", "g", -14.0, 0.0)
                    }
                }
                cord.kasane.music.automix.AutomixTools.TransitionTool.FILTER_SWEEP -> {
                    if (energyLift) {
                        if (outgoing) {
                            filters += "lowshelf@ls=f=240:g=0"
                            filters += "highpass@hp=f=20:width_type=q:w=1.45"
                            expSweep(cmds, basePts, safeFade, 0.12, 0.88, 12, "highpass@hp", "f", 20.0, 950.0)
                            linearSweep(cmds, basePts, safeFade, 0.10, 0.55, 8, "lowshelf@ls", "g", 0.0, -20.0)
                            if (vocalDucking) {
                                filters += "equalizer@eq=f=1800:t=q:w=1.0:g=0"
                                linearSweep(cmds, basePts, safeFade, 0.15, 0.35, 4, "equalizer@eq", "g", 0.0, -4.5)
                            }
                        } else {
                            filters += "lowshelf@ls=f=240:g=-20"
                            filters += "highpass@hp=f=260"
                            expSweep(cmds, basePts, safeFade, 0.36, 0.56, 8, "highpass@hp", "f", 260.0, 20.0)
                            linearSweep(cmds, basePts, safeFade, 0.36, 0.56, 8, "lowshelf@ls", "g", -20.0, 0.0)
                        }
                    } else {
                        // Energy cool: resonant LPF wash on outgoing, clean bass swap on incoming.
                        if (outgoing) {
                            filters += "lowshelf@ls=f=240:g=0"
                            filters += "lowpass@lp=f=18000:width_type=q:w=1.45"
                            expSweep(cmds, basePts, safeFade, 0.25, 0.95, 12, "lowpass@lp", "f", 18000.0, 380.0)
                            linearSweep(cmds, basePts, safeFade, 0.18, 0.56, 8, "lowshelf@ls", "g", 0.0, -18.0)
                            if (vocalDucking) {
                                filters += "equalizer@eq=f=1800:t=q:w=1.0:g=0"
                                linearSweep(cmds, basePts, safeFade, 0.15, 0.35, 4, "equalizer@eq", "g", 0.0, -4.5)
                            }
                        } else {
                            filters += "lowshelf@ls=f=240:g=-18"
                            linearSweep(cmds, basePts, safeFade, 0.36, 0.56, 8, "lowshelf@ls", "g", -18.0, 0.0)
                        }
                    }
                }
                cord.kasane.music.automix.AutomixTools.TransitionTool.VINYL_BRAKE -> {
                    if (outgoing) {
                        filters += "lowshelf@ls=f=240:g=0"
                        filters += "lowpass@lp=f=18000:width_type=q:w=1.2"
                        expSweep(cmds, basePts, safeFade, 0.54, 0.98, 10, "lowpass@lp", "f", 18000.0, 320.0)
                        linearSweep(cmds, basePts, safeFade, 0.54, 0.98, 10, "lowshelf@ls", "g", 0.0, -14.0)
                    } else {
                        filters += "lowshelf@ls=f=240:g=-10"
                        linearSweep(cmds, basePts, safeFade, 0.30, 0.55, 6, "lowshelf@ls", "g", -10.0, 0.0)
                    }
                }
                cord.kasane.music.automix.AutomixTools.TransitionTool.ECHO_OUT -> {
                    if (outgoing) {
                        filters += "lowshelf@ls=f=240:g=0"
                        filters += "lowpass@lp=f=18000:width_type=q:w=1.15"
                        expSweep(cmds, basePts, safeFade, 0.12, 0.88, 12, "lowpass@lp", "f", 18000.0, 420.0)
                        linearSweep(cmds, basePts, safeFade, 0.10, 0.65, 8, "lowshelf@ls", "g", 0.0, -18.0)
                        if (vocalDucking) {
                            filters += "equalizer@eq=f=1800:t=q:w=1.0:g=0"
                            linearSweep(cmds, basePts, safeFade, 0.08, 0.35, 6, "equalizer@eq", "g", 0.0, -6.0)
                        }
                    } else {
                        filters += "lowshelf@ls=f=220:g=-12"
                        linearSweep(cmds, basePts, safeFade, 0.25, 0.60, 8, "lowshelf@ls", "g", -12.0, 0.0)
                    }
                }
                cord.kasane.music.automix.AutomixTools.TransitionTool.VOCAL_HANDOFF -> {
                    if (outgoing) {
                        val h = handoffFraction.toDouble().coerceIn(0.20, 0.70)
                        val end = (h + 0.30).coerceAtMost(0.98)
                        filters += "lowshelf@ls=f=240:g=0"
                        filters += "equalizer@eq=f=1800:t=q:w=1.0:g=0"
                        linearSweep(cmds, basePts, safeFade, h, end, 6, "equalizer@eq", "g", 0.0, -5.0)
                        linearSweep(cmds, basePts, safeFade, h, end, 6, "lowshelf@ls", "g", 0.0, -10.0)
                    } else return null
                }
                cord.kasane.music.automix.AutomixTools.TransitionTool.CROSSFADE -> {
                    if (outgoing && vocalDucking) {
                        filters += "equalizer@eq=f=1800:t=q:w=1.0:g=0"
                        linearSweep(cmds, basePts, safeFade, 0.20, 0.40, 4, "equalizer@eq", "g", 0.0, -4.5)
                        linearSweep(cmds, basePts, safeFade, 0.65, 0.90, 4, "equalizer@eq", "g", -4.5, 0.0)
                    } else return null
                }
                else -> return null
            }
            if (filters.isEmpty()) return null
            val chain = if (cmds.isNotEmpty()) "asendcmd=c='${cmds.joinToString("; ")}',${filters.joinToString(",")}"
                else filters.joinToString(",")
            return "lavfi=[$chain]"
        }
    }
}
