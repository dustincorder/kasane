package cord.kasane.ui.components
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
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
    color: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    if (contained) {
        Box(
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(8.dp))
                .background(containerColor)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(size * 0.55f),
                color = color,
                strokeWidth = 2.dp,
                strokeCap = StrokeCap.Round,
            )
        }
    } else {
        CircularProgressIndicator(
            modifier = modifier.size(size),
            color = color,
            strokeWidth = 2.dp,
            strokeCap = StrokeCap.Round,
        )
    }
}

/**
 * Sleek Studio linear progress indicator (`2.5.dp` flat track with crisp fill).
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
        LinearProgressIndicator(
            progress = progress,
            modifier = modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            color = color,
            trackColor = trackColor,
            strokeCap = StrokeCap.Round,
        )
    } else {
        LinearProgressIndicator(
            modifier = modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            color = color,
            trackColor = trackColor,
            strokeCap = StrokeCap.Round,
        )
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
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val cornerRadius by animateDpAsState(
        targetValue = if (isPlaying || pressed) 8.dp else 10.dp,
        animationSpec = KasaneMotion.spatialFast(),
        label = "playCorner",
    )
    val shape = RoundedCornerShape(cornerRadius)

    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        interactionSource = interaction,
        modifier = modifier
            .size(size)
            .expressivePress(interaction, pressedScale = 0.94f),
    ) {
        if (isLoading) {
            KasaneLoadingIndicator(
                size = size * 0.48f,
                contained = false,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        } else {
            Icon(
                imageVector = if (isPlaying) KasaneIcons.Pause else KasaneIcons.Play,
                contentDescription = if (isPlaying) "Pause" else "Play",
                modifier = Modifier.size(iconSize),
            )
        }
    }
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
    var cursor = 0

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onPlay != null) {
            val idx = cursor++
            val src = remember { MutableInteractionSource() }
            val shape = rememberConnectedSegmentShape(idx, count, src, outerRadius = 8.dp)
            Button(
                onClick = onPlay,
                shape = shape,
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
                Icon(KasaneIcons.Play, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Play", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
            }
        }
        if (onShuffle != null) {
            val idx = cursor++
            val src = remember { MutableInteractionSource() }
            val shape = rememberConnectedSegmentShape(idx, count, src, outerRadius = 8.dp)
            FilledTonalIconButton(
                onClick = onShuffle,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                shape = shape,
                interactionSource = src,
                modifier = Modifier
                    .size(height)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                    .expressivePress(src, 0.94f),
            ) {
                Icon(
                    imageVector = KasaneIcons.Shuffle,
                    contentDescription = "Shuffle play",
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        if (onRadio != null && radioLabel != null && radioIcon != null) {
            val idx = cursor
            val src = remember { MutableInteractionSource() }
            val shape = rememberConnectedSegmentShape(idx, count, src, outerRadius = 8.dp)
            FilledTonalButton(
                onClick = onRadio,
                colors = kasaneSecondaryButtonColors(),
                shape = shape,
                interactionSource = src,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = (if (onPlay == null && expandPrimary) Modifier.weight(1f) else Modifier)
                    .height(height)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                    .expressivePress(src, 0.96f),
            ) {
                Icon(radioIcon, null, Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(radioLabel, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
            }
        }
    }
}
