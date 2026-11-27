package cord.kasane.music.diagnostics

/**
 * Installs a `Thread.UncaughtExceptionHandler` that writes a [CrashRecord] through [store]
 * when [enabled] is on, then chains to the previously installed handler (JVM default: print
 * + die). Install once at process start — [install] is a no-op on repeat calls.
 */
object CrashHandler {
    @Volatile private var installed = false

    fun install(store: CrashStore, info: DiagnosticsInfo, enabled: () -> Boolean = { true }) {
        synchronized(this) {
            if (installed) return
            installed = true
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                DiagLog.e("crash", "uncaught on ${thread.name}: ${throwable.javaClass.name}", throwable)
                if (enabled()) store.capture(info, thread, throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** Test hook — the JVM gives no way to uninstall; kept package-visible for tests only. */
    internal fun resetForTest() {
        installed = false
    }
}
