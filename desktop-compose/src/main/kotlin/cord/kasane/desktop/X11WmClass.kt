package cord.kasane.desktop

/**
 * Under X11/XWayland the JDK names every window's WM_CLASS after the main class
 * (`cord-kasane-desktop-MainKt`), so desktops that match windows to launchers by
 * `StartupWMClass` (KDE task manager, GNOME dash) show the running window as a second,
 * unrelated app, and stable and nightly windows share one class. The toolkit keeps that name in
 * a private static field that windows read when they are created; setting it right after the
 * toolkit initializes and before the first window gives each channel the class its desktop entry
 * declares. Needs `--add-opens java.desktop/sun.awt.X11=ALL-UNNAMED`.
 */
object X11WmClass {
    fun apply(wmClass: String): String {
        val toolkit = java.awt.Toolkit.getDefaultToolkit()
        if (toolkit.javaClass.name != "sun.awt.X11.XToolkit") return "not-x11 (${toolkit.javaClass.simpleName})"
        return runCatching {
            toolkit.javaClass.getDeclaredField("awtAppClassName").apply { isAccessible = true }.set(null, wmClass)
            wmClass
        }.getOrElse { "failed: ${it.javaClass.simpleName}: ${it.message}" }
    }
}
