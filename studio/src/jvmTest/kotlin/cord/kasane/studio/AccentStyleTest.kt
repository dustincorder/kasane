package cord.kasane.studio

import androidx.compose.ui.graphics.Color
import cord.kasane.studio.theme.AccentStyle
import cord.kasane.studio.theme.StudioThemeMode
import cord.kasane.studio.theme.accentFromSeed
import cord.kasane.studio.theme.studioColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What the former Monet styles promised, now on the Studio accent engine. */
class AccentStyleTest {
    private val teto = 0xFFDF2B52.toInt()
    private val amber = 0xFFE0A030.toInt()
    private val dark = StudioThemeMode.Dark

    @Test fun vibrantRedStaysSaturatedAndTonalIsSofter() {
        val vibrant = accentFromSeed(teto, dark, style = AccentStyle.Vibrant).sung
        val tonal = accentFromSeed(teto, dark, style = AccentStyle.Tonal).sung
        assertTrue(vibrant.red > 0.80f && vibrant.green < 0.45f, "Vibrant red must not wash out: $vibrant")
        assertTrue(tonal.green > vibrant.green, "Tonal is softer than Vibrant")
    }

    @Test fun expressiveRotatesAnAmberSeedAwayFromYellow() {
        val vibrant = accentFromSeed(amber, dark, style = AccentStyle.Vibrant).sung
        val expressive = accentFromSeed(amber, dark, style = AccentStyle.Expressive).sung
        assertTrue(vibrant.blue < 0.45f, "Vibrant amber stays warm: $vibrant")
        assertTrue(expressive.blue > expressive.green && expressive.blue > 0.6f, "Expressive amber rotates into violet: $expressive")
    }

    @Test fun neutralIsNearlyGray() {
        val c = accentFromSeed(teto, dark, style = AccentStyle.Neutral).sung
        assertTrue(maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue) < 0.2f, "Neutral accent should be low chroma: $c")
    }

    @Test fun everyStyleKeepsTheContrastLimits() {
        for (mode in StudioThemeMode.entries) for (style in AccentStyle.entries) {
            val base = studioColors(mode)
            val a = accentFromSeed(amber, mode, base, style)
            assertTrue(cord.kasane.studio.theme.StudioContrast.ratio(a.sung, base.ground) >= 4.5, "$mode $style sung")
            assertTrue(cord.kasane.studio.theme.StudioContrast.ratio(Color.White, a.fill) >= 4.5, "$mode $style fill")
        }
    }

    @Test fun pureBlackStaysBlackEvenWithTintedSurfaces() {
        val c = studioColors(StudioThemeMode.Amoled, tintHue = 80.0)
        assertEquals(Color.Black, c.ground); assertEquals(Color.Black, c.stage)
    }

    @Test fun tintingMovesTheNeutralRampButNotTheInk() {
        val plain = studioColors(StudioThemeMode.Dark)
        val tinted = studioColors(StudioThemeMode.Dark, tintHue = 80.0)
        assertNotEquals(plain.raised, tinted.raised)
        assertTrue(cord.kasane.studio.theme.StudioContrast.ratio(tinted.inkSecondary, tinted.raised) >= 4.5)
    }
}
