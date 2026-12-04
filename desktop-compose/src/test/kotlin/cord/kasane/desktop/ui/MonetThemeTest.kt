package cord.kasane.desktop.ui

import androidx.compose.ui.graphics.Color
import cord.kasane.ui.settings.MonetStyle
import cord.kasane.ui.theme.NightlyBlueSeed
import cord.kasane.ui.theme.TetoRedSeed
import cord.kasane.ui.theme.channelDefaultSeed
import cord.kasane.ui.theme.seedColorScheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MonetThemeTest {

    @Test
    fun channelDefaultSeedMatchesStableRedAndNightlyBlue() {
        assertEquals(TetoRedSeed, channelDefaultSeed(isNightly = false))
        assertEquals(NightlyBlueSeed, channelDefaultSeed(isNightly = true))
    }

    @Test
    fun vibrantDarkTetoRedStaysSaturatedWithCrispWhiteForeground() {
        val vibrant = seedColorScheme(TetoRedSeed, dark = true, monetStyle = MonetStyle.VIBRANT)
        val tonal = seedColorScheme(TetoRedSeed, dark = true, monetStyle = MonetStyle.TONAL)
        // Vibrant keeps high crimson saturation (green/blue channels stay low compared to pastel tonal-80)
        assertTrue(vibrant.primary.red > 0.80f)
        assertTrue(vibrant.primary.green < 0.35f, "Vibrant red must not wash out into pastel pink: ${vibrant.primary}")
        assertTrue(tonal.primary.green > vibrant.primary.green, "Tonal should be softer pastel than Vibrant")
        assertEquals(Color.White, vibrant.onPrimary)
    }

    @Test
    fun pureBlackAndSurfaceTintingProduceDistinctBackgrounds() {
        val neutral = seedColorScheme(TetoRedSeed, dark = true, monetStyle = MonetStyle.VIBRANT, neutralSurfaces = true, pureBlack = false)
        val tinted = seedColorScheme(TetoRedSeed, dark = true, monetStyle = MonetStyle.VIBRANT, neutralSurfaces = false, pureBlack = false)
        val amoled = seedColorScheme(TetoRedSeed, dark = true, monetStyle = MonetStyle.VIBRANT, neutralSurfaces = true, pureBlack = true)

        assertEquals(Color.Black, amoled.background)
        assertEquals(Color.Black, amoled.surface)
        assertNotEquals(Color.Black, neutral.background)
        assertNotEquals(neutral.surfaceContainerHigh, tinted.surfaceContainerHigh)
    }
}
