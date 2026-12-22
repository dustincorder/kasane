package cord.kasane.ui.components

import cord.kasane.studio.components.studioInteractive

import kotlin.math.roundToInt

import cord.kasane.studio.components.StudioSlider

import cord.kasane.studio.components.StudioText

import cord.kasane.studio.components.studioSurface


import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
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
 * Studio slider for media seek, volume and settings, including stepped value ranges.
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
    activeColor: Color = Studio.colors.sung,
    inactiveColor: Color = Studio.colors.inkSecondary.copy(alpha = 0.28f),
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
    val span = valueRange.endInclusive - valueRange.start
    StudioSlider(
        fraction = if (span > 0f) (value - valueRange.start) / span else 0f,
        onChange = { fraction ->
            val divisions = steps + 1
            val snapped = if (steps > 0) (fraction * divisions).roundToInt().toFloat() / divisions else fraction
            onValueChange(valueRange.start + snapped * span)
        },
        onChangeFinished = { onValueChangeFinished?.invoke() },
        enabled = enabled,
        color = activeColor,
        trackColor = inactiveColor,
        trackHeight = trackHeight,
        hit = if (compact) 24.dp else if (expressive) 38.dp else 34.dp,
        modifier = modifier.hoverable(interactionSource, enabled),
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
    val colors = Studio.colors
    val containerColor = when {
        !enabled -> Color.Transparent
        selected -> colors.track
        hovered -> colors.control
        else -> Color.Transparent
    }
    val contentColor = when {
        !enabled -> colors.lineStrong
        selected -> colors.inkPrimary
        else -> colors.inkSecondary
    }
    val borderColor = if (selected) colors.lineStrong else colors.line

    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier.heightIn(min = 34.dp)
            .studioInteractive(onClick, shape, enabled = enabled, hoverFill = colors.control, restFill = containerColor, interaction = src)
            .border(1.dp, borderColor, shape),
        contentAlignment = Alignment.Center,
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
            StudioText(
                text = label,
                style = Studio.type.label,
                color = contentColor,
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
        modifier.border(2.dp, Studio.colors.inkPrimary, CircleShape)
    } else {
        modifier
    }
    if (!avatarUrl.isNullOrBlank()) {
        TrackArtwork(avatarUrl, ringModifier.size(size), shape = CircleShape)
    } else {
        Box(ringModifier.size(size).studioSurface(Studio.colors.control, CircleShape), propagateMinConstraints = true) {
            Box(contentAlignment = Alignment.Center) {
                StudioIcon(KasaneIcons.Person, Studio.colors.inkSecondary, modifier = Modifier.size(size * 0.56f))
            }
        }
    }
}
