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
import kotlin.math.cos
import kotlin.math.sin

/**
 * True overlapping crossfade for the desktop player (Automix stage 2): mpv decodes one stream
 * per instance, so overlap means TWO mpv processes — the system mixer (PipeWire/Pulse) sums
 * them. This facade owns the pair ping-pong style and presents a single [AudioEngine] to the
 * player, which keeps its queue state machine unchanged:
 *
 *  - [load] targeting the URL already prepared/playing on the standby instance completes the
 *    transition in place — no reload, no gap; the outgoing instance is stopped
 *  - [load] of any other URL is a clean cancellation: both instances drop, fresh start
 *  - [stop] halts only the ACTIVE instance — the player's pre-resolve silence cut never kills
 *    an incoming overlap track
 *  - the overlap itself is driven by [prepareOverlap]/[beginOverlap] ahead of the outgoing
 *    track's end; when its EOF naturally arrives the player's normal advance fires [load] of
 *    the incoming URL — which is already playing — and the flip becomes seamless
 *
 * Volume model: the player-facing volume is the USER level; instance volumes are the user
 * level scaled by the ramp factors — equal-power (cos/sin) so the sum stays constant.
 * Ended/Failed events pass only from the active instance; the fading tail is silent by then.
 */
class OverlapEngine(
    private val audioOutput: String? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /** Instance factory — real mpv in the app, fakes in tests. Internal, not part of the API. */
    internal val instanceFactory: (String?) -> AudioEngine = { MpvEngine(it) },
) : AudioEngine {

    private inner class Instance(val engine: AudioEngine) {
        @Volatile var url: String? = null
        @Volatile var fadeFactor: Double = 1.0
        /** Loudness-normalization linear gain for the transition — multiplies the user level
         *  alongside the ramp factor. Reset on every load: normalization is per-transition. */
        @Volatile var gainLinear: Double = 1.0
    }

    private var active = Instance(instanceFactory(audioOutput))
    private var standby: Instance? = null
    private var rampJob: Job? = null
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
                if (!closed) _status.value = s.copy(volume = userVolumePercent)
            }
        }
        eventsJob = scope.launch {
            inst.engine.events.collect { e ->
                if (!closed) _events.emit(e)
            }
        }
    }

    private fun applyVolume(inst: Instance) {
        inst.engine.setVolume(userVolumePercent * inst.fadeFactor * inst.gainLinear)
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
        active.engine.command("af", "add", "aecho=0.8:0.7:$delayMs:$feedback")
        lastDspLog = "echo-out aecho=${delayMs}ms/${"%.2f".format(feedback)} on outgoing"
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
        standby?.engine?.setProperty("speed", ratio)
        lastDspLog += " | tempo-sync speed=${"%.3f".format(ratio)} on incoming"
    }

    /** Loudness normalization for the transition: linear gain on the incoming deck. */
    fun applyIncomingGain(gainDb: Double) {
        standby?.let {
            it.gainLinear = Math.pow(10.0, gainDb / 20.0)
            applyVolume(it)
            lastDspLog += " | loudness ${"%+.1f".format(gainDb)}dB on incoming"
        }
    }

    /** A cut-class transition: the fade grid compresses to a beat sliver — same machinery. */

    override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {
        val sb = standby
        if (sb != null && sb.url == url) {
            // The transition completes in place: the incoming track is already playing — flip.
            // The ramp is NOT cancelled: it writes captured instance references and converges
            // to outgoing-silent/incoming-full on its own — cancelling it mid-flight would
            // either step the incoming volume or, worse, freeze the tail levels.
            val outgoing = active
            active = sb
            standby = null
            active.fadeFactor = 1.0
            applyVolume(active)
            rebind(active)
            outgoing.engine.stop()
            // The standby entered paused for the overlap prime — a flip in GAPLESS mode must
            // release it; mid-overlap it is already playing and this is a no-op.
            active.engine.setPaused(!play)
            lastRampLog += "|flip-in-place"
            return
        }
        // Clean cancellation of anything mid-flight (manual skip, new context, error reload).
        rampJob?.cancel()
        standby?.engine?.stop()
        standby = null
        active.fadeFactor = 1.0
        active.gainLinear = 1.0
        active.engine.setProperty("speed", 1.0)
        active.engine.load(url, userAgent, startSec, play)
        applyVolume(active)
    }

    override fun setPaused(paused: Boolean) {
        active.engine.setPaused(paused)
        standby?.engine?.setPaused(paused) // overlap freezes/resumes as one — no drift
    }

    override fun seek(sec: Double) {
        // A seek is a manual repositioning — any prepared/ongoing overlap no longer matches the
        // timeline the points were computed for; cancel it cleanly.
        cancelOverlap()
        active.engine.seek(sec)
    }

    override fun setVolume(percent: Double) {
        userVolumePercent = percent.coerceIn(0.0, 100.0)
        applyVolume(active)
        standby?.let { applyVolume(it) }
    }

    override fun stop() = active.engine.stop()

    /**
     * Resolve-and-load stage of the transition: the incoming stream waits paused on the standby
     * instance at its mix-in point, so the overlap starts sample-ready, not network-bound.
     */
    fun prepareOverlap(url: String, userAgent: String?, startSec: Double) {
        val inst = standby ?: Instance(instanceFactory(audioOutput)).also { standby = it }
        inst.url = url
        inst.fadeFactor = 0.0
        inst.gainLinear = 1.0
        inst.engine.setProperty("speed", 1.0) // the previous tenant's tempo-sync never leaks
        inst.engine.load(url, userAgent, startSec, play = false)
        inst.engine.setVolume(0.0)
    }

    /**
     * The overlap window: standby unpauses at volume 0, both instances ramp equal-power over
     * [fadeSec] — outgoing cos→0, incoming sin→1. At completion the outgoing is stopped; the
     * flip itself happens in [load] when the player's queue advance arrives (or immediately
     * through [load] of the same URL anytime later).
     */
    fun beginOverlap(fadeSec: Double, tool: cord.kasane.music.automix.AutomixTools.TransitionTool = cord.kasane.music.automix.AutomixTools.TransitionTool.CROSSFADE) {
        val sb = standby ?: return
        rampJob?.cancel()
        // Capture BOTH instances by reference: the player's EOF advance flips `active` mid-ramp
        // (flip-in-place) — writing through the live pointer would fade the INCOMING track out.
        val out = active
        val inc = sb
        rampJob = scope.launch {
            inc.engine.setPaused(false)
            val steps = (fadeSec * 20).toInt().coerceAtLeast(1) // 50ms automation grid
            val log = StringBuilder("ramp:")
            repeat(steps) { i ->
                val elapsed = (i + 1).toDouble() / steps * fadeSec
                // Gain envelopes come from shared AutomixTools — per-tool shapes (beat-cut
                // sliver, echo-out early duck), never a hand-rolled curve here.
                out.fadeFactor = cord.kasane.music.automix.AutomixTools.gainOut(tool, elapsed, fadeSec)
                inc.fadeFactor = cord.kasane.music.automix.AutomixTools.gainIn(tool, elapsed, fadeSec)
                applyVolume(out)
                applyVolume(inc)
                if (i % (steps / 4).coerceAtLeast(1) == 0)
                    log.append("${"%.2f".format(out.fadeFactor)}/${"%.2f".format(inc.fadeFactor)} ")
                delay(50)
            }
            log.append("end=0.00/1.00")
            // The outgoing instance is NOT stopped here: its end-of-file is the player's queue-
            // advance signal — stopping early would kill the transition completion entirely.
            // It plays out silent (factor 0) for its last seconds; the flip's load() stops it.
            lastRampLog = log.toString()
        }
    }

    /** Verification/diagnostics: the standby instance's own playback status, null when none. */
    fun standbyStatus(): AudioEngine.Status? = standby?.engine?.status?.value
    /** Verification: the active instance's raw engine volume (post-ramp), unlike the user-level
     *  volume the merged status reports — proves the automation actually reached the wire. */
    fun rawActiveVolume(): Double = active.engine.status.value.volume

    /** Drop the prepared/ongoing transition without touching the active track. */
    fun cancelOverlap() {
        rampJob?.cancel()
        standby?.engine?.stop()
        standby = null
        active.fadeFactor = 1.0
        applyVolume(active)
    }

    override fun close() {
        if (closed) return
        closed = true
        rampJob?.cancel()
        active.engine.close()
        standby?.engine?.close()
        scope.cancel()
    }
}
