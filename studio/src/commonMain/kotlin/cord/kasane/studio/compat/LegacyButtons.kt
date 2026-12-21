package cord.kasane.studio.compat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.components.studioInteractive
import cord.kasane.studio.theme.Studio

@Immutable
class ButtonColors(val containerColor: Color, val contentColor: Color, val disabledContainerColor: Color, val disabledContentColor: Color)
@Immutable
class IconButtonColors(val containerColor: Color, val contentColor: Color, val disabledContainerColor: Color, val disabledContentColor: Color)
@Immutable
class ButtonElevation
@Immutable
class ButtonShapes(val shape: Shape, val pressedShape: Shape)

/** Material-compatible names for the Studio button looks. Paper = filled, Tonal = control fill, Outlined/Text = no fill. */
object ButtonDefaults {
    val ContentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)
    val MinHeight = 40.dp
    val MinWidth = 58.dp
    val IconSize = 18.dp
    val IconSpacing = 8.dp
    @Composable fun buttonColors(containerColor: Color = Studio.colors.fill, contentColor: Color = Color.White, disabledContainerColor: Color = Studio.colors.control, disabledContentColor: Color = Studio.colors.inkFaint) =
        ButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun filledTonalButtonColors(containerColor: Color = Studio.colors.control, contentColor: Color = Studio.colors.inkPrimary, disabledContainerColor: Color = Studio.colors.control, disabledContentColor: Color = Studio.colors.inkFaint) =
        ButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun outlinedButtonColors(containerColor: Color = Color.Transparent, contentColor: Color = Studio.colors.inkPrimary, disabledContainerColor: Color = Color.Transparent, disabledContentColor: Color = Studio.colors.inkFaint) =
        ButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun textButtonColors(containerColor: Color = Color.Transparent, contentColor: Color = Studio.colors.inkPrimary, disabledContainerColor: Color = Color.Transparent, disabledContentColor: Color = Studio.colors.inkFaint) =
        ButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun colors(containerColor: Color = Studio.colors.control, contentColor: Color = Studio.colors.inkPrimary, disabledContainerColor: Color = Studio.colors.control, disabledContentColor: Color = Studio.colors.inkFaint) =
        ButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun filledIconButtonColors(containerColor: Color = Studio.colors.fill, contentColor: Color = Color.White, disabledContainerColor: Color = Studio.colors.control, disabledContentColor: Color = Studio.colors.inkFaint) =
        IconButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun filledTonalIconButtonColors(containerColor: Color = Studio.colors.control, contentColor: Color = Studio.colors.inkPrimary, disabledContainerColor: Color = Studio.colors.control, disabledContentColor: Color = Studio.colors.inkFaint) =
        IconButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun outlinedIconButtonColors(containerColor: Color = Color.Transparent, contentColor: Color = Studio.colors.inkPrimary, disabledContainerColor: Color = Color.Transparent, disabledContentColor: Color = Studio.colors.inkFaint) =
        IconButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    fun buttonElevation(defaultElevation: Dp = 0.dp, pressedElevation: Dp = 0.dp, focusedElevation: Dp = 0.dp, hoveredElevation: Dp = 0.dp, disabledElevation: Dp = 0.dp) = ButtonElevation()
    fun shapes(shape: Shape = RoundedCornerShape(12.dp), pressedShape: Shape = shape) = ButtonShapes(shape, pressedShape)
    fun itemShape(index: Int, count: Int): Shape = segmentShape(index, count)
}

object IconButtonDefaults {
    @Composable fun iconButtonColors(containerColor: Color = Color.Transparent, contentColor: Color = Studio.colors.inkBody, disabledContainerColor: Color = Color.Transparent, disabledContentColor: Color = Studio.colors.inkFaint) =
        IconButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun filledIconButtonColors(containerColor: Color = Studio.colors.fill, contentColor: Color = Color.White, disabledContainerColor: Color = Studio.colors.control, disabledContentColor: Color = Studio.colors.inkFaint) =
        IconButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun filledTonalIconButtonColors(containerColor: Color = Studio.colors.control, contentColor: Color = Studio.colors.inkPrimary, disabledContainerColor: Color = Studio.colors.control, disabledContentColor: Color = Studio.colors.inkFaint) =
        IconButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    @Composable fun outlinedIconButtonColors(containerColor: Color = Color.Transparent, contentColor: Color = Studio.colors.inkPrimary, disabledContainerColor: Color = Color.Transparent, disabledContentColor: Color = Studio.colors.inkFaint) =
        IconButtonColors(containerColor, contentColor, disabledContainerColor, disabledContentColor)
    fun shapes(shape: Shape = CircleShape, pressedShape: Shape = shape, checkedShape: Shape = shape) = ButtonShapes(shape, pressedShape)
}

/** Corner rounding of one segment of a connected row: the outer ends are round, the joins are square. */
internal fun segmentShape(index: Int, count: Int): Shape {
    val r = 12.dp
    return when {
        count <= 1 -> RoundedCornerShape(r)
        index == 0 -> RoundedCornerShape(topStart = r, bottomStart = r, topEnd = 0.dp, bottomEnd = 0.dp)
        index == count - 1 -> RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = r, bottomEnd = r)
        else -> RoundedCornerShape(0.dp)
    }
}

val LocalMinimumInteractiveComponentSize = compositionLocalOf { 48.dp }

@Composable
private fun LegacyButton(
    onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape, colors: ButtonColors, border: BorderStroke?, contentPadding: PaddingValues,
    interactionSource: MutableInteractionSource?, hover: Color, content: @Composable RowScope.() -> Unit,
) {
    val container = if (enabled) colors.containerColor else colors.disabledContainerColor
    val ink = if (enabled) colors.contentColor else colors.disabledContentColor
    Box(
        Modifier.defaultMinSize(minHeight = ButtonDefaults.MinHeight, minWidth = ButtonDefaults.MinWidth).then(modifier)
            .studioInteractive(onClick, shape, Modifier, enabled, Role.Button, hoverFill = hover, restFill = container, interaction = interactionSource ?: remember { MutableInteractionSource() })
            .then(if (border != null) Modifier.borderCompat(border, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides ink, LocalTextStyle provides Studio.type.label.copy(fontSize = Studio.type.label.fontSize * 1.08f)) {
            Row(Modifier.padding(contentPadding), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center, content = content)
        }
    }
}

private fun Modifier.borderCompat(border: BorderStroke, shape: Shape): Modifier = this.border(border, shape)

private val defaultShape: Shape = RoundedCornerShape(14.dp)

@Composable
fun Button(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = defaultShape, colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = null, border: BorderStroke? = null, contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null, shapes: ButtonShapes? = null, content: @Composable RowScope.() -> Unit,
) = LegacyButton(onClick, modifier, enabled, shapes?.shape ?: shape, colors, border, contentPadding, interactionSource, colors.containerColor.copy(alpha = 0.88f), content)

@Composable
fun FilledTonalButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = defaultShape, colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    elevation: ButtonElevation? = null, border: BorderStroke? = null, contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null, shapes: ButtonShapes? = null, content: @Composable RowScope.() -> Unit,
) = LegacyButton(onClick, modifier, enabled, shapes?.shape ?: shape, colors, border, contentPadding, interactionSource, Studio.colors.track, content)

@Composable
fun OutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = defaultShape, colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    elevation: ButtonElevation? = null, border: BorderStroke? = BorderStroke(1.dp, Studio.colors.lineStrong), contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null, shapes: ButtonShapes? = null, content: @Composable RowScope.() -> Unit,
) = LegacyButton(onClick, modifier, enabled, shapes?.shape ?: shape, colors, border, contentPadding, interactionSource, Studio.colors.control, content)

@Composable
fun TextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = defaultShape, colors: ButtonColors = ButtonDefaults.textButtonColors(),
    elevation: ButtonElevation? = null, border: BorderStroke? = null, contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    interactionSource: MutableInteractionSource? = null, shapes: ButtonShapes? = null, content: @Composable RowScope.() -> Unit,
) = LegacyButton(onClick, modifier, enabled, shapes?.shape ?: shape, colors, border, contentPadding, interactionSource, Studio.colors.control, content)

@Composable
private fun LegacyIconButton(
    onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape, colors: IconButtonColors, border: BorderStroke?, interactionSource: MutableInteractionSource?,
    hover: Color, content: @Composable () -> Unit,
) {
    val container = if (enabled) colors.containerColor else colors.disabledContainerColor
    val ink = if (enabled) colors.contentColor else colors.disabledContentColor
    val min = LocalMinimumInteractiveComponentSize.current
    Box(
        Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp).then(modifier)
            .studioInteractive(onClick, shape, Modifier, enabled, Role.Button, hoverFill = hover, restFill = container, interaction = interactionSource ?: remember { MutableInteractionSource() })
            .then(if (border != null) Modifier.borderCompat(border, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) { CompositionLocalProvider(LocalContentColor provides ink, content = content) }
}

@Composable
fun IconButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    interactionSource: MutableInteractionSource? = null, content: @Composable () -> Unit,
) = LegacyIconButton(onClick, Modifier.size(40.dp).then(modifier), enabled, CircleShape, colors, null, interactionSource, Studio.colors.control, content)

@Composable
fun FilledIconButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = CircleShape, colors: IconButtonColors = IconButtonDefaults.filledIconButtonColors(),
    interactionSource: MutableInteractionSource? = null, shapes: ButtonShapes? = null, content: @Composable () -> Unit,
) = LegacyIconButton(onClick, Modifier.size(40.dp).then(modifier), enabled, shapes?.shape ?: shape, colors, null, interactionSource, colors.containerColor.copy(alpha = 0.88f), content)

@Composable
fun FilledTonalIconButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = CircleShape, colors: IconButtonColors = IconButtonDefaults.filledTonalIconButtonColors(),
    interactionSource: MutableInteractionSource? = null, shapes: ButtonShapes? = null, content: @Composable () -> Unit,
) = LegacyIconButton(onClick, Modifier.size(40.dp).then(modifier), enabled, shapes?.shape ?: shape, colors, null, interactionSource, Studio.colors.track, content)

@Composable
fun OutlinedIconButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = CircleShape, colors: IconButtonColors = IconButtonDefaults.outlinedIconButtonColors(),
    border: BorderStroke? = BorderStroke(1.dp, Studio.colors.lineStrong), interactionSource: MutableInteractionSource? = null, shapes: ButtonShapes? = null, content: @Composable () -> Unit,
) = LegacyIconButton(onClick, Modifier.size(40.dp).then(modifier), enabled, shapes?.shape ?: shape, colors, border, interactionSource, Studio.colors.control, content)
