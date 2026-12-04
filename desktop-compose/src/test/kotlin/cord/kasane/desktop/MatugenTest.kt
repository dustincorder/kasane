package cord.kasane.desktop

import cord.kasane.desktop.ui.Matugen
import cord.kasane.ui.settings.MonetStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class MatugenTest {

    @Test
    fun `user wallpaper wins over distribution default`() {
        val config = """
[Containments][4][Wallpaper][org.kde.image][General]
Image=/usr/share/wallpapers/cachyos-wallpapers/north.png
[Containments][5][Wallpaper][org.kde.image][General]
Image=file:///home/user/.local/share/wallpapers/pack
""".trimIndent()
        assertEquals("/home/user/.local/share/wallpapers/pack", Matugen.selectImageEntry(config))
    }

    @Test
    fun `distribution wallpaper is the fallback`() {
        val config = "Image=/usr/share/wallpapers/distro.png\n"
        assertEquals("/usr/share/wallpapers/distro.png", Matugen.selectImageEntry(config))
    }

    @Test
    fun `empty config yields nothing`() {
        assertNull(Matugen.selectImageEntry(""))
    }

    @Test
    fun `kde package resolves to the smallest bundled image`() {
        val root = createTempDirectory("matugen-kde").toFile()
        val pack = File(root, "pack")
        val images = File(pack, "contents/images").apply { mkdirs() }
        File(images, "3200x2000.jpg").writeBytes(ByteArray(2000))
        val small = File(images, "1920x1200.jpg").apply { writeBytes(ByteArray(1000)) }
        assertEquals(small.absolutePath, Matugen.plasmaWallpaper("Image=${pack.absolutePath}\n"))
    }

    @Test
    fun `plain file path passes through`() {
        val root = createTempDirectory("matugen-file").toFile()
        val img = File(root, "wall.jpg").apply { writeBytes(ByteArray(10)) }
        assertEquals(img.absolutePath, Matugen.plasmaWallpaper("Image=file://${img.absolutePath}\n"))
    }

    @Test
    fun `daemon query parser handles multi-monitor awww output`() {
        val root = createTempDirectory("matugen-awww").toFile()
        val img = File(root, "makoto-junk-food.jpg").apply { writeBytes(ByteArray(16)) }
        val raw = """
            : HDMI-A-1: 1366x768, scale: 1, currently displaying: image: ${img.absolutePath}
            : DP-1: 2560x1440, scale: 1.5, currently displaying: color: 000000
        """.trimIndent()
        assertEquals(img.absolutePath, Matugen.parseDaemonQuery(raw))
        assertEquals("makoto-junk-food", Matugen.cleanWallpaperLabel(img.absolutePath))
    }

    @Test
    fun `monet styles map to distinct matugen scheme types`() {
        assertEquals("scheme-vibrant", Matugen.schemeTypeFor(MonetStyle.VIBRANT))
        assertEquals("scheme-tonal-spot", Matugen.schemeTypeFor(MonetStyle.TONAL))
        assertEquals("scheme-expressive", Matugen.schemeTypeFor(MonetStyle.EXPRESSIVE))
        assertEquals("scheme-fidelity", Matugen.schemeTypeFor(MonetStyle.FIDELITY))
        assertEquals("scheme-neutral", Matugen.schemeTypeFor(MonetStyle.NEUTRAL))
    }

    @Test
    fun `accents require the full role set`() {
        assertNull(Matugen.accents(emptyMap()))
        assertNull(Matugen.accents(null))
    }
}
