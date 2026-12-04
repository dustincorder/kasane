package cord.kasane.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import cord.kasane.ui.settings.MonetStyle
import kotlin.math.max
import kotlin.math.min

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

/** Restrained shape scale: small radii for content, larger only for sheets and the player. */
val KasaneShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun style(size: Int, line: Int, weight: FontWeight, spacing: Double) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp,
)

/** Colours come from the theme, never from the type scale, so every role works in light, dark and dynamic schemes. */
val KasaneTypography = Typography(
    headlineLarge = style(32, 40, FontWeight.Bold, -0.5),
    headlineMedium = style(26, 32, FontWeight.Bold, -0.4),
    headlineSmall = style(22, 28, FontWeight.Bold, -0.3),
    titleLarge = style(20, 26, FontWeight.SemiBold, -0.2),
    titleMedium = style(15, 20, FontWeight.SemiBold, 0.0),
    titleSmall = style(14, 19, FontWeight.Medium, 0.0),
    bodyLarge = style(15, 21, FontWeight.Normal, 0.0),
    bodyMedium = style(13, 18, FontWeight.Normal, 0.1),
    bodySmall = style(12, 16, FontWeight.Normal, 0.1),
    labelLarge = style(13, 18, FontWeight.SemiBold, 0.1),
    labelMedium = style(12, 16, FontWeight.Medium, 0.2),
    labelSmall = style(11, 15, FontWeight.Normal, 0.2),
)

/** Secondary text: the same sizes, coloured with onSurfaceVariant. */
val Typography.bodyMediumMuted: TextStyle @Composable get() = bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
val Typography.bodySmallMuted: TextStyle @Composable get() = bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
val Typography.labelMediumMuted: TextStyle @Composable get() = labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
val Typography.labelSmallMuted: TextStyle @Composable get() = labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)

private fun MonetStyle.toPaletteStyle(): PaletteStyle = when (this) {
    MonetStyle.VIBRANT -> PaletteStyle.Vibrant
    MonetStyle.TONAL -> PaletteStyle.TonalSpot
    MonetStyle.EXPRESSIVE -> PaletteStyle.Expressive
    MonetStyle.FIDELITY -> PaletteStyle.Fidelity
    MonetStyle.NEUTRAL -> PaletteStyle.Neutral
}

private fun rgbToHsv(color: Color): Triple<Float, Float, Float> {
    val r = color.red; val g = color.green; val b = color.blue
    val hi = max(r, max(g, b)); val lo = min(r, min(g, b)); val d = hi - lo
    val h = if (d == 0f) 0f else {
        val raw = when (hi) {
            r -> ((g - b) / d) % 6f
            g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        } * 60f
        if (raw < 0f) raw + 360f else raw
    }
    val s = if (hi == 0f) 0f else d / hi
    return Triple(h, s, hi)
}

/**
 * Material 3 / Monet tonal palette from a seed colour with configurable [MonetStyle],
 * optional neutral-charcoal surfaces ([neutralSurfaces] = true keeps `#0F1012` dark charcoal
 * without muddy hue tinting), and optional AMOLED [pureBlack] background in dark mode.
 */
fun seedColorScheme(
    seed: Color,
    dark: Boolean,
    monetStyle: MonetStyle = MonetStyle.VIBRANT,
    neutralSurfaces: Boolean = true,
    pureBlack: Boolean = false,
): ColorScheme {
    val amoled = dark && pureBlack
    val rawAccent = dynamicColorScheme(
        seedColor = seed,
        isDark = dark,
        isAmoled = amoled,
        style = monetStyle.toPaletteStyle(),
    )

    // Standard HCT tone-80 dark primaries wash saturated crimsons/reds/royals into baby-pink/pastel.
    // In VIBRANT and FIDELITY dark mode, preserve rich saturation with WCAG-checked foreground contrast.
    val (h, s, v) = rgbToHsv(seed)
    val accent = if (dark && (monetStyle == MonetStyle.VIBRANT || monetStyle == MonetStyle.FIDELITY) && s >= 0.42f) {
        val targetS = if (monetStyle == MonetStyle.VIBRANT) (s * 0.94f).coerceIn(0.56f, 0.84f) else s.coerceIn(0.45f, 0.90f)
        val targetV = if (monetStyle == MonetStyle.VIBRANT) 0.90f else v.coerceIn(0.76f, 0.92f)
        val vividPrimary = Color.hsv(h, targetS, targetV)
        val vividOnPrimary = if (vividPrimary.luminance() > 0.36f) Color(0xFF12060A) else Color.White
        val vividContainer = Color.hsv(h, (s * 0.80f).coerceIn(0.36f, 0.82f), 0.37f)
        val vividOnContainer = Color.hsv(h, (s * 0.22f).coerceIn(0.08f, 0.24f), 0.96f)
        rawAccent.copy(
            primary = vividPrimary,
            onPrimary = vividOnPrimary,
            primaryContainer = vividContainer,
            onPrimaryContainer = vividOnContainer,
        )
    } else {
        rawAccent
    }

    val surfaced = if (neutralSurfaces) {
        val baseNeutral = dynamicColorScheme(
            seedColor = NightlyBlueSeed,
            isDark = dark,
            isAmoled = amoled,
            style = PaletteStyle.Neutral,
        )
        // PaletteStyle.Vibrant rotates secondary +20° (turning crimson into warm brown/rust on buttons & nav pills).
        // Keep secondaryContainer aligned to the true primary hue blended with neutral charcoal unless Expressive is chosen.
        val cleanSecondaryContainer = if (monetStyle == MonetStyle.EXPRESSIVE) {
            accent.secondaryContainer
        } else {
            lerp(baseNeutral.surfaceContainerHighest, accent.primaryContainer, if (dark) 0.42f else 0.55f)
        }
        val cleanOnSecondaryContainer = if (monetStyle == MonetStyle.EXPRESSIVE) {
            accent.onSecondaryContainer
        } else {
            lerp(baseNeutral.onSurface, accent.onPrimaryContainer, 0.55f)
        }
        baseNeutral.copy(
            primary = accent.primary,
            onPrimary = accent.onPrimary,
            primaryContainer = accent.primaryContainer,
            onPrimaryContainer = accent.onPrimaryContainer,
            inversePrimary = accent.inversePrimary,
            secondary = if (monetStyle == MonetStyle.EXPRESSIVE) accent.secondary else lerp(baseNeutral.onSurfaceVariant, accent.primary, 0.65f),
            onSecondary = accent.onSecondary,
            secondaryContainer = cleanSecondaryContainer,
            onSecondaryContainer = cleanOnSecondaryContainer,
            tertiary = accent.tertiary,
            onTertiary = accent.onTertiary,
            tertiaryContainer = accent.tertiaryContainer,
            onTertiaryContainer = accent.onTertiaryContainer,
            surfaceTint = accent.primary,
        )
    } else {
        accent
    }

    return if (amoled) {
        surfaced.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceDim = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0B0C0E),
            surfaceContainer = Color(0xFF111216),
        )
    } else {
        surfaced
    }
}

/**
 * The one theme both platforms use. The caller supplies the colour scheme, so Android passes its wallpaper-derived
 * or seed-derived Monet scheme and desktop passes [seedColorScheme]; shape and type scales are common.
 */
@Composable
fun KasaneMaterialTheme(colorScheme: ColorScheme, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = colorScheme, typography = KasaneTypography, shapes = KasaneShapes, content = content)
