package cord.kasane.studio

import androidx.compose.ui.graphics.Color
import cord.kasane.studio.theme.StudioRoles
import cord.kasane.studio.theme.StudioThemeMode
import cord.kasane.studio.theme.studioColors
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** docs/design-tokens.json is the platform-neutral copy of the tokens; code and JSON must not drift apart. */
class TokensDriftTest {
    private val json: String by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "docs/design-tokens.json").exists()) dir = dir.parentFile
        checkNotNull(dir) { "docs/design-tokens.json not found" }.resolve("docs/design-tokens.json").readText()
    }

    private fun hex(c: Color): String = "#%06X".format(c.toArgb24())
    private fun Color.toArgb24(): Int = ((red * 255 + 0.5f).toInt() shl 16) or ((green * 255 + 0.5f).toInt() shl 8) or (blue * 255 + 0.5f).toInt()

    private fun section(from: String, to: String): String = json.substringAfter("\"$from\":").substringBefore("\"$to\":")

    private fun roleBlock(name: String, within: String = json): String {
        val m = Regex("\"$name\":\\s*\\{([^}]*)\\}").find(within) ?: error("no \"$name\" block in design-tokens.json")
        return m.groupValues[1]
    }
    private fun themeHex(block: String, theme: String) = Regex("\"$theme\":\\s*\"(#[0-9A-Fa-f]{6})\"").find(block)?.groupValues?.get(1)?.uppercase() ?: error("no $theme in $block")

    @Test fun rampMatchesTheJson() {
        val roles = mapOf("stage" to { c: cord.kasane.studio.theme.StudioColors -> c.stage }, "ground" to { c -> c.ground }, "raised" to { c -> c.raised },
            "control" to { c -> c.control }, "track" to { c -> c.track }, "line" to { c -> c.line }, "lineStrong" to { c -> c.lineStrong },
            "inkFaint" to { c -> c.inkFaint }, "inkSecondary" to { c -> c.inkSecondary }, "inkBody" to { c -> c.inkBody }, "inkPrimary" to { c -> c.inkPrimary })
        for ((name, pick) in roles) {
            val block = roleBlock(name, section("ramp", "brand"))
            for (mode in StudioThemeMode.entries) assertEquals(themeHex(block, mode.name.lowercase()), hex(pick(studioColors(mode))), "$name/$mode")
        }
    }

    @Test fun brandMatchesTheJson() {
        val brand = mapOf("sung" to { c: cord.kasane.studio.theme.StudioColors -> c.sung }, "fill" to { c -> c.fill }, "voice2" to { c -> c.voice2 },
            "paper" to { c -> c.paper }, "paperInk" to { c -> c.paperInk }, "wipeTint" to { c -> c.wipeTint })
        for ((name, pick) in brand) {
            val block = roleBlock(name, section("brand", "channels"))
            for (mode in StudioThemeMode.entries) assertEquals(themeHex(block, mode.name.lowercase()), hex(pick(studioColors(mode))), "$name/$mode")
        }
    }

    @Test fun typeRolesMatchTheJson() {
        for (r in StudioRoles.all) {
            val b = roleBlock(r.name, section("roles", "radiiDp"))
            fun num(key: String) = Regex("\"$key\":\\s*(-?[0-9.]+)").find(b)?.groupValues?.get(1)?.toFloat()
            assertEquals(r.size, num("size"), "${r.name} size")
            assertEquals(r.line, num("line"), "${r.name} line")
            assertEquals(r.axes.wght.toFloat(), num("wght"), "${r.name} wght")
            assertEquals(r.axes.wdth, num("wdth"), "${r.name} wdth")
            assertEquals(r.axes.opsz, num("opsz"), "${r.name} opsz")
            assertEquals(r.tracking, num("tracking") ?: 0f, "${r.name} tracking")
            assertEquals(r.tnum, b.contains("\"tnum\": true"), "${r.name} tnum")
        }
        assertTrue(StudioRoles.all.size == 11)
    }
}
