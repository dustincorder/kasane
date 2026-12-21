package cord.kasane.studio

import cord.kasane.studio.gallery.StudioGallery
import cord.kasane.studio.theme.StudioThemeMode
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioGoldenTest {
    private val width = 412
    private val height = 2260

    private fun shot(name: String, mode: StudioThemeMode, rtl: Boolean = false, scale: Float = 1f) =
        GoldenImages.assertMatches(name, GoldenImages.render(width, height) { StudioGallery(mode, rtl, scale) })

    @Test fun galleryDark() = shot("gallery-dark", StudioThemeMode.Dark)
    @Test fun galleryLight() = shot("gallery-light", StudioThemeMode.Light)
    @Test fun galleryAmoled() = shot("gallery-amoled", StudioThemeMode.Amoled)
    @Test fun galleryDarkRtl() = shot("gallery-dark-rtl", StudioThemeMode.Dark, rtl = true)

    @Test fun diffDetectsAChange() {
        val a = GoldenImages.render(412, 200) { StudioGallery(StudioThemeMode.Dark) }
        val b = GoldenImages.render(412, 200) { StudioGallery(StudioThemeMode.Light) }
        assertNull(GoldenImages.diff(a, a))
        assertTrue(GoldenImages.diff(a, b) != null, "the comparison must notice a different theme")
    }
}
