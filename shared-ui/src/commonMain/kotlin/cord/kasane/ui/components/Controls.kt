package cord.kasane.ui.components
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import cord.kasane.studio.compat.Icon
import cord.kasane.studio.compat.LocalMinimumInteractiveComponentSize
import cord.kasane.studio.compat.LegacyTheme
import cord.kasane.studio.compat.Slider
import cord.kasane.studio.compat.SliderDefaults
import cord.kasane.studio.compat.Surface
import cord.kasane.studio.compat.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.ui.theme.KasaneMotion
import cord.kasane.ui.theme.expressivePress

/**
 * Native state-based Material 3 slider for media seek, volume, and settings.
 * Keeps native pointer, keyboard and accessibility behavior with density-aware dimensions.
 */
@Composable
fun KasaneSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    expressive: Boolean = false,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    activeColor: Color = LegacyTheme.colorScheme.primary,
    inactiveColor: Color = LegacyTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val hovered by interactionSource.collectIsHoveredAsState()
    val dragged by interactionSource.collectIsDraggedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val active = enabled && (hovered || dragged || pressed || focused)

    val trackHeight by animateDpAsState(
        targetValue = when {
            compact -> if (active) 6.dp else 4.5.dp
            expressive -> if (active) 7.5.dp else 5.5.dp
            else -> if (active) 7.dp else 5.5.dp
        },
        animationSpec = KasaneMotion.spatialFast(),
        label = "sliderTrackH",
    )
    Slider(
        value = value, onValueChange = onValueChange, onValueChangeFinished = onValueChangeFinished, enabled = enabled,
        valueRange = valueRange, steps = steps,
        colors = SliderDefaults.colors(thumbColor = activeColor, activeTrackColor = activeColor, inactiveTrackColor = inactiveColor),
        interactionSource = interactionSource, trackHeight = trackHeight,
        modifier = modifier.hoverable(interactionSource).height(if (compact) 24.dp else if (expressive) 38.dp else 34.dp),
    )
}

/**
 * Kasane Studio choice/filter chip:
 * `6.dp` radius, `1.dp` hairline border (`outline` when selected), crisp surface states.
 */
@Composable
fun KasaneChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    val src = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val colors = LegacyTheme.colorScheme
    val containerColor = when {
        !enabled -> Color.Transparent
        selected -> colors.surfaceContainerHighest
        hovered -> colors.surfaceContainerHigh
        else -> Color.Transparent
    }
    val contentColor = when {
        !enabled -> colors.outline
        selected -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    val borderColor = if (selected) colors.outline else colors.outlineVariant

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
        interactionSource = src,
        modifier = modifier
            .heightIn(min = 34.dp)
            .hoverable(src, enabled = enabled)
            .expressivePress(src, 0.96f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = LegacyTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}

/** Unified circular avatar for signed-in identity or guest state across Android and Desktop. */
@Composable
fun SharedAccountAvatar(
    avatarUrl: String?,
    size: Dp,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val ringModifier = if (selected) {
        modifier.border(2.dp, LegacyTheme.colorScheme.onSurface, CircleShape)
    } else {
        modifier
    }
    if (!avatarUrl.isNullOrBlank()) {
        TrackArtwork(avatarUrl, ringModifier.size(size), shape = CircleShape)
    } else {
        Surface(
            shape = CircleShape,
            color = LegacyTheme.colorScheme.surfaceContainerHigh,
            modifier = ringModifier.size(size),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = KasaneIcons.Person,
                    contentDescription = null,
                    tint = LegacyTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(size * 0.56f),
                )
            }
        }
    }
}
