package cord.kasane.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
    val state = remember(steps, valueRange) {
        androidx.compose.material3.SliderState(value = value, steps = steps, trackRange = valueRange)
    }
    state.value = value
    val colors = androidx.compose.material3.SliderDefaults.colors(
        thumbColor = activeColor, activeTrackColor = activeColor, inactiveTrackColor = inactiveColor,
    )
    Slider(
        state = state,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        colors = colors,
        interactionSource = interactionSource,
        modifier = modifier.height(if (compact) 32.dp else 48.dp),
        thumb = {
            androidx.compose.material3.SliderDefaults.Thumb(
                interactionSource = interactionSource, colors = colors, enabled = enabled,
                thumbSize = androidx.compose.ui.unit.DpSize(4.dp, if (compact) 24.dp else 40.dp),
            )
        },
        track = { sliderState ->
            if (expressive) {
                KasaneWavyProgressIndicator(
                    progress = { (state.value - valueRange.start) / (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f) },
                    color = activeColor, trackColor = inactiveColor,
                )
            } else {
                androidx.compose.material3.SliderDefaults.Track(sliderState = sliderState, colors = colors, enabled = enabled)
            }
        },
    )
}

/**
 * Shared choice/filter control with native selected and pressed shape morphing.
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
    androidx.compose.material3.ToggleButton(
        checked = selected,
        onCheckedChange = { onClick() },
        enabled = enabled,
        modifier = modifier,
        interactionSource = src,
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
