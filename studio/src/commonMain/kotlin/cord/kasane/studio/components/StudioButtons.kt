package cord.kasane.studio.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.brand.StudioSpinner
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioMotion
import cord.kasane.studio.theme.StudioShapes

enum class StudioButtonKind { Paper, Red, Quiet }

/** Button. Paper = the primary action (at most one per region), Red = destructive and sign-in, Quiet = everything else. */
@Composable
fun StudioButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: StudioButtonKind = StudioButtonKind.Quiet,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = Studio.metrics.buttonHeight,
) {
    val c = Studio.colors
    val shape = RoundedCornerShape(StudioShapes.button(height))
    val bg = when (kind) { StudioButtonKind.Paper -> c.paper; StudioButtonKind.Red -> c.fill; StudioButtonKind.Quiet -> c.control }
    val fg = when (kind) { StudioButtonKind.Paper -> c.paperInk; StudioButtonKind.Red -> Color.White; StudioButtonKind.Quiet -> c.inkPrimary }
    val hover = when (kind) { StudioButtonKind.Quiet -> c.track; else -> bg.copy(alpha = 0.88f) }
    Row(
        modifier.heightIn(min = height).studioInteractive(onClick, shape, Modifier, enabled, Role.Button, hoverFill = hover, restFill = bg)
            .then(if (kind == StudioButtonKind.Quiet) Modifier.border(1.dp, c.line, shape) else Modifier)
            .padding(horizontal = height * 0.45f),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { StudioIcon(icon, fg, height * 0.42f); Spacer(Modifier.width(8.dp)) }
        BasicText(text, style = Studio.type.label.copy(color = fg, fontSize = Studio.type.label.fontSize * 1.08f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Icon button: the hit area meets the input's minimum, the glyph stays small. [label] is required for accessibility. */
@Composable
fun StudioIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Studio.colors.inkBody,
    toggled: Boolean = false,
    enabled: Boolean = true,
    hit: Dp = Studio.metrics.iconButtonHit,
    glyph: Dp = 24.dp,
) {
    val c = Studio.colors
    Box(
        Modifier.size(hit).studioInteractive(onClick, CircleShape, modifier, enabled, Role.Button, label, hoverFill = c.control),
        contentAlignment = Alignment.Center,
    ) { StudioIcon(icon, if (toggled) c.inkPrimary else tint, glyph) }
}

/** Expressive play button: a rounded square while playing, relaxing into a circle when paused. The only accent-filled control. */
@Composable
fun StudioPlayButton(
    playing: Boolean,
    onClick: () -> Unit,
    playIcon: ImageVector,
    pauseIcon: ImageVector,
    playLabel: String,
    pauseLabel: String,
    modifier: Modifier = Modifier,
    size: Dp = 76.dp,
    enabled: Boolean = true,
    loading: Boolean = false,
    glyph: Dp = size * 0.42f,
) {
    val c = Studio.colors
    val radius by animateDpAsState(if (playing) size * 0.3f else size / 2, StudioMotion.spatial(Studio.reduceMotion), label = "playRadius")
    val shape = RoundedCornerShape(radius)
    Box(
        Modifier.size(size).studioInteractive(onClick, shape, modifier, enabled, Role.Button, if (playing) pauseLabel else playLabel, hoverFill = c.fill.copy(alpha = 0.88f), restFill = c.fill),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) StudioSpinner(Color.White, Modifier.size(glyph))
        else StudioIcon(if (playing) pauseIcon else playIcon, Color.White, glyph)
    }
}

/** Non-interactive play button for galleries and previews. */
@Composable
fun StudioPlayButtonPreview(playing: Boolean, size: Dp = 56.dp) =
    StudioPlayButton(playing, {}, cord.kasane.studio.icons.KasaneIcons.Play, cord.kasane.studio.icons.KasaneIcons.Pause, "Play", "Pause", size = size)
