package cord.kasane.music.connect

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

class OpRunnerTest {

    private fun runnerScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun <T> Channel<T>.collectN(n: Int): List<T> =
        withTimeout(5_000) { List(n) { receive() } }

    /** A suspending first op must not let a later op apply before it finishes. */
    @Test fun `ops apply strictly in arrival order`() = runBlocking {
        val scope = runnerScope()
        val events = Channel<String>(Channel.UNLIMITED)
        val runner = OpRunner(scope)
        val gate = CompletableDeferred<Unit>()
        runner.dispatch(OpRunner.CONTROL) { events.send("first-start"); gate.await(); events.send("first-end") }
        runner.dispatch(OpRunner.SEEK) { events.send("seek") }
        runner.dispatch(OpRunner.CONTROL) { events.send("next") }
        gate.complete(Unit)
        assertEquals(listOf("first-start", "first-end", "seek", "next"), events.collectN(4))
        runner.close()
        scope.cancel()
    }

    /** A stale queued op of a superseding kind is skipped and reports through onDropped. */
    @Test fun `queued same-kind op is superseded`() = runBlocking {
        val scope = runnerScope()
        val events = Channel<String>(Channel.UNLIMITED)
        val runner = OpRunner(scope)
        val gate = CompletableDeferred<Unit>()
        runner.dispatch(OpRunner.CONTROL) { gate.await(); events.send("busy-end") }
        runner.dispatch(OpRunner.SEEK, onDropped = { events.trySend("seek-old-dropped") }) { events.send("seek-old") }
        runner.dispatch(OpRunner.SEEK) { events.send("seek-new") }
        gate.complete(Unit)
        assertEquals(listOf("busy-end", "seek-old-dropped", "seek-new"), events.collectN(3))
        runner.close()
        scope.cancel()
    }

    /** A dragged remote slider's stale volume steps collapse to the newest one. */
    @Test fun `queued volume ops collapse to the newest`() = runBlocking {
        val scope = runnerScope()
        val events = Channel<String>(Channel.UNLIMITED)
        val runner = OpRunner(scope)
        val gate = CompletableDeferred<Unit>()
        runner.dispatch(OpRunner.CONTROL) { gate.await(); events.send("busy") }
        runner.dispatch(OpRunner.VOLUME) { events.send("v0.3") }
        runner.dispatch(OpRunner.VOLUME, onDropped = { events.trySend("dropped") }) { events.send("v0.6") }
        runner.dispatch(OpRunner.VOLUME) { events.send("v0.9") }
        gate.complete(Unit)
        assertEquals(listOf("busy", "dropped", "v0.9"), events.collectN(3))
        runner.close()
        scope.cancel()
    }

    @Test fun `action kinds map to superseding classes`() {
        assertEquals(OpRunner.LOAD, OpRunner.kindFor("playTrack"))
        assertEquals(OpRunner.LOAD, OpRunner.kindFor("playQueueIndex"))
        assertEquals(OpRunner.LOAD, OpRunner.kindFor("takeover"))
        assertEquals(OpRunner.SEEK, OpRunner.kindFor("seek"))
        assertEquals(OpRunner.VOLUME, OpRunner.kindFor("setVolume"))
        assertEquals(OpRunner.CONTROL, OpRunner.kindFor("toggle"))
        assertEquals(OpRunner.CONTROL, OpRunner.kindFor("moveQueue"))
    }

    /** The defect: an in-flight track/queue switch must not apply after a newer switch. */
    @Test fun `running load is cancelled by a newer load`() = runBlocking {
        val scope = runnerScope()
        val events = Channel<String>(Channel.UNLIMITED)
        val runner = OpRunner(scope)
        val started = CompletableDeferred<Unit>()
        runner.dispatch(OpRunner.LOAD, onDropped = { events.trySend("stale-dropped") }) {
            started.complete(Unit)
            CompletableDeferred<Unit>().await() // in-flight until superseded
            events.send("stale-applied")
        }
        withTimeout(5_000) { started.await() }
        runner.dispatch(OpRunner.LOAD) { events.send("new-applied") }
        assertEquals(listOf("stale-dropped", "new-applied"), events.collectN(2))
        runner.close()
        scope.cancel()
    }

    /** Transport/queue edits are relative: they must all run, never superseded. */
    @Test fun `control ops are never superseded`() = runBlocking {
        val scope = runnerScope()
        val events = Channel<String>(Channel.UNLIMITED)
        val runner = OpRunner(scope)
        val gate = CompletableDeferred<Unit>()
        runner.dispatch(OpRunner.CONTROL) { gate.await(); events.send("hold") }
        runner.dispatch(OpRunner.CONTROL, onDropped = { events.trySend("drop") }) { events.send("edit1") }
        runner.dispatch(OpRunner.CONTROL) { events.send("edit2") }
        gate.complete(Unit)
        assertEquals(listOf("hold", "edit1", "edit2"), events.collectN(3))
        runner.close()
        scope.cancel()
    }

    @Test fun `close drops queued ops and cancels the running one`() = runBlocking {
        val scope = runnerScope()
        val events = Channel<String>(Channel.UNLIMITED)
        val runner = OpRunner(scope)
        runner.dispatch(OpRunner.CONTROL) { CompletableDeferred<Unit>().await(); events.send("ran") }
        runner.dispatch(OpRunner.CONTROL, onDropped = { events.trySend("queued-dropped") }) { events.send("queued") }
        runner.close()
        assertEquals("queued-dropped", withTimeout(5_000) { events.receive() })
        scope.cancel()
    }

    /** The runner is the executor a real session uses; dropped ops still ack via onDropped. */
    @Test fun `dispatch after close runs only the drop callback`() = runBlocking {
        val scope = runnerScope()
        val events = Channel<String>(Channel.UNLIMITED)
        val runner = OpRunner(scope)
        runner.close()
        runner.dispatch(OpRunner.LOAD, onDropped = { events.trySend("late-dropped") }) { events.send("late") }
        assertEquals("late-dropped", withTimeout(5_000) { events.receive() })
        scope.cancel()
    }
}
