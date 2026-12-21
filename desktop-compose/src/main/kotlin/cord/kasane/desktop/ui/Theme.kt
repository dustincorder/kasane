package cord.kasane.desktop.ui

import androidx.compose.foundation.DefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import cord.kasane.ui.components.ArtworkLoader
import cord.kasane.ui.components.LocalArtworkLoader
import cord.kasane.ui.settings.MonetStyle
import cord.kasane.ui.settings.ThemeMode
import cord.kasane.ui.theme.KasaneMaterialTheme
import cord.kasane.ui.theme.applyAmoledIfNeeded
import cord.kasane.ui.theme.seedColorScheme

/** Clean stem of the active wallpaper when `matugen` resolved one, or null. */
val LocalMatugenWallpaperLabel = compositionLocalOf<String?> { null }

/** The shared Kasane theme with the desktop's colour source (channel default, matugen wallpaper, or manual accent). */
@Composable
fun KasaneTheme(
    mode: ThemeMode,
    seed: Color,
    artwork: ArtworkLoader,
    dynamicAccents: Boolean = false,
    monetStyle: MonetStyle = MonetStyle.VIBRANT,
    tintSurfaces: Boolean = false,
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val desktopDark = remember { androidx.compose.runtime.mutableStateOf(SystemTheme.detect()) }
    DisposableEffect(mode) {
        val stop = if (mode == ThemeMode.SYSTEM) SystemTheme.watch { desktopDark.value = it } else ({})
        onDispose { stop() }
    }
    val dark = when (mode) { ThemeMode.SYSTEM -> desktopDark.value ?: systemDark; ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }

    val wallpaperTick = remember { androidx.compose.runtime.mutableStateOf(0) }
    DisposableEffect(dynamicAccents) {
        val stop = if (dynamicAccents && Matugen.available()) Matugen.watchWallpaper { wallpaperTick.value++ } else ({})
        onDispose { stop() }
    }
    val matugenAccents = androidx.compose.runtime.produceState<Matugen.Accents?>(
        initialValue = null,
        dark,
        dynamicAccents,
        monetStyle,
        wallpaperTick.value,
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (dynamicAccents) Matugen.detect(dark, monetStyle) else null
        }
    }.value

    val baseScheme = remember(dark, seed, monetStyle, tintSurfaces, pureBlack) {
        seedColorScheme(
            seed = seed,
            dark = dark,
            monetStyle = monetStyle,
            neutralSurfaces = !tintSurfaces,
            pureBlack = pureBlack,
        )
    }

    val scheme = remember(baseScheme, matugenAccents, dark, tintSurfaces, pureBlack) {
        val a = matugenAccents ?: return@remember baseScheme
        val withAccents = baseScheme.copy(
            primary = a.primary,
            onPrimary = a.onPrimary,
            primaryContainer = a.primaryContainer,
            onPrimaryContainer = a.onPrimaryContainer,
            secondary = a.secondary,
            onSecondary = a.onSecondary,
            secondaryContainer = a.secondaryContainer,
            onSecondaryContainer = a.onSecondaryContainer,
            tertiary = a.tertiary,
            onTertiary = a.onTertiary,
            tertiaryContainer = a.tertiaryContainer,
            onTertiaryContainer = a.onTertiaryContainer,
            inversePrimary = a.inversePrimary,
            surfaceTint = a.primary,
        )
        val withSurfaces = if (tintSurfaces) {
            withAccents.copy(
                background = a.background ?: withAccents.background,
                onBackground = a.onBackground ?: withAccents.onBackground,
                surface = a.surface ?: withAccents.surface,
                onSurface = a.onSurface ?: withAccents.onSurface,
                onSurfaceVariant = a.onSurfaceVariant ?: withAccents.onSurfaceVariant,
                surfaceContainerLowest = a.surfaceContainerLowest ?: withAccents.surfaceContainerLowest,
                surfaceContainerLow = a.surfaceContainerLow ?: withAccents.surfaceContainerLow,
                surfaceContainer = a.surfaceContainer ?: withAccents.surfaceContainer,
                surfaceContainerHigh = a.surfaceContainerHigh ?: withAccents.surfaceContainerHigh,
                surfaceContainerHighest = a.surfaceContainerHighest ?: withAccents.surfaceContainerHighest,
                outline = a.outline ?: withAccents.outline,
                outlineVariant = a.outlineVariant ?: withAccents.outlineVariant,
            )
        } else {
            withAccents
        }
        applyAmoledIfNeeded(withSurfaces, amoled = dark && pureBlack, tinted = tintSurfaces)
    }

    val contextMenu = remember(scheme) {
        DefaultContextMenuRepresentation(
            backgroundColor = scheme.surfaceContainerHigh,
            textColor = scheme.onSurface,
            itemHoverColor = scheme.secondaryContainer.copy(alpha = 0.55f),
        )
    }
    CompositionLocalProvider(
        LocalArtworkLoader provides artwork,
        LocalContextMenuRepresentation provides contextMenu,
        LocalMatugenWallpaperLabel provides matugenAccents?.wallpaperLabel,
    ) {
        // Studio 2.0 theme beside the Material one: migrated surfaces read Studio, the rest keep the Material scheme.
        val studioMode = if (!dark) cord.kasane.studio.theme.StudioThemeMode.Light else if (pureBlack) cord.kasane.studio.theme.StudioThemeMode.Amoled else cord.kasane.studio.theme.StudioThemeMode.Dark
        val brandSeed = cord.kasane.ui.theme.channelDefaultSeed(cord.kasane.desktop.BuildInfo.isNightly)
        val studioAccent = remember(studioMode, seed, brandSeed, matugenAccents, scheme) {
            if (seed == brandSeed && matugenAccents == null) {
                if (cord.kasane.desktop.BuildInfo.isNightly) cord.kasane.studio.theme.StudioAccents.nightlyBlue(studioMode) else cord.kasane.studio.theme.StudioAccents.tetoRed(studioMode)
            } else cord.kasane.studio.theme.accentFromSeed(scheme.primary.toArgb(), studioMode)
        }
        cord.kasane.studio.theme.StudioTheme(studioMode, studioAccent, input = cord.kasane.studio.theme.StudioInput.Pointer) { KasaneMaterialTheme(scheme, content) }
    }
}

/**
 * Interface scale. The window density already includes the display scale when the JVM applied it (then
 * [detected] is ignored, so the scale is never doubled); otherwise [detected] supplies it. [user] is the
 * preference on top. Every dp and sp in shared and desktop code scales together: layout, type and hit targets.
 */
@Composable
fun ScaledDensity(detected: Double, user: Float, content: @Composable () -> Unit) {
    val base = LocalDensity.current
    val density = remember(base, detected, user) { Density(base.density * effectiveMultiplier(base.density, detected, user), base.fontScale) }
    CompositionLocalProvider(LocalDensity provides density, content = content)
}

fun effectiveMultiplier(baseDensity: Float, detected: Double, user: Float): Float {
    val multiplier = (if (baseDensity > 1.01f) 1.0 else detected).toFloat() * user
    return if (multiplier.isFinite()) multiplier.coerceIn(0.5f, 4.0f) else 1f
}
