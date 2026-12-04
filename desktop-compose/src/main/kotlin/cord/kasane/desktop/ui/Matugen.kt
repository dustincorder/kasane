package cord.kasane.desktop.ui

import androidx.compose.ui.graphics.Color
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * matugen integration — the Linux equivalent of Android's wallpaper dynamic colors. When the user
 * runs matugen (a Material You palette generator), Kasane reads the palette it derives from the
 * current wallpaper and applies the accent roles (design-system: dynamic colour touches accents
 * only, surfaces stay charcoal). The generator runs with `--dry-run`, so no user templates are
 * rewritten — only the JSON palette is consumed; the user's own matugen config (contrast, scheme
 * type) is honoured automatically because matugen reads it itself.
 */
object Matugen {

    private val json = Json { ignoreUnknownKeys = true }

    private var cachedAvailability: Boolean? = null

    fun available(): Boolean = cachedAvailability ?: runCatching {
        val p = ProcessBuilder("matugen", "--version").redirectErrorStream(true).start()
        if (!p.waitFor(1200, TimeUnit.MILLISECONDS)) {
            p.destroyForcibly()
            return@runCatching false
        }
        p.exitValue() == 0
    }.getOrDefault(false).also { cachedAvailability = it }

    /** The accent roles Kasane recolours from a dynamic palette. */
    data class Accents(
        val primary: Color, val onPrimary: Color, val primaryContainer: Color, val onPrimaryContainer: Color,
        val secondary: Color, val onSecondary: Color, val secondaryContainer: Color, val onSecondaryContainer: Color,
        val tertiary: Color, val onTertiary: Color, val tertiaryContainer: Color, val onTertiaryContainer: Color,
        val inversePrimary: Color,
    )

    private fun parseHex(value: String?): Color? = runCatching {
        val hex = value?.removePrefix("#") ?: return null
        when (hex.length) {
            6 -> Color(0xFF000000 or hex.toLong(16))
            8 -> Color(hex.toLong(16))
            else -> null
        }
    }.getOrNull()

    /**
     * The current wallpaper, best source first. awww/swww is what niri/Hyprland/sway rices use and
     * answers directly; the plasma desktop config covers KDE sessions. KDE wallpaper packages
     * resolve to the smallest bundled image — matugen downsamples internally, so a small source is
     * the same palette for less work.
     */
    fun wallpaperPath(): String? {
        for (daemon in listOf("awww", "swww")) {
            runCatching {
                val p = ProcessBuilder(daemon, "query").redirectErrorStream(true).start()
                if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly()
                    return@runCatching
                }
                val out = p.inputStream.bufferedReader().readText()
                if (p.exitValue() != 0) return@runCatching
                // awww query: "<output>: <geometry>, scale: 1, currently displaying: image: <path>"
                val path = Regex("currently displaying: image: (.+)$").find(out)?.groupValues?.get(1)?.trim()
                if (!path.isNullOrBlank() && File(path).isFile) return path
            }
        }
        val home = System.getProperty("user.home") ?: return null
        val config = File(home, ".config/plasma-org.kde.plasma.desktop-appletsrc")
        if (!config.isFile) return null
        return plasmaWallpaper(config.readText())
    }

    /** The wallpaper entry in a plasma desktop config: user images win over distribution defaults. */
    fun selectImageEntry(configText: String): String? {
        val images = Regex("(?m)^Image=(.+)$").findAll(configText)
            .map { it.groupValues[1].trim().removePrefix("file://") }
            .filter { it.isNotBlank() }
            .toList()
        return images.firstOrNull { !it.startsWith("/usr/share") } ?: images.firstOrNull()
    }

    /** The plasma-config entry resolved to an existing image file (KDE packages unpack to the smallest bundled image). */
    fun plasmaWallpaper(configText: String): String? {
        val userImage = selectImageEntry(configText) ?: return null
        val file = File(userImage)
        if (file.isFile) return file.absolutePath
        val imagesDir = File(file, "contents/images")
        if (!imagesDir.isDirectory) return null
        return imagesDir.listFiles()?.filter { it.isFile }
            ?.minByOrNull { it.length() }
            ?.absolutePath
    }

    /** The fingerprint the watcher compares — the resolved wallpaper path itself. */
    private fun wallpaperFingerprint(): String? = wallpaperPath()

    /** matugen's palette for [wallpaper] as role → color maps for both modes, or null on any failure. */
    fun palette(wallpaper: String): Map<String, Map<String, Color>>? = runCatching {
        val p = ProcessBuilder("matugen", "image", wallpaper, "--json", "hex", "--dry-run")
            .redirectErrorStream(true).start()
        if (!p.waitFor(6, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return null
        }
        val text = p.inputStream.bufferedReader().readText()
        if (p.exitValue() != 0 || text.isBlank()) return null
        // matugen emits colors.<role>.<dark|light|default>.color — invert it into mode → role → color.
        val colors = json.parseToJsonElement(text).jsonObject["colors"]?.jsonObject ?: return null
        val byMode = mutableMapOf("dark" to mutableMapOf<String, Color>(), "light" to mutableMapOf<String, Color>())
        for ((role, modes) in colors) {
            val modeObj = runCatching { modes.jsonObject }.getOrNull() ?: continue
            for (mode in listOf("dark", "light")) {
                val hex = modeObj[mode]?.jsonObject?.get("color")?.jsonPrimitive?.content
                parseHex(hex)?.let { byMode.getValue(mode)[role] = it }
            }
        }
        byMode.mapValues { it.value.toMap() }
    }.getOrNull()

    fun accents(roles: Map<String, Color>?): Accents? {
        roles ?: return null
        fun role(name: String) = roles[name]
        return Accents(
            primary = role("primary") ?: return null,
            onPrimary = role("on_primary") ?: return null,
            primaryContainer = role("primary_container") ?: return null,
            onPrimaryContainer = role("on_primary_container") ?: return null,
            secondary = role("secondary") ?: return null,
            onSecondary = role("on_secondary") ?: return null,
            secondaryContainer = role("secondary_container") ?: return null,
            onSecondaryContainer = role("on_secondary_container") ?: return null,
            tertiary = role("tertiary") ?: return null,
            onTertiary = role("on_tertiary") ?: return null,
            tertiaryContainer = role("tertiary_container") ?: return null,
            onTertiaryContainer = role("on_tertiary_container") ?: return null,
            inversePrimary = role("inverse_primary") ?: return null,
        )
    }

    /** Full chain: wallpaper → matugen → accents for the given mode. Null anywhere means no dynamic color. */
    fun detect(dark: Boolean): Accents? {
        if (!available()) return null
        val wallpaper = wallpaperPath() ?: return null
        val palette = palette(wallpaper) ?: return null
        return accents(palette[if (dark) "dark" else "light"])
    }

    /**
     * Polls the wallpaper source on a daemon thread (every 4 s — a cheap daemon query, and wallpaper
     * daemons expose no change signal) and fires when the image changes. Returns a stop function.
     */
    fun watchWallpaper(onChange: () -> Unit): () -> Unit {
        var running = true
        var last = wallpaperFingerprint()
        val thread = Thread {
            while (running) {
                Thread.sleep(4_000)
                val now = runCatching { wallpaperFingerprint() }.getOrDefault(last)
                if (now != last) {
                    last = now
                    runCatching { onChange() }
                }
            }
        }
        thread.isDaemon = true
        thread.name = "kasane-matugen-watch"
        thread.start()
        return { running = false }
    }
}
