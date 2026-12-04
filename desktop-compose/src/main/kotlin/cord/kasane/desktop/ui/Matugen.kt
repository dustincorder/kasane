package cord.kasane.desktop.ui

import androidx.compose.ui.graphics.Color
import cord.kasane.ui.settings.MonetStyle
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * matugen integration — the Linux equivalent of Android's wallpaper dynamic colors.
 * Runs `matugen image <wallpaper> --type <scheme> --json hex --dry-run` so the user's chosen
 * [MonetStyle] (`scheme-vibrant`, `scheme-tonal-spot`, `scheme-expressive`, `scheme-fidelity`,
 * `scheme-neutral`) produces matugen's true full palette without rewriting user templates.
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

    /** Full accent + optional surface roles extracted from matugen, plus wallpaper metadata. */
    data class Accents(
        val primary: Color, val onPrimary: Color, val primaryContainer: Color, val onPrimaryContainer: Color,
        val secondary: Color, val onSecondary: Color, val secondaryContainer: Color, val onSecondaryContainer: Color,
        val tertiary: Color, val onTertiary: Color, val tertiaryContainer: Color, val onTertiaryContainer: Color,
        val inversePrimary: Color,
        val background: Color? = null,
        val onBackground: Color? = null,
        val surface: Color? = null,
        val onSurface: Color? = null,
        val onSurfaceVariant: Color? = null,
        val surfaceContainerLowest: Color? = null,
        val surfaceContainerLow: Color? = null,
        val surfaceContainer: Color? = null,
        val surfaceContainerHigh: Color? = null,
        val surfaceContainerHighest: Color? = null,
        val outline: Color? = null,
        val outlineVariant: Color? = null,
        val sourceColor: Color? = null,
        val wallpaperLabel: String? = null,
    )

    private fun parseHex(value: String?): Color? = runCatching {
        val hex = value?.removePrefix("#") ?: return null
        when (hex.length) {
            6 -> Color(0xFF000000 or hex.toLong(16))
            8 -> Color(hex.toLong(16))
            else -> null
        }
    }.getOrNull()

    fun schemeTypeFor(style: MonetStyle): String = when (style) {
        MonetStyle.VIBRANT -> "scheme-vibrant"
        MonetStyle.TONAL -> "scheme-tonal-spot"
        MonetStyle.EXPRESSIVE -> "scheme-expressive"
        MonetStyle.FIDELITY -> "scheme-fidelity"
        MonetStyle.NEUTRAL -> "scheme-neutral"
    }

    /** Extracts the first existing image path from `awww query` / `swww query` multi-line output. */
    internal fun parseDaemonQuery(output: String): String? =
        Regex("(?m)currently displaying:\\s*image:\\s*(.+)$")
            .findAll(output)
            .map { it.groupValues[1].trim() }
            .firstOrNull { it.isNotBlank() && File(it).isFile }

    /**
     * Current wallpaper path, best source first:
     * 1. `awww` / `swww query` (live Wayland wallpaper daemons on niri/Hyprland/sway)
     * 2. `~/.local/share/niri/wallpapers/current.jpg` (resolved symlink target on niri setups)
     * 3. KDE Plasma `plasma-org.kde.plasma.desktop-appletsrc`
     */
    fun wallpaperPath(): String? {
        for (daemon in listOf("awww", "swww")) {
            val found = runCatching {
                val p = ProcessBuilder(daemon, "query").redirectErrorStream(true).start()
                if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly()
                    return@runCatching null
                }
                val out = p.inputStream.bufferedReader().readText()
                if (p.exitValue() != 0) null else parseDaemonQuery(out)
            }.getOrNull()
            if (found != null) return runCatching { File(found).canonicalPath }.getOrDefault(found)
        }
        val home = System.getProperty("user.home") ?: return null
        val niriCurrent = File(home, ".local/share/niri/wallpapers/current.jpg")
        if (niriCurrent.isFile) {
            return runCatching { niriCurrent.canonicalPath }.getOrDefault(niriCurrent.absolutePath)
        }
        val config = File(home, ".config/plasma-org.kde.plasma.desktop-appletsrc")
        if (!config.isFile) return null
        return plasmaWallpaper(config.readText())
    }

    /** Clean human-readable wallpaper stem without exposing filesystem paths in UI. */
    fun cleanWallpaperLabel(path: String?): String? =
        path?.let { File(it).nameWithoutExtension.replace('_', ' ').trim().takeIf(String::isNotBlank) }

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

    /** Fingerprint watched for live updates: canonical wallpaper path + file mtime. */
    private fun wallpaperFingerprint(): String? {
        val p = wallpaperPath() ?: return null
        val mtime = runCatching { File(p).lastModified() }.getOrDefault(0L)
        return "$p@$mtime"
    }

    /** matugen's palette for [wallpaper] and [monetStyle] as mode → role → color maps, or null on failure. */
    fun palette(wallpaper: String, monetStyle: MonetStyle = MonetStyle.TONAL): Map<String, Map<String, Color>>? = runCatching {
        val schemeType = schemeTypeFor(monetStyle)
        val p = ProcessBuilder("matugen", "image", wallpaper, "--type", schemeType, "--json", "hex", "--dry-run")
            .redirectErrorStream(true).start()
        if (!p.waitFor(6, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return null
        }
        val text = p.inputStream.bufferedReader().readText()
        if (p.exitValue() != 0 || text.isBlank()) return null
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

    fun accents(roles: Map<String, Color>?, wallpaperLabel: String? = null): Accents? {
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
            background = role("background"),
            onBackground = role("on_background"),
            surface = role("surface"),
            onSurface = role("on_surface"),
            onSurfaceVariant = role("on_surface_variant"),
            surfaceContainerLowest = role("surface_container_lowest"),
            surfaceContainerLow = role("surface_container_low"),
            surfaceContainer = role("surface_container"),
            surfaceContainerHigh = role("surface_container_high"),
            surfaceContainerHighest = role("surface_container_highest"),
            outline = role("outline"),
            outlineVariant = role("outline_variant"),
            sourceColor = role("source_color"),
            wallpaperLabel = wallpaperLabel,
        )
    }

    /** Full chain: wallpaper → matugen (`--type <monetStyle>`) → full accents + surfaces for the given mode. */
    fun detect(dark: Boolean, monetStyle: MonetStyle = MonetStyle.VIBRANT): Accents? {
        if (!available()) return null
        val wallpaper = wallpaperPath() ?: return null
        val palette = palette(wallpaper, monetStyle) ?: return null
        return accents(palette[if (dark) "dark" else "light"], cleanWallpaperLabel(wallpaper))
    }

    /** Polls the wallpaper source every 4 s on a daemon thread and fires when the image changes. */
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
