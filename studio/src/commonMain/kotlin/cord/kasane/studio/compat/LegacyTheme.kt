package cord.kasane.studio.compat

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import cord.kasane.studio.theme.StudioColors

/*
 * Transitional API surface for screens that were written against Material 3 names. Every symbol here is implemented on Compose
 * Foundation with Studio tokens; nothing imports Material. A screen leaves this layer when it is redesigned onto the Studio
 * components directly (docs/STUDIO_2_MIGRATION.md).
 */

/** The role names screens already use, mapped onto the Studio ramp. */
@Immutable
class LegacyColors(
    val primary: Color, val onPrimary: Color, val primaryContainer: Color, val onPrimaryContainer: Color,
    val secondary: Color, val onSecondary: Color, val secondaryContainer: Color, val onSecondaryContainer: Color,
    val tertiary: Color, val onTertiary: Color, val tertiaryContainer: Color, val onTertiaryContainer: Color,
    val error: Color, val onError: Color, val errorContainer: Color, val onErrorContainer: Color,
    val background: Color, val onBackground: Color, val surface: Color, val onSurface: Color, val surfaceVariant: Color, val onSurfaceVariant: Color,
    val outline: Color, val outlineVariant: Color, val scrim: Color,
    val inverseSurface: Color, val inverseOnSurface: Color, val inversePrimary: Color,
    val surfaceContainerLowest: Color, val surfaceContainerLow: Color, val surfaceContainer: Color, val surfaceContainerHigh: Color, val surfaceContainerHighest: Color,
    val surfaceTint: Color,
)

fun StudioColors.toLegacy(): LegacyColors = LegacyColors(
    primary = sung, onPrimary = ground, primaryContainer = wipeTint, onPrimaryContainer = sung,
    secondary = voice2, onSecondary = ground, secondaryContainer = control, onSecondaryContainer = inkPrimary,
    tertiary = voice2, onTertiary = ground, tertiaryContainer = voice2.copy(alpha = 0.18f), onTertiaryContainer = voice2,
    error = error, onError = ground, errorContainer = error.copy(alpha = 0.16f), onErrorContainer = error,
    background = ground, onBackground = inkPrimary, surface = ground, onSurface = inkPrimary, surfaceVariant = control, onSurfaceVariant = inkSecondary,
    outline = lineStrong, outlineVariant = line, scrim = scrim,
    inverseSurface = inkPrimary, inverseOnSurface = ground, inversePrimary = fill,
    surfaceContainerLowest = stage, surfaceContainerLow = raised, surfaceContainer = raised, surfaceContainerHigh = control, surfaceContainerHighest = track,
    surfaceTint = Color.Transparent,
)

/** Type roles under the names screens use. Sizes follow the Studio scale; the muted variants carry the secondary ink. */
@Immutable
class LegacyTypography(
    val displaySmall: TextStyle, val headlineLarge: TextStyle, val headlineMedium: TextStyle, val headlineSmall: TextStyle,
    val titleLarge: TextStyle, val titleMedium: TextStyle, val titleSmall: TextStyle,
    val bodyLarge: TextStyle, val bodyMedium: TextStyle, val bodySmall: TextStyle,
    val labelLarge: TextStyle, val labelMedium: TextStyle, val labelSmall: TextStyle,
    val displaySmallEmphasized: TextStyle, val headlineLargeEmphasized: TextStyle, val labelLargeEmphasized: TextStyle,
    val bodySmallMuted: TextStyle, val bodyMediumMuted: TextStyle, val labelMediumMuted: TextStyle,
)

@Immutable
class LegacyShapes(
    val extraSmall: RoundedCornerShape = RoundedCornerShape(4.dpRadius), val small: RoundedCornerShape = RoundedCornerShape(8.dpRadius),
    val medium: RoundedCornerShape = RoundedCornerShape(12.dpRadius), val large: RoundedCornerShape = RoundedCornerShape(16.dpRadius),
    val extraLarge: RoundedCornerShape = RoundedCornerShape(24.dpRadius),
)

private val Int.dpRadius get() = androidx.compose.ui.unit.Dp(this.toFloat())

internal fun buildLegacyTypography(t: cord.kasane.studio.theme.StudioType, c: StudioColors): LegacyTypography {
    fun TextStyle.size(sp: Float) = copy(fontSize = (sp * t.scale).sp, lineHeight = (sp * 1.3f * t.scale).sp)
    val muted = c.inkSecondary
    return LegacyTypography(
        displaySmall = t.h1.size(36f), headlineLarge = t.h1.size(30f), headlineMedium = t.h1.size(26f), headlineSmall = t.h2.size(22f),
        titleLarge = t.h2.size(20f), titleMedium = t.title.size(16f), titleSmall = t.title.size(14f),
        bodyLarge = t.body.size(16f), bodyMedium = t.body.size(14f), bodySmall = t.small.size(12f),
        labelLarge = t.label.size(14f), labelMedium = t.label.size(12f), labelSmall = t.tiny.size(11f),
        displaySmallEmphasized = t.hero.size(36f), headlineLargeEmphasized = t.hero.size(30f), labelLargeEmphasized = t.label.copy(fontWeight = FontWeight.Bold).size(14f),
        bodySmallMuted = t.small.size(12f).copy(color = muted), bodyMediumMuted = t.body.size(14f).copy(color = muted), labelMediumMuted = t.label.size(12f).copy(color = muted),
    )
}

/** Entry point with the shape screens already call: `LegacyTheme.colorScheme.onSurface`, `.typography.bodySmall`, `.shapes.medium`. */
object LegacyTheme {
    val colorScheme: LegacyColors @Composable @ReadOnlyComposable get() = LocalLegacyColors.current
    val typography: LegacyTypography @Composable @ReadOnlyComposable get() = LocalLegacyTypography.current
    val shapes: LegacyShapes get() = LegacyShapes()
}

internal val LocalLegacyColors = androidx.compose.runtime.staticCompositionLocalOf { StudioColors.Default.toLegacy() }
internal val LocalLegacyTypography = androidx.compose.runtime.staticCompositionLocalOf<LegacyTypography> { error("StudioTheme is not provided") }

/** Ink colour of the surface a component sits on. */
val LocalContentColor = compositionLocalOf { Color.Unspecified }

/** Text style of the surrounding component. */
val LocalTextStyle = compositionLocalOf { TextStyle.Default }
