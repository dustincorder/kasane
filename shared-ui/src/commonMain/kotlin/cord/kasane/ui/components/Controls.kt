package cord.kasane.ui.components
import cord.kasane.ui.icons.KasaneIcons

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
@OptIn(ExperimentalMaterial3Api::class)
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
    activeColor: Color = MaterialTheme.colorScheme.primary,
    inactiveColor: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val hovered by interactionSource.collectIsHoveredAsState()
    val dragged by interactionSource.collectIsDraggedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val active = enabled && (hovered || dragged || pressed || focused)

    val state = remember(steps, valueRange) {
        androidx.compose.material3.SliderState(value = value, steps = steps, trackRange = valueRange)
    }
    state.value = value
    val m3Colors = androidx.compose.material3.SliderDefaults.colors(
        thumbColor = activeColor, activeTrackColor = activeColor, inactiveTrackColor = inactiveColor,
    )

    val scheme = MaterialTheme.colorScheme
    val resolvedActive = if (enabled) activeColor else scheme.onSurface.copy(alpha = 0.38f)
    val resolvedInactive = if (enabled) inactiveColor else scheme.onSurface.copy(alpha = 0.14f)
    val trackHeight by animateDpAsState(
        targetValue = when {
            compact -> if (active) 6.dp else 4.5.dp
            expressive -> if (active) 7.5.dp else 5.5.dp
            else -> if (active) 7.dp else 5.5.dp
        },
        animationSpec = KasaneMotion.spatialFast(),
        label = "sliderTrackH",
    )
    val thumbSize by animateDpAsState(
        targetValue = when {
            !enabled -> if (compact) 8.dp else 10.dp
            dragged || pressed -> if (compact) 15.dp else 18.dp
            hovered || focused -> if (compact) 13.dp else 15.dp
            compact -> 11.dp
            expressive -> 14.dp
            else -> 13.dp
        },
        animationSpec = KasaneMotion.spatialFast(),
        label = "sliderThumbSz",
    )
    val minTouch = if (compact) 24.dp else 36.dp
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides minTouch) {
        Slider(
            state = state,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            enabled = enabled,
            colors = m3Colors,
            interactionSource = interactionSource,
            modifier = modifier
                .hoverable(interactionSource)
                .height(if (compact) 24.dp else if (expressive) 38.dp else 34.dp),
            thumb = {
                Box(
                    modifier = Modifier.size(if (compact) 18.dp else 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (dragged || focused) {
                        Surface(
                            shape = CircleShape,
                            color = resolvedActive.copy(alpha = 0.18f),
                            modifier = Modifier.size(if (compact) 18.dp else 24.dp),
                        ) {}
                    }
                    Surface(
                        shape = CircleShape,
                        color = resolvedActive,
                        modifier = Modifier.size(thumbSize),
                    ) {}
                }
            },
            track = { s ->
                val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
                val frac = ((s.value - valueRange.start) / span).coerceIn(0f, 1f)
                Canvas(Modifier.fillMaxWidth().height(trackHeight)) {
                    val h = size.height
                    val r = CornerRadius(h / 2f, h / 2f)
                    drawRoundRect(
                        color = resolvedInactive,
                        topLeft = Offset.Zero,
                        size = Size(size.width, h),
                        cornerRadius = r,
                    )
                    val activeW = size.width * frac
                    if (activeW > 0.5f) {
                        drawRoundRect(
                            color = resolvedActive,
                            topLeft = Offset.Zero,
                            size = Size(activeW.coerceAtLeast(h.coerceAtMost(size.width)), h),
                            cornerRadius = r,
                        )
                    }
                }
            },
        )
    }
}

/**
 * Kasane Studio choice/filter chip:
 * `6.dp` radius, `1.dp` hairline border (`primary` tint when selected), crisp surface states.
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
    val colors = MaterialTheme.colorScheme
    val containerColor = when {
        !enabled -> Color.Transparent
        selected -> colors.primary.copy(alpha = 0.14f)
        hovered -> colors.surfaceContainerHigh
        else -> colors.surfaceContainerLow.copy(alpha = 0.7f)
    }
    val contentColor = when {
        !enabled -> colors.outline
        selected -> colors.primary
        else -> colors.onSurfaceVariant
    }
    val borderColor = if (selected) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant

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
                style = MaterialTheme.typography.labelLarge,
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
        modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
    } else {
        modifier
    }
    if (!avatarUrl.isNullOrBlank()) {
        TrackArtwork(avatarUrl, ringModifier.size(size), shape = CircleShape)
    } else {
        Surface(
            shape = CircleShape,
            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
            modifier = ringModifier.size(size),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = KasaneIcons.Person,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(size * 0.56f),
                )
            }
        }
    }
}
