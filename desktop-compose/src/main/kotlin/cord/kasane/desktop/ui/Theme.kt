package cord.kasane.desktop.ui

import androidx.compose.foundation.DefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import cord.kasane.ui.components.ArtworkLoader
import cord.kasane.ui.components.LocalArtworkLoader
import cord.kasane.ui.settings.ThemeMode
import cord.kasane.ui.theme.KasaneMaterialTheme
import cord.kasane.ui.theme.seedColorScheme

/** The shared Kasane theme with the desktop's colour source (the user's accent; the built-in seed for Automatic). */
@Composable
fun KasaneTheme(mode: ThemeMode, seed: Color, artwork: ArtworkLoader, dynamicAccents: Boolean = true, content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    // The portal value is state rather than a one-shot read: the watcher republishes it when the
    // desktop mode flips, so a system theme switch repaints the app without a restart.
    val desktopDark = remember { androidx.compose.runtime.mutableStateOf(SystemTheme.detect()) }
    DisposableEffect(mode) {
        val stop = if (mode == ThemeMode.SYSTEM) SystemTheme.watch { desktopDark.value = it } else ({})
        onDispose { stop() }
    }
    val dark = when (mode) { ThemeMode.SYSTEM -> desktopDark.value ?: systemDark; ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    // matugen is the Linux flavour of wallpaper dynamic colours. The wallpaper watcher bumps the
    // tick, so a wallpaper change regenerates the palette without a restart. Everything runs off
    // the UI thread — the generator shells out and takes a few hundred milliseconds.
    val wallpaperTick = remember { androidx.compose.runtime.mutableStateOf(0) }
    DisposableEffect(dynamicAccents) {
        val stop = if (dynamicAccents && Matugen.available()) Matugen.watchWallpaper { wallpaperTick.value++ } else ({})
        onDispose { stop() }
    }
    val matugenAccents = androidx.compose.runtime.produceState<Matugen.Accents?>(null, dark, dynamicAccents, wallpaperTick.value) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (dynamicAccents) Matugen.detect(dark) else null
        }
    }.value
    val baseScheme = remember(dark, seed) { seedColorScheme(seed, dark) }
    val scheme = remember(baseScheme, matugenAccents) {
        val a = matugenAccents ?: return@remember baseScheme
        // Design system: dynamic colour recolours the accent roles only — surfaces stay as they are.
        baseScheme.copy(
            primary = a.primary, onPrimary = a.onPrimary,
            primaryContainer = a.primaryContainer, onPrimaryContainer = a.onPrimaryContainer,
            secondary = a.secondary, onSecondary = a.onSecondary,
            secondaryContainer = a.secondaryContainer, onSecondaryContainer = a.onSecondaryContainer,
            tertiary = a.tertiary, onTertiary = a.onTertiary,
            tertiaryContainer = a.tertiaryContainer, onTertiaryContainer = a.onTertiaryContainer,
            inversePrimary = a.inversePrimary,
        )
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
    ) {
        KasaneMaterialTheme(scheme, content)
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
    // A non-finite or absurd multiplier would produce a broken Density and crash layout —
    // clamp to the supported scale range (0.5–4.0) as the last line of defence.
    return if (multiplier.isFinite()) multiplier.coerceIn(0.5f, 4.0f) else 1f
}
