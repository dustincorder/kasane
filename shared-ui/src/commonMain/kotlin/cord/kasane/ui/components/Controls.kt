package cord.kasane.ui.components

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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.ui.theme.KasaneMotion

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

    if (compact || !expressive) {
        // Proportional continuous pill track + spring-animated circular thumb: prevents M3 1.5's
        // 16dp chunky track + 6dp thumb-gap from slicing short volume/seek bars in two.
        val scheme = MaterialTheme.colorScheme
        val resolvedActive = if (enabled) activeColor else scheme.onSurface.copy(alpha = 0.38f)
        val resolvedInactive = if (enabled) inactiveColor else scheme.onSurface.copy(alpha = 0.14f)
        val trackHeight by animateDpAsState(
            targetValue = if (active) (if (compact) 6.dp else 7.dp) else (if (compact) 4.5.dp else 5.5.dp),
            animationSpec = KasaneMotion.spatialFast(),
            label = "sliderTrackH",
        )
        val thumbSize by animateDpAsState(
            targetValue = when {
                !enabled -> if (compact) 8.dp else 10.dp
                dragged || pressed -> if (compact) 15.dp else 18.dp
                hovered || focused -> if (compact) 13.dp else 15.dp
                compact -> 11.dp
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
                    .height(if (compact) 24.dp else 34.dp),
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
    } else {
        // Full-screen Now Playing expressive wavy seek slider
        Slider(
            state = state,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            enabled = enabled,
            colors = m3Colors,
            interactionSource = interactionSource,
            modifier = modifier.hoverable(interactionSource).height(44.dp),
            thumb = {
                androidx.compose.material3.SliderDefaults.Thumb(
                    interactionSource = interactionSource,
                    colors = m3Colors,
                    enabled = enabled,
                    thumbSize = androidx.compose.ui.unit.DpSize(4.dp, 30.dp),
                )
            },
            track = {
                KasaneWavyProgressIndicator(
                    progress = { (state.value - valueRange.start) / (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f) },
                    color = activeColor,
                    trackColor = inactiveColor,
                )
            },
        )
    }
}

/**
 * Shared MD3E choice/filter control:
 * - Retains native M3 Expressive [androidx.compose.material3.ToggleButton] shape morphing
 *   (rounded rect when idle -> full pill when selected, spring-compressed on press).
 * - Uses tonal [ColorScheme.primaryContainer] when selected so primary hero CTAs (`Play`, `Sign in`)
 *   remain visually dominant, and keeps a crisp `1.dp` [ColorScheme.outlineVariant] border when
 *   idle so unselected choices never dissolve into `#000000` OLED canvases.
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
    val colors = MaterialTheme.colorScheme
    androidx.compose.material3.OutlinedToggleButton(
        checked = selected,
        onCheckedChange = { onClick() },
        enabled = enabled,
        modifier = modifier.heightIn(min = 34.dp),
        interactionSource = src,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        border = if (selected) BorderStroke(1.dp, Color.Transparent) else BorderStroke(1.dp, colors.outlineVariant),
        colors = androidx.compose.material3.ToggleButtonDefaults.colors(
            containerColor = colors.surfaceContainerHigh.copy(alpha = 0.35f),
            contentColor = colors.onSurfaceVariant,
            checkedContainerColor = colors.primaryContainer,
            checkedContentColor = colors.onPrimaryContainer,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = colors.outline,
        ),
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = if (selected) MaterialTheme.typography.labelLargeEmphasized else MaterialTheme.typography.labelLarge)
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
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(size * 0.56f),
                )
            }
        }
    }
}
