package cord.kasane.desktop.ui

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Linux dark-mode detection. The standard path is the xdg-desktop-portal settings service
 * (`org.freedesktop.appearance color-scheme` over D-Bus) — KDE Plasma and modern GTK desktops both
 * publish it, and it carries a change signal for live updates. GTK-only systems fall back to
 * gsettings; the KDE rc file is the last resort (Plasma 6 stopped writing a plain ColorScheme key
 * there, which is why reading the file alone misses the mode on current KDE).
 */
object SystemTheme {

    /** true = dark, false = light, null = the desktop does not say (treated as unspecified). */
    fun detect(): Boolean? = portalDark() ?: gsettingsDark() ?: kdeGlobalsDark()

    /** `uint32 1` = prefer dark, `2` = prefer light, `0`/absent = no preference. */
    fun parsePortalOutput(text: String): Boolean? =
        Regex("uint32\\s+(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()?.let { value ->
            when (value) {
                1 -> true
                2 -> false
                else -> null
            }
        }

    internal fun portalDark(): Boolean? = runCatching {
        val p = ProcessBuilder(
            "gdbus", "call", "--session",
            "--dest", "org.freedesktop.portal.Desktop",
            "--object-path", "/org/freedesktop/portal/desktop",
            "--method", "org.freedesktop.portal.Settings.Read",
            "org.freedesktop.appearance", "color-scheme",
        ).redirectErrorStream(true).start()
        if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
            p.destroyForcibly()
            return null
        }
        parsePortalOutput(p.inputStream.bufferedReader().readText())
    }.getOrNull()

    internal fun gsettingsDark(): Boolean? = runCatching {
        val p = ProcessBuilder("gsettings", "get", "org.gnome.desktop.interface", "color-scheme")
            .redirectErrorStream(true).start()
        if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
            p.destroyForcibly()
            return null
        }
        val out = p.inputStream.bufferedReader().readText()
        when {
            out.contains("prefer-dark") -> true
            out.contains("prefer-light") || out.contains("default") -> false
            else -> null
        }
    }.getOrNull()

    internal fun kdeGlobalsDark(): Boolean? {
        val kde = File(System.getProperty("user.home"), ".config/kdeglobals")
        if (!kde.isFile) return null
        return runCatching {
            val scheme = kde.readLines().firstOrNull { it.startsWith("ColorScheme=") }?.substringAfter('=') ?: return null
            scheme.contains("dark", ignoreCase = true)
        }.getOrNull()
    }

    /**
     * Watches the portal's SettingChanged signal on a daemon thread and reports the re-detected mode
     * whenever it actually changes. Returns a stop function. Systems without the portal simply never
     * fire — detection still applies at startup.
     */
    fun watch(onChange: (Boolean?) -> Unit): () -> Unit = watchInternal(initialKnown = false, initial = null, onChange = onChange)

    /** Same as [watch], reusing an already-detected [initial] value so the caller avoids a duplicate D-Bus call. */
    fun watch(initial: Boolean?, onChange: (Boolean?) -> Unit): () -> Unit = watchInternal(initialKnown = true, initial = initial, onChange = onChange)

    private fun watchInternal(initialKnown: Boolean, initial: Boolean?, onChange: (Boolean?) -> Unit): () -> Unit {
        val process = runCatching {
            ProcessBuilder(
                "dbus-monitor", "--session",
                "interface='org.freedesktop.portal.Settings',member='SettingChanged'",
            ).redirectErrorStream(true).start()
        }.getOrNull() ?: return {}
        val thread = Thread {
            var current = if (initialKnown) initial else detect()
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (!line.contains("member=SettingChanged")) return@forEachLine
                    val next = detect()
                    if (next != current) {
                        current = next
                        onChange(next)
                    }
                }
            }
        }
        thread.isDaemon = true
        thread.name = "kasane-theme-watch"
        thread.start()
        return {
            process.destroyForcibly()
        }
    }
}
