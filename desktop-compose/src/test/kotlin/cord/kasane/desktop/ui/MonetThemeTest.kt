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
        assertTrue(vibrant.primary.red > 0.80f)
        assertTrue(vibrant.primary.green < 0.35f, "Vibrant red must not wash out into pastel pink: ${vibrant.primary}")
        assertTrue(tonal.primary.green > vibrant.primary.green, "Tonal should be softer pastel than Vibrant")
        assertEquals(Color.White, vibrant.onPrimary)
    }

    @Test
    fun expressiveProducesDramaticallyShiftedHueFromYellowAmberSeed() {
        val amber = Color(0xFFE0A030)
        val vibrant = seedColorScheme(amber, dark = true, monetStyle = MonetStyle.VIBRANT)
        val expressive = seedColorScheme(amber, dark = true, monetStyle = MonetStyle.EXPRESSIVE)
        assertTrue(vibrant.primary.blue < 0.35f, "Vibrant amber should stay warm gold: ${vibrant.primary}")
        assertTrue(expressive.primary.blue > 0.75f && expressive.primary.blue > expressive.primary.green,
            "Expressive amber must rotate into violet-magenta instead of staying yellow: ${expressive.primary}")
        assertNotEquals(expressive.primaryContainer, expressive.secondaryContainer)
        assertNotEquals(expressive.secondaryContainer, expressive.tertiaryContainer)
    }

    @Test
    fun pureBlackForcesTrueZeroBlackAcrossAllPrimarySurfacesEvenWhenTintSurfacesEnabled() {
        val amber = Color(0xFFA07C1B)
        val amoledNeutral = seedColorScheme(amber, dark = true, monetStyle = MonetStyle.VIBRANT, neutralSurfaces = true, pureBlack = true)
        val amoledTinted = seedColorScheme(amber, dark = true, monetStyle = MonetStyle.VIBRANT, neutralSurfaces = false, pureBlack = true)

        for (s in listOf(amoledNeutral, amoledTinted)) {
            assertEquals(Color.Black, s.background)
            assertEquals(Color.Black, s.surface)
            assertEquals(Color.Black, s.surfaceDim)
            assertEquals(Color.Black, s.surfaceContainerLowest)
            assertEquals(Color.Black, s.surfaceContainerLow, "Settings cards, rails, player bar, queue & dialogs must be #000000")
            assertEquals(Color.Black, s.surfaceContainer, "Navigation bars & containers must be #000000")
            assertEquals(Color.Transparent, s.surfaceTint, "M3 tonal elevation must not add coloured haze over #000000 dialogs/menus")
        }
        // Subtle border & floating-pill accent whisper still distinguishes tinted vs untinted OLED
        assertNotEquals(amoledNeutral.outlineVariant, amoledTinted.outlineVariant)
        assertNotEquals(amoledNeutral.surfaceContainerHigh, amoledTinted.surfaceContainerHigh)
    }
}
