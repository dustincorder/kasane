package cord.kasane.music.diagnostics

import java.io.File

/**
 * Appends formatted log lines to `<dir>/kasane.log`; when the file passes [maxBytes] it is
 * rotated to `kasane.log.1` … `kasane.log.<keep-1>` and a fresh `kasane.log` starts.
 * Thread-safe; the sink itself never throws (a dead disk must not take the app down).
 */
class RotatingFileLogSink(
    private val dir: File,
    private val maxBytes: Long = 512 * 1024,
    private val keep: Int = 3,
) : DiagSink {

    private val file = File(dir, "kasane.log")
    private val lock = Any()

    init {
        // Retention: rotated/current logs older than MAX_AGE_MS are purged on sink creation —
        // the size bound comes from rotation, the age bound comes from here.
        runCatching {
            val cutoff = System.currentTimeMillis() - MAX_AGE_MS
            dir.listFiles { f -> f.name.startsWith("kasane.log") && f.lastModified() < cutoff }
                ?.forEach { it.delete() }
        }
    }

    override fun log(level: DiagLevel, tag: String, message: String, throwable: Throwable?) {
        val line = StringBuilder(DiagLog.formatLine(level, tag, message)).append('\n')
        if (throwable != null) line.append(stackTraceOf(throwable)).append('\n')
        val bytes = Redactor.redact(line.toString()).toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            runCatching {
                dir.mkdirs()
                if (file.length() + bytes.size > maxBytes && file.length() > 0) rotate()
                file.appendBytes(bytes)
            }
        }
    }

    /** `f` → `f.1`, `f.1` → `f.2`, … oldest beyond `keep` dropped. */
    private fun rotate() {
        for (i in keep - 1 downTo 1) {
            val src = File(dir, "kasane.log.$i")
            if (src.exists()) src.renameTo(File(dir, "kasane.log.${i + 1}"))
        }
        File(dir, "kasane.log.$keep").delete()
        file.renameTo(File(dir, "kasane.log.1"))
    }

    companion object {
        /** Rotated and current log files age out after 7 days; size is bounded by rotation. */
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

        fun stackTraceOf(t: Throwable): String {
            val sw = java.io.StringWriter()
            t.printStackTrace(java.io.PrintWriter(sw))
            return sw.toString().trimEnd()
        }
    }
}
