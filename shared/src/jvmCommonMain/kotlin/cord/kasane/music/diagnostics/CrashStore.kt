package cord.kasane.music.diagnostics

import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persists [CrashRecord]s as `crash-<epochMs>-<id>.json` under `dir`. A file whose crash was
 * already exported/uploaded is renamed `*.sent`; [pending] therefore means "crashes the user
 * has not yet seen leave this machine" — which on a fresh launch equals "crashed last run".
 */
class CrashStore(private val dir: File) {
    private val json = Json { prettyPrint = true }

    init {
        cleanup()
    }

    fun record(crash: CrashRecord): File {
        dir.mkdirs()
        val f = File(dir, "crash-${crash.timestampMs}-${crash.id}.json")
        f.writeText(json.encodeToString(CrashRecord.serializer(), crash))
        cleanup()
        return f
    }

    /** Retention: at most [MAX_FILES] records, nothing older than [MAX_AGE_MS]; newest win. */
    fun cleanup() {
        val files = (dir.listFiles { f -> f.name.startsWith("crash-") } ?: return)
        val now = System.currentTimeMillis()
        files.filter { now - it.lastModified() > MAX_AGE_MS }.forEach { it.delete() }
        val survivors = dir.listFiles { f -> f.name.startsWith("crash-") }
            ?.sortedByDescending { it.lastModified() } ?: return
        survivors.drop(MAX_FILES).forEach { it.delete() }
    }

    /** Wipes every captured crash (pending and sent) — the delete-all path. */
    fun deleteAll() {
        dir.listFiles { f -> f.name.startsWith("crash-") }?.forEach { it.delete() }
    }

    fun pending(): List<CrashRecord> =
        (dir.listFiles { f -> f.name.startsWith("crash-") && f.name.endsWith(".json") } ?: emptyArray())
            .sortedBy { it.name }
            .mapNotNull { f -> runCatching { json.decodeFromString<CrashRecord>(f.readText()) }.getOrNull() }

    fun pendingCount(): Int =
        dir.listFiles { f -> f.name.startsWith("crash-") && f.name.endsWith(".json") }?.size ?: 0

    fun markSent(id: String) {
        dir.listFiles { f -> f.name.startsWith("crash-") && f.name.contains("-$id.json") }
            ?.forEach { f -> f.renameTo(File(f.parentFile, f.name.removeSuffix(".json") + ".sent")) }
    }

    /** Crash file → record, for handler code that writes outside [record]. */
    fun capture(info: DiagnosticsInfo, thread: Thread, throwable: Throwable): CrashRecord {
        val crash = CrashRecord(
            id = java.util.UUID.randomUUID().toString().take(8),
            timestampMs = System.currentTimeMillis(),
            app = info,
            threadName = thread.name,
            exceptionClass = throwable.javaClass.name,
            message = throwable.message?.let(Redactor::redact),
            stacktrace = Redactor.redact(RotatingFileLogSink.stackTraceOf(throwable)),
        )
        runCatching { record(crash) }
        return crash
    }

    companion object {
        /** Keep at most 10 crash records — enough history for a bundle, bounded forever. */
        const val MAX_FILES = 10
        /** Crash records age out after 30 days even if the count is under the cap. */
        const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
    }
}
