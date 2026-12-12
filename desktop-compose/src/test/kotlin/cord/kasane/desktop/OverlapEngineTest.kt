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

}
