@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package cord.kasane.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.ui.theme.KasaneMotion
import cord.kasane.ui.theme.expressivePress

/** Native Material 3 Expressive morphing loading indicator, with an optional tonal container. */
@Composable
fun KasaneLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    contained: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
) {
    if (contained) {
        androidx.compose.material3.ContainedLoadingIndicator(
            modifier = modifier.size(size), indicatorColor = color, containerColor = containerColor,
        )
    } else {
        androidx.compose.material3.LoadingIndicator(modifier = modifier.size(size), color = color)
    }
}

/**
 * Material 3 Expressive (MD3E) wavy linear progress indicator:
 * - Determinate ([progress] != null): travelling sinusoidal wave along the active portion,
 *   clean 4.dp visual gap, and calm flat track along the remaining portion.
 * - Indeterminate ([progress] == null): smooth travelling wave pulse across the bar.
 */
@Composable
fun KasaneWavyProgressIndicator(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    wavelength: Dp = 24.dp,
) {
    if (progress != null) {
        androidx.compose.material3.LinearWavyProgressIndicator(
            progress = progress, modifier = modifier.fillMaxWidth(), color = color,
            trackColor = trackColor, wavelength = wavelength,
        )
    } else {
        androidx.compose.material3.LinearWavyProgressIndicator(
            modifier = modifier.fillMaxWidth(), color = color, trackColor = trackColor,
        )
    }
}

/**
 * Dominant MD3E Play / Pause transport button:
 * - Morphs via [KasaneMotion.spatialFast] between a Circle (`50%` when paused) and an
 *   anchored Squircle (`28%` when playing, `22%` while pressed).
 * - Applies tactile [expressivePress] spring compression on touch/click.
 * - Shows a compact morphing [KasaneLoadingIndicator] glyph while buffering/resolving.
 */
@Composable
fun KasaneMorphPlayButton(
    isPlaying: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 56.dp,
    iconSize: Dp = 28.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(percent = if (isPlaying) 28 else 50)

    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        shapes = androidx.compose.material3.IconButtonDefaults.shapes(
            shape = shape, pressedShape = RoundedCornerShape(percent = 22),
        ),
        interactionSource = interaction,
        modifier = modifier
            .size(size)
            .expressivePress(interaction, pressedScale = 0.93f),
    ) {
        if (isLoading) {
            KasaneLoadingIndicator(
                size = size * 0.58f,
                contained = false,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        } else {
            Icon(
                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * Computes the MD3E connected-button-group shape for segment [index] of [count]:
 * outer ends stay full `20.dp` pills while adjacent inner seams sit at `6.dp` and morph
 * outward to `14.dp` on press via [KasaneMotion.spatialFast].
 */
@Composable
fun rememberConnectedSegmentShape(
    index: Int,
    count: Int,
    interactionSource: MutableInteractionSource,
    outerRadius: Dp = 20.dp,
): RoundedCornerShape {
    val pressed by interactionSource.collectIsPressedAsState()
    val innerRadius by animateDpAsState(
        targetValue = if (pressed) 14.dp else 6.dp,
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
    var cursor = 0

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onPlay != null) {
            val idx = cursor++
            val src = remember { MutableInteractionSource() }
            val shape = rememberConnectedSegmentShape(idx, count, src, outerRadius = height / 2)
            Button(
                onClick = onPlay,
                shapes = ButtonDefaults.shapes(shape = shape),
                interactionSource = src,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = (if (expandPrimary) Modifier.weight(1f) else Modifier)
                    .height(height)
                    .expressivePress(src, 0.96f),
            ) {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(19.dp))
                Spacer(Modifier.width(6.dp))
                Text("Play", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
            }
        }
        if (onShuffle != null) {
            val idx = cursor++
            val src = remember { MutableInteractionSource() }
            val shape = rememberConnectedSegmentShape(idx, count, src, outerRadius = height / 2)
            FilledTonalIconButton(
                onClick = onShuffle,
                shape = shape,
                interactionSource = src,
                modifier = Modifier
                    .size(height)
                    .expressivePress(src, 0.94f),
            ) {
                Icon(
                    imageVector = Icons.Filled.Shuffle,
                    contentDescription = "Shuffle play",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (onRadio != null && radioLabel != null && radioIcon != null) {
            val idx = cursor
            val src = remember { MutableInteractionSource() }
            val shape = rememberConnectedSegmentShape(idx, count, src, outerRadius = height / 2)
            FilledTonalButton(
                onClick = onRadio,
                shapes = ButtonDefaults.shapes(shape = shape),
                interactionSource = src,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = (if (onPlay == null && expandPrimary) Modifier.weight(1f) else Modifier)
                    .height(height)
                    .expressivePress(src, 0.96f),
            ) {
                Icon(radioIcon, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(radioLabel, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
            }
        }
    }
}
