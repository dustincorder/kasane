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
        // Vibrant stays warm gold (red & green high, blue low), while Expressive rotates +240° into violet-magenta (blue high!)
        assertTrue(vibrant.primary.blue < 0.35f, "Vibrant amber should stay warm gold: ${vibrant.primary}")
        assertTrue(expressive.primary.blue > 0.75f && expressive.primary.blue > expressive.primary.green,
            "Expressive amber must rotate into violet-magenta instead of staying yellow: ${expressive.primary}")
        assertNotEquals(expressive.primaryContainer, expressive.secondaryContainer)
        assertNotEquals(expressive.secondaryContainer, expressive.tertiaryContainer)
    }

    @Test
    fun pureBlackAndSurfaceTintingCoexistWithoutWipingTint() {
        val neutral = seedColorScheme(TetoRedSeed, dark = true, monetStyle = MonetStyle.VIBRANT, neutralSurfaces = true, pureBlack = false)
        val tinted = seedColorScheme(TetoRedSeed, dark = true, monetStyle = MonetStyle.VIBRANT, neutralSurfaces = false, pureBlack = false)
        val amoledNeutral = seedColorScheme(TetoRedSeed, dark = true, monetStyle = MonetStyle.VIBRANT, neutralSurfaces = true, pureBlack = true)
        val amoledTinted = seedColorScheme(TetoRedSeed, dark = true, monetStyle = MonetStyle.VIBRANT, neutralSurfaces = false, pureBlack = true)

        assertEquals(Color.Black, amoledNeutral.background)
        assertEquals(Color.Black, amoledTinted.background)
        assertNotEquals(Color.Black, neutral.background)
        assertNotEquals(neutral.surfaceContainerHigh, tinted.surfaceContainerHigh)
        assertNotEquals(amoledNeutral.surfaceContainerLow, amoledTinted.surfaceContainerLow,
            "Enabling both Pure black and Tint surfaces must keep surface containers tinted")
    }
}
