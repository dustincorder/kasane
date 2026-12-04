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
    override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {
        log += "load:$url@$startSec"; pausedNow = !play
    }
    override fun setPaused(paused: Boolean) { pausedNow = paused; log += "pause:$paused" }
    override fun seek(sec: Double) { log += "seek:$sec" }
    override fun setVolume(percent: Double) { volumes += percent }
    override fun stop() { log += "stop" }
    override fun close() { log += "close" }
}

class OverlapEngineTest {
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
        assertTrue(engine.lastRampLog, engine.lastRampLog.startsWith("ramp:"))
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
}
