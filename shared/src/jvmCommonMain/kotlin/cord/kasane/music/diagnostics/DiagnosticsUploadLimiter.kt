package cord.kasane.music.diagnostics

import java.io.File

sealed class UploadGate {
    data object Allowed : UploadGate()
    data class RateLimited(val retryAfterMs: Long) : UploadGate()
}

/**
 * Client-side rate limiter for diagnostic uploads to GlitchTip / Sentry.
 * - Manual log uploads: at most once per 10 minutes, capped at 5 per 24 hours (persisted to disk),
 *   with a 60-second backoff after failed attempts so errors don't burn daily quota.
 * - Automatic non-fatal `PlaybackError` events: capped at 10 per hour, with 5-minute per-message deduplication.
 */
class DiagnosticsUploadLimiter(
    private val stateFile: File,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val manualTimestamps = ArrayList<Long>()
    private var lastFailureAtMs: Long = 0L

    private val nonFatalTimestamps = ArrayDeque<Long>()
    private val nonFatalDedupe = LinkedHashMap<String, Long>()
    private var loaded = false

    fun checkLogUpload(): UploadGate = synchronized(lock) {
        val now = nowMs()
        ensureLoadedLocked()
        pruneManualLocked(now)

        if (lastFailureAtMs > 0L && now - lastFailureAtMs < FAILURE_BACKOFF_MS) {
            return UploadGate.RateLimited((FAILURE_BACKOFF_MS - (now - lastFailureAtMs)).coerceAtLeast(1_000L))
        }

        val lastSuccess = manualTimestamps.lastOrNull()
        if (lastSuccess != null && now - lastSuccess < LOG_COOLDOWN_MS) {
            return UploadGate.RateLimited((LOG_COOLDOWN_MS - (now - lastSuccess)).coerceAtLeast(1_000L))
        }

        if (manualTimestamps.size >= MAX_LOGS_PER_DAY) {
            val oldest = manualTimestamps.first()
            return UploadGate.RateLimited((DAY_MS - (now - oldest)).coerceAtLeast(1_000L))
        }

        return UploadGate.Allowed
    }

    fun recordLogUploadSuccess() = synchronized(lock) {
        val now = nowMs()
        ensureLoadedLocked()
        pruneManualLocked(now)
        manualTimestamps.add(now)
        lastFailureAtMs = 0L
        persistLocked()
    }

    fun recordLogUploadFailure() = synchronized(lock) {
        lastFailureAtMs = nowMs()
    }

    fun allowNonFatalError(dedupeKey: String): Boolean = synchronized(lock) {
        val now = nowMs()
        while (nonFatalTimestamps.isNotEmpty() && now - nonFatalTimestamps.first() >= HOUR_MS) {
            nonFatalTimestamps.removeFirst()
        }
        val iter = nonFatalDedupe.entries.iterator()
        while (iter.hasNext()) {
            if (now - iter.next().value >= NON_FATAL_DEDUPE_MS) iter.remove()
        }
        if (nonFatalTimestamps.size >= MAX_NON_FATAL_PER_HOUR) return false
        if (dedupeKey in nonFatalDedupe) return false
        nonFatalTimestamps.addLast(now)
        nonFatalDedupe[dedupeKey] = now
        return true
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!stateFile.isFile) return
        runCatching {
            stateFile.readLines().mapNotNull { it.trim().toLongOrNull() }.forEach { manualTimestamps.add(it) }
        }
    }

    private fun pruneManualLocked(now: Long) {
        val before = manualTimestamps.size
        manualTimestamps.removeAll { ts -> ts > now || now - ts >= DAY_MS }
        if (manualTimestamps.size != before) persistLocked()
    }

    private fun persistLocked() {
        runCatching {
            stateFile.parentFile?.mkdirs()
            val tmp = File(stateFile.parentFile, "${stateFile.name}.part")
            tmp.writeText(manualTimestamps.joinToString("\n"))
            if (!tmp.renameTo(stateFile)) {
                stateFile.writeText(manualTimestamps.joinToString("\n"))
                tmp.delete()
            }
        }
    }

    companion object {
        const val LOG_COOLDOWN_MS = 10 * 60_000L
        const val MAX_LOGS_PER_DAY = 5
        const val DAY_MS = 24 * 3600_000L
        const val FAILURE_BACKOFF_MS = 60_000L

        const val MAX_NON_FATAL_PER_HOUR = 10
        const val HOUR_MS = 3600_000L
        const val NON_FATAL_DEDUPE_MS = 5 * 60_000L

        fun formatWait(ms: Long): String {
            val totalSec = ((ms + 999L) / 1000L).coerceAtLeast(1L)
            val hours = totalSec / 3600L
            val mins = (totalSec % 3600L) / 60L
            val secs = totalSec % 60L
            return when {
                hours > 0L && mins > 0L -> "${hours}h ${mins}m"
                hours > 0L -> "${hours}h"
                mins > 0L -> "${mins}m"
                else -> "${secs}s"
            }
        }
    }
}

/**
 * Collects recent rotated `kasane.log*` files (oldest -> newest), redacts all secrets/paths/IDs,
 * and returns at most the trailing [maxBytes] UTF-8 bytes. Returns null if no logs exist.
 */
fun collectRecentLogs(logsDir: File, maxBytes: Int = 48 * 1024): String? {
    if (!logsDir.isDirectory) return null
    val files = logsDir.listFiles { f -> f.isFile && f.name.startsWith("kasane.log") }
        ?.sortedByDescending { it.name } // kasane.log.1 (older) before kasane.log (newest)
        .orEmpty()
    if (files.isEmpty()) return null
    val combined = buildString {
        for (file in files) {
            val text = runCatching { file.readText() }.getOrNull() ?: continue
            if (text.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(text)
            }
        }
    }
    if (combined.isBlank()) return null
    val redacted = Redactor.redact(combined)
    val bytes = redacted.toByteArray(Charsets.UTF_8)
    if (bytes.size <= maxBytes) return redacted
    val marker = "[truncated earlier logs]\n"
    val budget = (maxBytes - marker.toByteArray(Charsets.UTF_8).size).coerceAtLeast(256)
    val startIdx = (bytes.size - budget).coerceAtLeast(0)
    var aligned = startIdx
    while (aligned < bytes.size && (bytes[aligned].toInt() and 0xC0) == 0x80) {
        aligned++
    }
    return marker + String(bytes, aligned, bytes.size - aligned, Charsets.UTF_8)
}
