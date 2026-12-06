package cord.kasane.desktop

import com.sun.jna.NativeLibrary

/**
 * Tiling Wayland compositors (niri, sway, Hyprland, …) do not reparent client windows, and the
 * X11 AWT toolkit running under XWayland misreads the window geometry: the component keeps its
 * self-assigned size, the Compose scene paints only that extent, and everything the WM grew the
 * window by stays unrendered black. JDK reads `_JAVA_AWT_WM_NONREPARENTING` through native
 * getenv() at the first XToolkit use — a Java system property cannot reach it — so the variable
 * must enter the process environment via putenv(3) before any AWT class initializes. Detection
 * is conditional: reparenting desktops (KDE, GNOME) are unaffected. `KASANE_FORCE_NONREPARENTING=1`
 * forces the mode, a user-set `_JAVA_AWT_WM_NONREPARENTING` is respected as-is.
 */
object TilingWm {
    private val TILE_MARKERS = listOf("niri", "sway", "hyprland", "i3", "bspwm", "river", "wayfire", "dwm", "qtile", "cosmic")

    fun isTilingSession(env: (String) -> String?): Boolean {
        val names = listOfNotNull(env("XDG_CURRENT_DESKTOP"), env("XDG_SESSION_DESKTOP")).joinToString(":").lowercase()
        if (TILE_MARKERS.any { names.contains(it) }) return true
        // Sway/Hyprland leave their IPC sockets in the environment even when XDG vars are custom.
        if (env("SWAYSOCK") != null || env("HYPRLAND_INSTANCE_SIGNATURE") != null || env("NIRI_SOCKET") != null) return true
        // Last resort: the niri IPC socket exists in the session runtime dir even when the app was
        // launched through a chain that lost the XDG vars (gradle daemon, systemd units, wrappers).
        val runtimeDir = env("XDG_RUNTIME_DIR") ?: "/run/user/" + runCatching {
            com.sun.jna.NativeLibrary.getInstance("c").getFunction("getuid").invokeInt(arrayOf())
        }.getOrDefault(1000)
        return runCatching {
            java.io.File(runtimeDir).listFiles { f -> f.name.startsWith("niri.") && f.name.endsWith(".sock") }?.isNotEmpty() == true
        }.getOrDefault(false)
    }

    /**
     * Sets `_JAVA_AWT_WM_NONREPARENTING=1` in the native environment when the session is a tiling
     * compositor and the user has not chosen a value. Must run before the first AWT class load —
     * after XToolkit initialization the variable is cached and a late write is a no-op. Returns
     * what happened for the startup log.
     */
    fun applyNonReparentingIfNeeded(env: (String) -> String? = System::getenv): String {
        if (env("_JAVA_AWT_WM_NONREPARENTING") != null) return "user-set"
        if (env("KASANE_FORCE_NONREPARENTING") != "1" && !isTilingSession(env)) return "reparenting-wm"
        return runCatching {
            val libc = NativeLibrary.getInstance("c")
            libc.getFunction("setenv").invokeInt(arrayOf<Any>("_JAVA_AWT_WM_NONREPARENTING", "1", 1))
            "applied"
        }.getOrElse { "failed: ${it.message}" }
    }
}
