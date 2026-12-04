package cord.kasane.desktop

import cord.kasane.desktop.ui.Matugen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
        val root = createTempDir()
        val pack = File(root, "pack")
        val images = File(pack, "contents/images").apply { mkdirs() }
        File(images, "3200x2000.jpg").writeBytes(ByteArray(2000))
        val small = File(images, "1920x1200.jpg").apply { writeBytes(ByteArray(1000)) }
        assertEquals(small.absolutePath, Matugen.plasmaWallpaper("Image=${pack.absolutePath}\n"))
    }

    @Test
    fun `plain file path passes through`() {
        val root = createTempDir()
        val img = File(root, "wall.jpg").apply { writeBytes(ByteArray(10)) }
        assertEquals(img.absolutePath, Matugen.plasmaWallpaper("Image=file://${img.absolutePath}\n"))
    }

    @Test
    fun `accents require the full role set`() {
        assertNull(Matugen.accents(emptyMap()))
        assertNull(Matugen.accents(null))
    }
}
