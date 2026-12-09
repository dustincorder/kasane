package cord.kasane.music.provider

/**
 * Remembers that a transport/profile was refused so it is not tried again on every track. Not a global switch: each key
 * (e.g. the SABR transport of one client profile) has its own cooldown, a success clears it, and it expires by itself so a
 * mechanism that starts working later is found again. Memory-only.
 */
class AttemptBackoff(private val now: () -> Long, private val cooldownMs: Long = 30 * 60 * 1000L) {
    private val until = mutableMapOf<String, Long>()
    fun allowed(key: String): Boolean = synchronized(until) { (until[key] ?: 0L) <= now() }
    fun failed(key: String) { synchronized(until) { until[key] = now() + cooldownMs } }
    fun succeeded(key: String) { synchronized(until) { until.remove(key) } }
    fun remainingMs(key: String): Long = synchronized(until) { ((until[key] ?: 0L) - now()).coerceAtLeast(0) }
}
