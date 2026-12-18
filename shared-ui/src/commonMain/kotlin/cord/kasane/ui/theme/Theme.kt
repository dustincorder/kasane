package cord.kasane.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import cord.kasane.ui.resources.Res
import cord.kasane.ui.resources.google_sans_flex
import org.jetbrains.compose.resources.Font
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

/** Kasane Studio shape scale (Linear x Raycast): tight 4..14.dp radii with 1.dp hairlines. */
val KasaneShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(10.dp),
    extraLarge = RoundedCornerShape(14.dp),
)

/** Extended Studio shape tokens beyond the 5-slot [Shapes] container. */
object ExpressiveShapes {
    val pill = RoundedCornerShape(8.dp)
    val largeIncreased = RoundedCornerShape(10.dp)
    val heroCard = RoundedCornerShape(12.dp)
    val connectedInner = RoundedCornerShape(4.dp)
}

private fun style(size: Int, line: Int, weight: FontWeight, spacing: Double, tnum: Boolean = false) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = spacing.sp,
    fontFeatureSettings = if (tnum) "tnum" else null,
)

/**
 * Kasane Studio type scale: tight-tracked architectural headlines paired with crisp,
 * tabular-numeric (`tnum`) metadata and label styles.
 */
val KasaneTypography = Typography(
    displayLarge = style(44, 50, FontWeight.Bold, -1.0),
    displayMedium = style(38, 44, FontWeight.Bold, -0.8),
    displaySmall = style(32, 38, FontWeight.Bold, -0.6),
    headlineLarge = style(28, 34, FontWeight.Bold, -0.5),
    headlineMedium = style(24, 30, FontWeight.SemiBold, -0.35),
    headlineSmall = style(20, 26, FontWeight.SemiBold, -0.25),
    titleLarge = style(18, 24, FontWeight.SemiBold, -0.15),
    titleMedium = style(15, 20, FontWeight.SemiBold, 0.0),
    titleSmall = style(14, 19, FontWeight.Medium, 0.0),
    bodyLarge = style(15, 21, FontWeight.Normal, 0.0),
    bodyMedium = style(13, 18, FontWeight.Normal, 0.1),
    bodySmall = style(12, 16, FontWeight.Normal, 0.1, tnum = true),
    labelLarge = style(13, 18, FontWeight.Medium, 0.1, tnum = true),
    labelMedium = style(12, 16, FontWeight.Medium, 0.15, tnum = true),
    labelSmall = style(11, 15, FontWeight.Normal, 0.15, tnum = true),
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

private fun contrastForeground(bg: Color): Color =
    if (bg.luminance() > 0.36f) Color(0xFF14080C) else Color.White

/**
 * Material 3 / Monet tonal palette from a seed colour with genuinely distinct [MonetStyle] modes:
 * - [MonetStyle.VIBRANT]: rich high-chroma primary without pastel wash-out.
 * - [MonetStyle.TONAL]: calm classic Material You tone-80 pastel.
 * - [MonetStyle.EXPRESSIVE]: bold triadic hue rotation (`+240°` primary, `+55°` secondary, `+125°` tertiary),
 *   matching `matugen --type scheme-expressive` so Expressive always produces dramatically shifted colours
 *   instead of collapsing into a 45° yellow-olive neighbour.
 * - [MonetStyle.FIDELITY]: faithful to the exact seed hue & value.
 * - [MonetStyle.NEUTRAL]: understated low-chroma monochrome/slate.
 *
 * Also supports [neutralSurfaces] (`false` = Monet-tinted surfaces) and [pureBlack] (AMOLED `#000000`
 * canvas while keeping tinted surface containers visible when both options are enabled).
 */
fun seedColorScheme(
    seed: Color,
    dark: Boolean,
    monetStyle: MonetStyle = MonetStyle.VIBRANT,
    neutralSurfaces: Boolean = true,
    pureBlack: Boolean = false,
): ColorScheme {
    val amoled = dark && pureBlack
    val (h, s, v) = rgbToHsv(seed)

    // In MaterialKolor 2.1.1, SchemeExpressive rotates 51..121° by only +45° (leaving yellow/amber seeds yellowish).
    // Rotating the Expressive seed +240° for primary and pairing distinct secondary/tertiary hues matches
    // matugen's `scheme-expressive` expectation across every hue on both Desktop and Android.
    val effectiveStyleSeed = if (monetStyle == MonetStyle.EXPRESSIVE) {
        Color.hsv((h + 240f) % 360f, s.coerceAtLeast(0.68f), v.coerceAtLeast(0.84f))
    } else {
        seed
    }

    val rawAccent = dynamicColorScheme(
        seedColor = effectiveStyleSeed,
        isDark = dark,
        isAmoled = amoled,
        style = monetStyle.toPaletteStyle(),
    )

    val accent = when {
        dark && monetStyle == MonetStyle.VIBRANT -> {
            val targetS = max(s * 0.94f, 0.64f).coerceAtMost(0.86f)
            val vividPrimary = Color.hsv(h, targetS, 0.90f)
            val vividContainer = Color.hsv(h, (targetS * 0.84f).coerceIn(0.40f, 0.82f), 0.37f)
            val vividOnContainer = Color.hsv(h, (targetS * 0.22f).coerceIn(0.08f, 0.24f), 0.96f)
            rawAccent.copy(
                primary = vividPrimary,
                onPrimary = contrastForeground(vividPrimary),
                primaryContainer = vividContainer,
                onPrimaryContainer = vividOnContainer,
            )
        }
        dark && monetStyle == MonetStyle.FIDELITY && s >= 0.35f -> {
            val fidPrimary = Color.hsv(h, s.coerceIn(0.42f, 0.90f), v.coerceIn(0.76f, 0.92f))
            val fidContainer = Color.hsv(h, (s * 0.78f).coerceIn(0.32f, 0.80f), 0.35f)
            val fidOnContainer = Color.hsv(h, (s * 0.20f).coerceIn(0.06f, 0.22f), 0.95f)
            rawAccent.copy(
                primary = fidPrimary,
                onPrimary = contrastForeground(fidPrimary),
                primaryContainer = fidContainer,
                onPrimaryContainer = fidOnContainer,
            )
        }
        monetStyle == MonetStyle.EXPRESSIVE -> {
            val expH = (h + 240f) % 360f
            val secH = (h + 55f) % 360f
            val terH = (h + 135f) % 360f
            if (dark) {
                val expPrimary = Color.hsv(expH, 0.56f, 0.95f)
                val expContainer = Color.hsv(expH, 0.66f, 0.40f)
                val sec = Color.hsv(secH, 0.44f, 0.86f)
                val secContainer = Color.hsv(secH, 0.54f, 0.34f)
                val ter = Color.hsv(terH, 0.48f, 0.88f)
                val terContainer = Color.hsv(terH, 0.56f, 0.35f)
                rawAccent.copy(
                    primary = expPrimary,
                    onPrimary = contrastForeground(expPrimary),
                    primaryContainer = expContainer,
                    onPrimaryContainer = Color.hsv(expH, 0.18f, 0.97f),
                    secondary = sec,
                    onSecondary = contrastForeground(sec),
                    secondaryContainer = secContainer,
                    onSecondaryContainer = Color.hsv(secH, 0.18f, 0.95f),
                    tertiary = ter,
                    onTertiary = contrastForeground(ter),
                    tertiaryContainer = terContainer,
                    onTertiaryContainer = Color.hsv(terH, 0.18f, 0.95f),
                )
            } else {
                val expPrimary = Color.hsv(expH, 0.74f, 0.62f)
                val sec = Color.hsv(secH, 0.62f, 0.52f)
                val ter = Color.hsv(terH, 0.64f, 0.54f)
                rawAccent.copy(
                    primary = expPrimary,
                    onPrimary = Color.White,
                    primaryContainer = Color.hsv(expH, 0.24f, 0.95f),
                    onPrimaryContainer = Color.hsv(expH, 0.78f, 0.24f),
                    secondary = sec,
                    onSecondary = Color.White,
                    secondaryContainer = Color.hsv(secH, 0.22f, 0.94f),
                    onSecondaryContainer = Color.hsv(secH, 0.72f, 0.24f),
                    tertiary = ter,
                    onTertiary = Color.White,
                    tertiaryContainer = Color.hsv(terH, 0.24f, 0.94f),
                    onTertiaryContainer = Color.hsv(terH, 0.72f, 0.24f),
                )
            }
        }
        monetStyle == MonetStyle.NEUTRAL -> {
            if (dark) {
                val neuPrimary = Color.hsv(h, (s * 0.16f).coerceAtMost(0.14f), 0.86f)
                val neuContainer = Color.hsv(h, (s * 0.18f).coerceAtMost(0.16f), 0.28f)
                rawAccent.copy(
                    primary = neuPrimary,
                    onPrimary = Color(0xFF141518),
                    primaryContainer = neuContainer,
                    onPrimaryContainer = Color(0xFFE4E6EB),
                )
            } else rawAccent
        }
        else -> rawAccent
    }

    val surfaced = if (neutralSurfaces) {
        val baseNeutral = dynamicColorScheme(
            seedColor = NightlyBlueSeed,
            isDark = dark,
            isAmoled = amoled,
            style = PaletteStyle.Neutral,
        )
        val keepStyleContainers = monetStyle == MonetStyle.EXPRESSIVE || monetStyle == MonetStyle.TONAL || monetStyle == MonetStyle.NEUTRAL
        val cleanSecondaryContainer = if (keepStyleContainers) {
            accent.secondaryContainer
        } else {
            lerp(baseNeutral.surfaceContainerHighest, accent.primaryContainer, if (dark) 0.42f else 0.55f)
        }
        val cleanOnSecondaryContainer = if (keepStyleContainers) {
            accent.onSecondaryContainer
        } else {
            lerp(baseNeutral.onSurface, accent.onPrimaryContainer, 0.55f)
        }
        baseNeutral.copy(
            background = if (amoled) Color.Black else if (dark) Color(0xFF09090B) else Color(0xFFFAFAFB),
            surface = if (amoled) Color.Black else if (dark) Color(0xFF111114) else Color.White,
            surfaceDim = if (amoled) Color.Black else if (dark) Color(0xFF09090B) else Color(0xFFF4F4F6),
            surfaceContainerLowest = if (amoled) Color.Black else if (dark) Color(0xFF09090B) else Color.White,
            surfaceContainerLow = if (amoled) Color.Black else if (dark) Color(0xFF111114) else Color(0xFFFAFAFB),
            surfaceContainer = if (amoled) Color.Black else if (dark) Color(0xFF141418) else Color(0xFFF4F4F6),
            surfaceContainerHigh = if (amoled) Color(0xFF0E0E12) else if (dark) Color(0xFF18181C) else Color(0xFFEEEEF2),
            surfaceContainerHighest = if (amoled) Color(0xFF15151B) else if (dark) Color(0xFF202026) else Color(0xFFE6E6EC),
            surfaceBright = if (dark) Color(0xFF202026) else Color.White,
            surfaceVariant = if (dark) Color(0xFF18181C) else Color(0xFFF0F0F5),
            onSurface = if (dark) Color(0xFFF4F4F6) else Color(0xFF111114),
            onSurfaceVariant = if (dark) Color(0xFFA1A1AA) else Color(0xFF52525B),
            outline = if (dark) Color(0xFF32323C) else Color(0xFFD1D1DA),
            outlineVariant = if (dark) Color(0xFF23232A) else Color(0xFFE4E4E9),
            primary = accent.primary,
            onPrimary = accent.onPrimary,
            primaryContainer = accent.primaryContainer,
            onPrimaryContainer = accent.onPrimaryContainer,
            inversePrimary = accent.inversePrimary,
            secondary = if (keepStyleContainers) accent.secondary else lerp(baseNeutral.onSurfaceVariant, accent.primary, 0.65f),
            onSecondary = accent.onSecondary,
            secondaryContainer = cleanSecondaryContainer,
            onSecondaryContainer = cleanOnSecondaryContainer,
            tertiary = accent.tertiary,
            onTertiary = accent.onTertiary,
            tertiaryContainer = accent.tertiaryContainer,
            onTertiaryContainer = accent.onTertiaryContainer,
            surfaceTint = Color.Transparent,
        )
    } else {
        accent
    }

    return applyAmoledIfNeeded(surfaced, amoled = amoled, tinted = !neutralSurfaces)
}

/**
 * Systemic OLED Pure Black (`#000000`) token override:
 * - Every primary layout surface (`background`, `surface`, `surfaceDim`, `surfaceContainerLowest`,
 *   `surfaceContainerLow` [Settings cards, NavigationRail, PlayerBar, Queue/Lyrics panels, dialogs,
 *   bottom sheets], and `surfaceContainer` [NavigationBar]) becomes true `#000000`, and `surfaceTint`
 *   becomes `Color.Transparent` so M3 tonal elevation never adds brownish/coloured haze to dialogs/menus.
 * - Elevated interactive pills/menus/inputs (`surfaceContainerHigh`, `surfaceContainerHighest`,
 *   `surfaceBright`, `surfaceVariant`) stay near-black (`#0A0B0D` / `#121418`), picking up a subtle
 *   accent whisper alongside `outlineVariant` when [tinted] (`Tint surfaces with accent`) is also enabled.
 */
fun applyAmoledIfNeeded(scheme: ColorScheme, amoled: Boolean, tinted: Boolean): ColorScheme {
    if (!amoled) return scheme
    val high = if (tinted) lerp(Color(0xFF0A0B0D), scheme.primaryContainer, 0.20f) else Color(0xFF0A0B0D)
    val highest = if (tinted) lerp(Color(0xFF121418), scheme.primaryContainer, 0.25f) else Color(0xFF121418)
    val borderVariant = if (tinted) lerp(Color(0xFF202329), scheme.primary, 0.28f) else Color(0xFF202329)
    return scheme.copy(
        background = Color.Black,
        surface = Color.Black,
        surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color.Black,
        surfaceContainer = Color.Black,
        surfaceContainerHigh = high,
        surfaceContainerHighest = highest,
        surfaceBright = highest,
        surfaceVariant = highest,
        outlineVariant = borderVariant,
        surfaceTint = Color.Transparent,
    )
}

/**
 * The one theme both platforms use. The caller supplies the colour scheme, so Android passes its wallpaper-derived
 * or seed-derived Monet scheme and desktop passes [seedColorScheme]; shape and type scales are common.
 */
@Composable
private fun expressiveTypography(): Typography {
    val family = FontFamily(
        Font(Res.font.google_sans_flex, FontWeight.Normal),
        Font(Res.font.google_sans_flex, FontWeight.Medium),
        Font(Res.font.google_sans_flex, FontWeight.SemiBold),
        Font(Res.font.google_sans_flex, FontWeight.Bold),
        Font(Res.font.google_sans_flex, FontWeight.ExtraBold),
    )
    return KasaneTypography.copy(
        displayLarge = KasaneTypography.displayLarge.copy(fontFamily = family),
        displayMedium = KasaneTypography.displayMedium.copy(fontFamily = family),
        displaySmall = KasaneTypography.displaySmall.copy(fontFamily = family),
        headlineLarge = KasaneTypography.headlineLarge.copy(fontFamily = family),
        headlineMedium = KasaneTypography.headlineMedium.copy(fontFamily = family),
        headlineSmall = KasaneTypography.headlineSmall.copy(fontFamily = family),
        titleLarge = KasaneTypography.titleLarge.copy(fontFamily = family),
        titleMedium = KasaneTypography.titleMedium.copy(fontFamily = family),
        titleSmall = KasaneTypography.titleSmall.copy(fontFamily = family),
        bodyLarge = KasaneTypography.bodyLarge.copy(fontFamily = family),
        bodyMedium = KasaneTypography.bodyMedium.copy(fontFamily = family),
        bodySmall = KasaneTypography.bodySmall.copy(fontFamily = family),
        labelLarge = KasaneTypography.labelLarge.copy(fontFamily = family),
        labelMedium = KasaneTypography.labelMedium.copy(fontFamily = family),
        labelSmall = KasaneTypography.labelSmall.copy(fontFamily = family),
        displayLargeEmphasized = KasaneTypography.displayLarge.copy(fontFamily = family, fontWeight = FontWeight.ExtraBold),
        displayMediumEmphasized = KasaneTypography.displayMedium.copy(fontFamily = family, fontWeight = FontWeight.ExtraBold),
        displaySmallEmphasized = KasaneTypography.displaySmall.copy(fontFamily = family, fontWeight = FontWeight.ExtraBold),
        headlineLargeEmphasized = KasaneTypography.headlineLarge.copy(fontFamily = family, fontWeight = FontWeight.ExtraBold),
        headlineMediumEmphasized = KasaneTypography.headlineMedium.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        headlineSmallEmphasized = KasaneTypography.headlineSmall.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        titleLargeEmphasized = KasaneTypography.titleLarge.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        titleMediumEmphasized = KasaneTypography.titleMedium.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        titleSmallEmphasized = KasaneTypography.titleSmall.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
        bodyLargeEmphasized = KasaneTypography.bodyLarge.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
        bodyMediumEmphasized = KasaneTypography.bodyMedium.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
        bodySmallEmphasized = KasaneTypography.bodySmall.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
        labelLargeEmphasized = KasaneTypography.labelLarge.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        labelMediumEmphasized = KasaneTypography.labelMedium.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
        labelSmallEmphasized = KasaneTypography.labelSmall.copy(fontFamily = family, fontWeight = FontWeight.Medium),
    )
}

@Composable
fun KasaneMaterialTheme(colorScheme: ColorScheme, content: @Composable () -> Unit) {
    val isDark = colorScheme.background.luminance() < 0.3f
    val isAmoled = isDark && colorScheme.background == Color.Black
    androidx.compose.runtime.CompositionLocalProvider(
        LocalKasaneTokens provides kasaneTokensFor(colorScheme, dark = isDark, amoled = isAmoled),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = expressiveTypography(),
            shapes = KasaneShapes,
            content = content,
        )
    }
}
