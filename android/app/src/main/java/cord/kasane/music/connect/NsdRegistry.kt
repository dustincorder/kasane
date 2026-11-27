package cord.kasane.music.connect

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What ConnectService needs from the discovery layer (NsdDiscovery in prod, faked in tests). */
interface ServiceDiscovery {
    var lost: ((id: String?, host: String?, port: Int) -> Unit)?
    fun register(name: String, port: Int, txt: Map<String, String>)
    fun discover()
    /** Re-announce and re-browse: recovers the browse after the OS silently drops it on network changes. */
    fun restart()
    fun stopDiscovery()
    fun stopRegister()
}

/**
 * Service-name → resolved (id, host, port) table. An mDNS loss event carries only the instance
 * name, so this maps a lost record back to a device — and recognises a device that re-announced
 * under a different name as still alive.
 */
class NsdRegistry {
    data class Resolved(val id: String, val host: String, val port: Int)
    private val byName = ConcurrentHashMap<String, Resolved>()
    fun resolved(name: String, id: String, host: String, port: Int) { byName[name] = Resolved(id, host, port) }
    fun unresolved(name: String): Resolved? = byName.remove(name)
    fun idStillKnown(id: String): Boolean = byName.values.any { it.id == id }
    fun clear() = byName.clear()
}

/**
 * Android's `onServiceLost` is flaky: it fires on record churn, not only on real disappearance.
 * A loss is reported only when the name stays unresolved for [graceMs]; a re-found name cancels.
 */
class LossDebouncer(
    private val scope: CoroutineScope,
    private val graceMs: Long,
    private val fire: (name: String) -> Unit,
) {
    private val pending = ConcurrentHashMap<String, Job>()

    fun found(name: String) {
        pending.remove(name)?.cancel()
    }

    fun lost(name: String) {
        pending[name]?.cancel()
        pending[name] = scope.launch {
            delay(graceMs)
            pending.remove(name)
            fire(name)
        }
    }

    fun clear() {
        pending.values.forEach { it.cancel() }
        pending.clear()
    }
}
