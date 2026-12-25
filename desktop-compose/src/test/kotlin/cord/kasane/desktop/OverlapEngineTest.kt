package cord.kasane.desktop

import cord.kasane.desktop.audio.AudioEngine
import cord.kasane.desktop.audio.OverlapEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scripted AudioEngine fake — records commands, no mpv. */
private class FakeEngine : AudioEngine {
    private val _status = MutableStateFlow(AudioEngine.Status())
    override val status = _status
    private val _events = MutableSharedFlow<AudioEngine.Event>(extraBufferCapacity = 8)
    override val events = _events
    val log = mutableListOf<String>()
    val volumes = mutableListOf<Double>()
    @Volatile var pausedNow = true
    fun emitStatus(s: AudioEngine.Status) { _status.value = s }
    fun eof() { _events.tryEmit(AudioEngine.Event.Ended) }
    override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {
        log += "load:$url@$startSec"; pausedNow = !play
        _status.value = AudioEngine.Status(positionSec = startSec, durationSec = 200.0, idle = false, paused = !play)
    }
    override fun setPaused(paused: Boolean) { pausedNow = paused; log += "pause:$paused" }
    override fun seek(sec: Double) { log += "seek:$sec" }
    override fun setVolume(percent: Double) { volumes += percent }
    override fun command(vararg args: String) { log += "cmd:${args.joinToString(" ")}" }
    override fun setProperty(name: String, value: Double) { log += "prop:$name=${"%.2f".format(java.util.Locale.US, value)}" }
    override fun stop() { log += "stop" }
    override fun close() { log += "close" }
}

class OverlapEngineTest {
    @Test fun `early EOF retires the old ramp before the next deck is active`() = harness { engine, decks, _ ->
        engine.load("A", null, 0.0, true)
        engine.prepareOverlap("B", null, 4.0, "B")
        engine.beginOverlap(5.0)
        delay(150)
        decks.first().eof()
        delay(200)
        assertEquals(null, engine.transitionProgress)
        assertEquals(100.0, decks.last().volumes.last(), .001)
        assertEquals(1, decks.first().log.count { it == "close" })
    }
    private fun harness(block: suspend (OverlapEngine, MutableList<FakeEngine>, CoroutineScope) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val fakes = mutableListOf<FakeEngine>()
        val engine = OverlapEngine(scope = scope) { FakeEngine().also { fakes += it } }
        try { runBlocking { block(engine, fakes, scope) } }
        finally { runCatching { engine.close() }; scope.cancel() }
    }

    @Test
    fun `flip-in-place completes the transition without reloading`() = harness { engine, fakes, _ ->
        engine.load("urlA", null, 0.0, true)
        engine.prepareOverlap("urlB", null, 2.0)
        engine.load("urlB", null, 0.0, true)
        delay(100)
        assertEquals(2, fakes.size)
        // the incoming instance was NOT reloaded — one load from prepareOverlap only
        assertEquals(listOf("load:urlB@2.0"), fakes[1].log.filter { it.startsWith("load") })
        assertTrue("outgoing stopped", fakes[0].log.contains("stop"))
        assertTrue("incoming released from its prime pause", fakes[1].log.contains("pause:false"))
    }

    @Test
    fun `mismatched load cancels the overlap cleanly`() = harness { engine, fakes, _ ->
        engine.load("urlA", null, 0.0, true)
        engine.prepareOverlap("urlB", null, 0.0)
        engine.load("urlC", null, 0.0, true) // manual skip to something else entirely
        delay(100)
        assertTrue("standby dropped", fakes[1].log.contains("stop"))
        assertTrue("fresh url loaded on the active instance", fakes[0].log.any { it == "load:urlC@0.0" })
    }

    @Test
    fun `ramp scales captured instances even after a mid-overlap flip`() = harness { engine, fakes, _ ->
        engine.load("urlA", null, 0.0, true)
        engine.prepareOverlap("urlB", null, 0.0)
        engine.beginOverlap(0.3) // short fade for the test
        delay(60)
        engine.load("urlB", null, 0.0, true) // EOF advance flips mid-ramp
        delay(500) // let the ramp finish against captured references
        // The incoming instance's volume must END HIGH (sin→1 × user level), never fade back out:
        // the regression being pinned is the ramp writing through the flipped `active` pointer.
        val incomingVols = fakes[1].volumes
        assertTrue("incoming ramped", incomingVols.size >= 2)
        assertTrue("incoming ends at full user level: $incomingVols",
            incomingVols.last() >= incomingVols.maxOrNull()!! - 1.0)
        assertTrue("incoming monotonically rises overall: $incomingVols",
            incomingVols.last() > incomingVols.first())
        assertTrue("promotion leaves incoming at full gain", fakes[1].volumes.last() == 100.0)
    }

    @Test
    fun `cancelOverlap leaves the active track at full volume`() = harness { engine, fakes, _ ->
        engine.load("urlA", null, 0.0, true)
        engine.prepareOverlap("urlB", null, 0.0)
        engine.beginOverlap(5.0) // long fade, cancelled early
        delay(80)
        engine.seek(10.0) // user seeks — overlap cancels
        delay(100)
        assertTrue("standby stopped", fakes[1].log.contains("stop"))
        assertTrue("active volume restored", fakes[0].volumes.last() == 100.0)
    }
    @Test
    fun `tagged run promotes at fade end without a second URL resolve or load`() = harness { engine, fakes, scope ->
        val completed = mutableListOf<String>()
        val collector = scope.launch { engine.events.collect { if (it is AudioEngine.Event.TransitionComplete) completed += it.identity } }
        delay(30)
        engine.load("signed-A", null, 0.0, true)
        engine.prepareOverlap("signed-B-v1", null, 12.0, "run1:B")
        engine.beginOverlap(0.15)
        delay(400)
        assertEquals(listOf("run1:B"), completed)
        assertEquals(listOf("load:signed-B-v1@12.0"), fakes[1].log.filter { it.startsWith("load") })
        assertEquals(12.0, engine.status.value.positionSec, 0.001)
        assertTrue(fakes[0].log.contains("close"))
        collector.cancel()
    }

    @Test
    fun `pause freezes overlap and seek can prepare the same pair again`() = harness { engine, fakes, _ ->
        engine.load("A", null, 0.0, true)
        engine.prepareOverlap("B", null, 0.0, "run1:B")
        engine.beginOverlap(1.0)
        delay(100)
        engine.setPaused(true)
        delay(70)
        val progress = engine.transitionProgress
        delay(150)
        assertEquals(progress, engine.transitionProgress)
        engine.seek(190.0)
        engine.setPaused(false)
        engine.prepareOverlap("B", null, 0.0, "run2:B")
        engine.beginOverlap(0.1)
        delay(300)
        assertEquals(3, fakes.size)
        assertTrue(fakes[2].volumes.last() == 100.0)
    }

    @Test
    fun `cubic volume compensation preserves equal power and never drops after boost`() = harness { engine, fakes, _ ->
        engine.setVolume(65.0)
        engine.load("A", null, 0.0, true)
        engine.prepareOverlap("B", null, 0.0, "run1:B")
        engine.applyIncomingGain(6.0) // loud->quiet: must clamp boost to <= +2.0 dB (<= 1.26 linear)
        engine.beginOverlap(0.4, cord.kasane.music.automix.AutomixTools.TransitionTool.CROSSFADE, 0.5f)
        delay(650)
        val inVols = fakes[1].volumes
        assertTrue("incoming started near 65*cbrt(1.26)~70.2%, got $inVols", inVols.all { it <= 71.0 })
        assertTrue("incoming settled back to user volume 65.0 with no jump: $inVols", kotlin.math.abs(inVols.last() - 65.0) < 0.01)

        // Crossfade midpoint check: cubic compensation keeps midpoint above linear 70.7%
        engine.setVolume(100.0)
        engine.load("C", null, 0.0, true)
        engine.prepareOverlap("D", null, 0.0, "run2:D")
        engine.beginOverlap(0.5, cord.kasane.music.automix.AutomixTools.TransitionTool.CROSSFADE, 0.5f)
        delay(260)
        val midOut = fakes[2].volumes.lastOrNull() ?: 0.0
        assertTrue("cubic-compensated midpoint must exceed linear 0.707*100, got $midOut", midOut > 75.0)
        delay(450)
    }

    @Test
    fun `bass swap filter sweep and vinyl brake build smooth asendcmd sweeps`() = harness { engine, fakes, _ ->
        engine.load("A", null, 120.0, true)
        engine.prepareOverlap("B", null, 4.0, "run1:B")
        engine.applyTransitionEq(cord.kasane.music.automix.AutomixTools.TransitionTool.BASS_SWAP, vocalDucking = false, fadeSec = 4.0, outgoingStartPtsSec = 120.0, incomingStartPtsSec = 4.0)
        val outSwap = fakes[0].log.last { it.startsWith("cmd:af add @kasane-mix-eq:") }
        val inSwap = fakes[1].log.last { it.startsWith("cmd:af add @kasane-mix-eq:") }
        assertTrue("outgoing BASS_SWAP uses asendcmd: $outSwap", outSwap.contains("lavfi=[asendcmd=c='"))
        assertTrue("outgoing BASS_SWAP starts full-bandwidth with -14dB isolator: $outSwap",
            outSwap.contains("lowpass@lp=f=18000") && outSwap.contains("lowshelf@ls=f=200:g=0") && outSwap.contains("-14.000") && outSwap.contains("6500.000"))
        assertTrue("outgoing BASS_SWAP never static lowpass=f=3200: $outSwap", !outSwap.contains("lowpass=f=3200"))
        assertTrue("incoming BASS_SWAP starts bass-cut and sweeps to 0: $inSwap", inSwap.contains("lowshelf@ls=f=200:g=-14") && inSwap.contains("lowshelf@ls g 0.000"))
        assertTrue("never uses broken mpv alimiter: $outSwap $inSwap", !outSwap.contains("alimiter") && !inSwap.contains("alimiter"))

        engine.applyTransitionEq(cord.kasane.music.automix.AutomixTools.TransitionTool.FILTER_SWEEP, vocalDucking = false, fadeSec = 4.0, outgoingStartPtsSec = 120.0, incomingStartPtsSec = 4.0, energyLift = true)
        val outSweep = fakes[0].log.last { it.startsWith("cmd:af add @kasane-mix-eq:") }
        val inSweep = fakes[1].log.last { it.startsWith("cmd:af add @kasane-mix-eq:") }
        assertTrue("outgoing FILTER_SWEEP lift uses resonant HPF Q=1.45: $outSweep",
            outSweep.contains("highpass@hp=f=20:width_type=q:w=1.45") && outSweep.contains("lowshelf@ls=f=240:g=0"))
        assertTrue("incoming FILTER_SWEEP opens from 260Hz to 20Hz: $inSweep", inSweep.contains("highpass@hp=f=260") && inSweep.contains("highpass@hp f 20.000"))

        engine.applyTransitionEq(cord.kasane.music.automix.AutomixTools.TransitionTool.FILTER_SWEEP, vocalDucking = false, fadeSec = 4.0, outgoingStartPtsSec = 120.0, incomingStartPtsSec = 4.0, energyLift = false)
        val outCool = fakes[0].log.last { it.startsWith("cmd:af add @kasane-mix-eq:") }
        assertTrue("outgoing FILTER_SWEEP cool uses resonant LPF Q=1.45 wash: $outCool",
            outCool.contains("lowpass@lp=f=18000:width_type=q:w=1.45"))

        engine.applyOutgoingTempoSync(1.03)
        assertTrue("applyOutgoingTempoSync sets speed on outgoing deck: ${fakes[0].log}", fakes[0].log.any { it == "prop:speed=1.03" })

        engine.load("C", null, 120.0, true)
        engine.prepareOverlap("D", null, 0.0, "run2:D")
        engine.applyTransitionEq(cord.kasane.music.automix.AutomixTools.TransitionTool.VINYL_BRAKE, vocalDucking = false, fadeSec = 0.4, outgoingStartPtsSec = 120.0, incomingStartPtsSec = 0.0)
        val outBrake = fakes[0].log.last { it.startsWith("cmd:af add @kasane-mix-eq:") }
        assertTrue("outgoing VINYL_BRAKE starts clean at 18kHz: $outBrake", outBrake.contains("lowpass@lp=f=18000"))
        engine.beginOverlap(0.4, cord.kasane.music.automix.AutomixTools.TransitionTool.VINYL_BRAKE, 0.5f)
        delay(650)
        assertTrue("VINYL_BRAKE decelerates outgoing speed: ${fakes[0].log}", fakes[0].log.any { it.startsWith("prop:speed=0.") })
    }

    @Test
    fun `vocal ducking uses smooth asendcmd mid dip`() = harness { engine, fakes, _ ->
        engine.load("A", null, 100.0, true)
        engine.prepareOverlap("B", null, 0.0, "run1:B")
        engine.applyTransitionEq(cord.kasane.music.automix.AutomixTools.TransitionTool.CROSSFADE, vocalDucking = true, fadeSec = 4.0, outgoingStartPtsSec = 100.0, incomingStartPtsSec = 0.0)
        val outEq = fakes[0].log.last { it.startsWith("cmd:af add @kasane-mix-eq:") }
        assertTrue("uses asendcmd smooth dip: $outEq", outEq.contains("asendcmd=c='") && outEq.contains("equalizer@eq=f=1800:t=q:w=1.0:g=0"))
        assertTrue("gentle -4.5dB peak dip, never -8dB cliff: $outEq", outEq.contains("-4.500") && !outEq.contains("-8"))
    }

}
