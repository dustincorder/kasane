package cord.kasane.music.connect

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Ordered executor for server-side player mutations arriving on one Connect
 * session. Protocol frames reach the reader in order, but launching a coroutine
 * per frame on a shared dispatcher lets a slower one (a takeover still
 * resolving its media, for example) apply its stale snapshot after a newer
 * command — the reported "old track keeps playing, then jumps" race.
 *
 * Every dispatched op runs strictly in arrival order. Within one kind a newer
 * op supersedes stale ones: a queued superseded op never applies (its
 * [onDropped] runs instead), and an in-flight `LOAD` is cancelled so its
 * half-done apply cannot land after the replacement. Queue edits, transport
 * and mode commands are `CONTROL`: relative changes like toggles and moves
 * must all run, so they are only ordered, never superseded.
 */
internal class OpRunner(private val scope: CoroutineScope) {

    private class Item(
        val kind: String,
        val onDropped: () -> Unit,
        val block: suspend () -> Unit,
    ) {
        val superseded = AtomicBoolean()
        /** [onDropped] fires exactly once, from whichever path drops the op first. */
        val dropped = AtomicBoolean()
    }

    private val lock = Any()
    private val channel = Channel<Item>(Channel.UNLIMITED)
    private val queued = ConcurrentLinkedQueue<Item>()
    private var running: Item? = null
    private var runningJob: Job? = null
    private var loop: Job? = null
    private var closed = false

    /**
     * Queue [block] for ordered execution. Queued ops of the same [kind] are
     * superseded (skipped, [onDropped] invoked); a running `LOAD` op is also
     * cancelled when another `LOAD` arrives.
     */
    fun dispatch(kind: String, onDropped: () -> Unit = {}, block: suspend () -> Unit) {
        val item = Item(kind, onDropped, block)
        synchronized(lock) {
            if (closed) { fireDropped(item); return }
            if (kind in SUPERSEDING) {
                for (q in queued) if (q.kind == kind) q.superseded.set(true)
            }
            if (kind == LOAD && running?.kind == LOAD) {
                running!!.superseded.set(true)
                runningJob?.cancel()
            }
            queued.add(item)
            channel.trySend(item)
            if (loop == null) loop = scope.launch { runLoop() }
        }
    }

    private fun fireDropped(item: Item) {
        if (item.dropped.compareAndSet(false, true)) item.onDropped()
    }

    private suspend fun runLoop() {
        for (item in channel) {
            // Dispatch must see either a queued item or a cancellable job before the block starts.
            val child = synchronized(lock) {
                queued.remove(item)
                if (closed || item.superseded.get()) null else {
                    running = item
                    scope.launch(start = CoroutineStart.LAZY) { runCatching { item.block() } }
                        .also { runningJob = it }
                }
            }
            if (child == null) { fireDropped(item); continue }
            child.start()
            child.join()
            synchronized(lock) {
                running = null
                runningJob = null
                if (item.superseded.get()) fireDropped(item)
            }
        }
    }

    /** End the session: cancel the in-flight op and drop the queued ones with their callbacks. */
    fun close() {
        synchronized(lock) {
            closed = true
            loop?.cancel()
            runningJob?.cancel()
            for (q in queued) fireDropped(q)
            queued.clear()
        }
    }

    companion object {
        /** "Play this now": playTrack, playQueueIndex, takeover, handoff — newest wins outright. */
        const val LOAD = "load"

        /** Latest position wins; queued seeks collapse to the newest. */
        const val SEEK = "seek"

        /** Latest loudness wins; queued slider-drag steps collapse to the newest. */
        const val VOLUME = "volume"

        /** Everything else: runs once each, in arrival order. */
        const val CONTROL = "control"

        private val SUPERSEDING = setOf(LOAD, SEEK, VOLUME)

        fun kindFor(action: String): String = when (action) {
            "playQueueIndex", "playTrack", "takeover" -> LOAD
            "seek" -> SEEK
            "setVolume" -> VOLUME
            else -> CONTROL
        }
    }
}
