package cord.kasane.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import cord.kasane.studio.theme.AccentStyle
import cord.kasane.studio.theme.StudioAccents
import cord.kasane.studio.theme.StudioInput
import cord.kasane.studio.theme.StudioTheme
import cord.kasane.studio.theme.StudioThemeMode
import cord.kasane.studio.theme.accentFromSeed
import cord.kasane.studio.theme.seedHue
import cord.kasane.ui.settings.MonetStyle

/** Kasane Teto saturated crimson — built-in default on stable builds. */
val TetoRedSeed = Color(0xFFDF2B52)

/** Cold sapphire blue — built-in default on nightly builds. */
val NightlyBlueSeed = Color(0xFF4F8BE8)

/** Default seed when channel isn't specified (stable Teto Red). */
val FallbackSeed = TetoRedSeed

fun channelDefaultSeed(isNightly: Boolean): Color = if (isNightly) NightlyBlueSeed else TetoRedSeed

/** Curated accents shown in Settings. Each is a seed fed into the Monet palette engine. */
val AccentPresets: List<Pair<String, Color>> = listOf(
    "Teto Red" to TetoRedSeed,
    "Nightly Blue" to NightlyBlueSeed,
    "Teal" to Color(0xFF1FA6A0),
    "Green" to Color(0xFF4CAF6A),
    "Amber" to Color(0xFFE0A030),
    "Coral" to Color(0xFFE5685A),
    "Rose" to Color(0xFFD9548A),
    "Indigo" to Color(0xFF6577E0),
    "Slate" to Color(0xFF7A8A99),
)


fun MonetStyle.toAccentStyle(): AccentStyle = when (this) {
    MonetStyle.VIBRANT -> AccentStyle.Vibrant
    MonetStyle.TONAL -> AccentStyle.Tonal
    MonetStyle.EXPRESSIVE -> AccentStyle.Expressive
    MonetStyle.FIDELITY -> AccentStyle.Fidelity
    MonetStyle.NEUTRAL -> AccentStyle.Neutral
}

/**
 * The one theme both platforms use. The platform decides [dark] and the [seed]; the brand channel colour maps to the exact brand
 * accent, any other seed is reduced to the three accent roles with enforced contrast. [pureBlack] selects the AMOLED theme and
 * [tintSurfaces] leans the neutral ramp towards the seed hue.
 */
@Composable
fun KasaneStudioTheme(
    dark: Boolean,
    pureBlack: Boolean,
    seed: Color,
    tintSurfaces: Boolean,
    monetStyle: MonetStyle,
    nightlyChannel: Boolean,
    input: StudioInput,
    scale: Float = 1f,
    content: @Composable () -> Unit,
) {
    val mode = if (!dark) StudioThemeMode.Light else if (pureBlack) StudioThemeMode.Amoled else StudioThemeMode.Dark
    val accent = remember(mode, seed, monetStyle, nightlyChannel) {
        if (seed == channelDefaultSeed(nightlyChannel)) (if (nightlyChannel) StudioAccents.nightlyBlue(mode) else StudioAccents.tetoRed(mode))
        else accentFromSeed(seed.toArgb(), mode, style = monetStyle.toAccentStyle())
    }
    val tint = if (tintSurfaces) remember(seed) { seedHue(seed.toArgb()) } else null
    StudioTheme(mode, accent, scale, input, tintHue = tint, content = content)
}
