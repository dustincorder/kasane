package cord.kasane.ui.components

import cord.kasane.studio.components.StudioPlayButton

import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.components.StudioButton

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.components.StudioProgressBar
import cord.kasane.studio.brand.StudioSpinner

import cord.kasane.studio.components.studioInteractive
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.ui.theme.KasaneMotion
import cord.kasane.ui.theme.expressivePress

/** Crisp Studio loading indicator, with an optional bordered container. */
@Composable
fun KasaneLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contained: Boolean = true,
    color: Color = Studio.colors.sung,
    containerColor: Color = Studio.colors.control,
) {
    if (contained) {
        Box(
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(8.dp))
                .background(containerColor)
                .border(1.dp, Studio.colors.line, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            StudioSpinner(color, Modifier.size(size * 0.55f))
        }
    } else {
        StudioSpinner(color, modifier.size(size))
    }
}

/**
 * Sleek Studio linear progress indicator (`2.5.dp` flat track with crisp fill).
 */
@Composable
fun KasaneWavyProgressIndicator(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    color: Color = Studio.colors.sung,
    trackColor: Color = Studio.colors.track,
    wavelength: Dp = 24.dp,
) {
    if (progress != null) {
        StudioProgressBar(progress(), modifier = modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)), color = color, track = trackColor)
    } else {
        StudioProgressBar(null, modifier = modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)), color = color, track = trackColor)
    }
}

/**
 * Raycast-inspired tactile transport Play / Pause button:
 * crisp `10.dp` rounded tile (`8.dp` when playing/pressed) with subtle press compression.
 */
@Composable
fun KasaneMorphPlayButton(
    isPlaying: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 52.dp,
    iconSize: Dp = 26.dp,
) {
    StudioPlayButton(
        playing = isPlaying,
        onClick = onClick,
        playIcon = KasaneIcons.Play,
        pauseIcon = KasaneIcons.Pause,
        playLabel = "Play",
        pauseLabel = "Pause",
        modifier = modifier,
        size = size,
        enabled = enabled,
        loading = isLoading,
        glyph = iconSize,
    )
}

/**
 * Linear-style connected action bar segment shape: `8.dp` outer corners, `4.dp` inner seams.
 */
@Composable
fun rememberConnectedSegmentShape(
    index: Int,
    count: Int,
    interactionSource: MutableInteractionSource,
    outerRadius: Dp = 8.dp,
): RoundedCornerShape {
    val pressed by interactionSource.collectIsPressedAsState()
    val innerRadius by animateDpAsState(
        targetValue = if (pressed) 6.dp else 4.dp,
        animationSpec = KasaneMotion.spatialFast(),
        label = "connectedSeamRadius",
    )
    val startR = if (index == 0) outerRadius else innerRadius
    val endR = if (index == count - 1) outerRadius else innerRadius
    return RoundedCornerShape(
        topStart = startR,
        bottomStart = startR,
        topEnd = endR,
        bottomEnd = endR,
    )
}

/**
 * Connected MD3E hero action bar for collection headers (Playlist / Album / Saved):
 * Dominant primary `[► Play]` segment on the left + connected tonal `[⇄ Shuffle]` and optional
 * `[📻 Radio/Mix]` segments with spring-morphing `6.dp` inner seams (`2.dp` gap).
 */
@Composable
fun KasaneConnectedCollectionActions(
    onPlay: (() -> Unit)?,
    onShuffle: (() -> Unit)?,
    radioLabel: String?,
    radioIcon: ImageVector?,
    onRadio: (() -> Unit)?,
    modifier: Modifier = Modifier,
    height: Dp = 42.dp,
    expandPrimary: Boolean = true,
) {
    val count = listOfNotNull(onPlay, onShuffle, onRadio).size
    if (count == 0) return

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onPlay != null) {
            StudioButton("Play", onPlay, kind = StudioButtonKind.Paper, icon = KasaneIcons.Play, height = height, modifier = (if (expandPrimary) Modifier.weight(1f) else Modifier))
        }
        if (onShuffle != null) {
            val c = Studio.colors
            val shape = RoundedCornerShape(StudioShapes.button(height))
            Box(
                Modifier
                    .size(height)
                    .studioInteractive(
                        onClick = onShuffle,
                        shape = shape,
                        role = Role.Button,
                        label = "Shuffle play",
                        hoverFill = c.track,
                        restFill = c.control,
                    )
                    .border(1.dp, c.line, shape),
                contentAlignment = Alignment.Center,
            ) {
                StudioIcon(KasaneIcons.Shuffle, c.inkPrimary, height * 0.44f)
            }
        }
        if (onRadio != null && radioLabel != null && radioIcon != null) {
            StudioButton(radioLabel, onRadio, kind = StudioButtonKind.Quiet, icon = radioIcon, height = height, modifier = (if (onPlay == null && expandPrimary) Modifier.weight(1f) else Modifier))
        }
    }
}
