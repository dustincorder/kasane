package cord.kasane.studio.compat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.components.StudioSlider
import cord.kasane.studio.components.StudioSwitch
import cord.kasane.studio.components.studioInteractive
import cord.kasane.studio.theme.Studio

@Immutable
class SwitchColors
object SwitchDefaults {
    @Composable fun colors(
        checkedThumbColor: Color = Color.Unspecified, checkedTrackColor: Color = Color.Unspecified, checkedBorderColor: Color = Color.Unspecified,
        uncheckedThumbColor: Color = Color.Unspecified, uncheckedTrackColor: Color = Color.Unspecified, uncheckedBorderColor: Color = Color.Unspecified,
        disabledCheckedThumbColor: Color = Color.Unspecified, disabledCheckedTrackColor: Color = Color.Unspecified,
        disabledUncheckedThumbColor: Color = Color.Unspecified, disabledUncheckedTrackColor: Color = Color.Unspecified,
    ) = SwitchColors()
}

@Composable
fun Switch(
    checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, thumbContent: (@Composable () -> Unit)? = null,
    enabled: Boolean = true, colors: SwitchColors = SwitchDefaults.colors(), interactionSource: MutableInteractionSource? = null,
) = StudioSwitch(checked, onCheckedChange, modifier, enabled)

@Immutable
class SliderColors(val active: Color = Color.Unspecified, val inactive: Color = Color.Unspecified)
object SliderDefaults {
    @Composable fun colors(
        thumbColor: Color = Color.Unspecified, activeTrackColor: Color = Color.Unspecified, activeTickColor: Color = Color.Unspecified,
        inactiveTrackColor: Color = Color.Unspecified, inactiveTickColor: Color = Color.Unspecified,
        disabledThumbColor: Color = Color.Unspecified, disabledActiveTrackColor: Color = Color.Unspecified, disabledInactiveTrackColor: Color = Color.Unspecified,
    ) = SliderColors(activeTrackColor.takeOrElse { thumbColor }, inactiveTrackColor)
}

@Composable
fun Slider(
    value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0, onValueChangeFinished: (() -> Unit)? = null, colors: SliderColors = SliderDefaults.colors(), interactionSource: MutableInteractionSource? = null,
    trackHeight: Dp = 4.dp,
) {
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    StudioSlider(
        fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f),
        onChange = { f ->
            var v = valueRange.start + f * span
            if (steps > 0) { val n = steps + 1; v = valueRange.start + (Math.round(f * n).toFloat() / n) * span }
            onValueChange(v)
        },
        modifier = modifier, onChangeFinished = { onValueChangeFinished?.invoke() }, enabled = enabled,
        color = colors.active.takeOrElse { Studio.colors.sung }, trackHeight = trackHeight,
    )
}

@Composable
fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, colors: Any? = null, interactionSource: MutableInteractionSource? = null) {
    val c = Studio.colors
    val ring = if (selected) c.fill else c.lineStrong
    Box(
        modifier.size(20.dp).clip(CircleShape).border(2.dp, ring, CircleShape)
            .then(if (onClick != null) Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) { if (selected) Box(Modifier.size(10.dp).background(c.fill, CircleShape)) }
}

@Immutable
class ChipColors(val container: Color = Color.Unspecified, val selectedContainer: Color = Color.Unspecified, val label: Color = Color.Unspecified, val selectedLabel: Color = Color.Unspecified)
object FilterChipDefaults {
    @Composable fun filterChipColors(
        containerColor: Color = Color.Unspecified, labelColor: Color = Color.Unspecified, selectedContainerColor: Color = Color.Unspecified, selectedLabelColor: Color = Color.Unspecified,
        selectedLeadingIconColor: Color = Color.Unspecified, iconColor: Color = Color.Unspecified, disabledContainerColor: Color = Color.Unspecified, disabledLabelColor: Color = Color.Unspecified,
    ) = ChipColors(containerColor, selectedContainerColor, labelColor, selectedLabelColor)
}

@Composable
fun FilterChip(
    selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null, shape: Shape = CircleShape,
    colors: ChipColors = ChipColors(), border: BorderStroke? = null, interactionSource: MutableInteractionSource? = null,
) {
    val c = Studio.colors
    val bg = if (selected) c.inkPrimary else c.control
    val fg = if (selected) c.ground else c.inkBody
    Row(
        modifier.defaultMinSize(minHeight = 34.dp).studioInteractive(null, shape, Modifier, enabled, Role.Button, hoverFill = if (selected) c.inkPrimary else c.track, restFill = bg)
            .selectable(selected, enabled = enabled, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg, LocalTextStyle provides Studio.type.label) {
            leadingIcon?.let { it(); Spacer(Modifier.width(6.dp)) }
            label()
            trailingIcon?.let { Spacer(Modifier.width(6.dp)); it() }
        }
    }
}

interface SingleChoiceSegmentedButtonRowScope : RowScope

@Composable
fun SingleChoiceSegmentedButtonRow(modifier: Modifier = Modifier, space: Dp = 0.dp, content: @Composable SingleChoiceSegmentedButtonRowScope.() -> Unit) {
    Row(modifier.height(40.dp), horizontalArrangement = Arrangement.spacedBy(space)) {
        val scope = object : SingleChoiceSegmentedButtonRowScope, RowScope by this {}
        scope.content()
    }
}

@Immutable
class SegmentedButtonColors
object SegmentedButtonDefaults {
    fun itemShape(index: Int, count: Int): Shape = segmentShape(index, count)
    @Composable fun colors(
        activeContainerColor: Color = Color.Unspecified, activeContentColor: Color = Color.Unspecified, inactiveContainerColor: Color = Color.Unspecified,
        inactiveContentColor: Color = Color.Unspecified, activeBorderColor: Color = Color.Unspecified, inactiveBorderColor: Color = Color.Unspecified,
    ) = SegmentedButtonColors()
    @Composable fun Icon(active: Boolean, activeContent: @Composable () -> Unit = {}, inactiveContent: (@Composable () -> Unit)? = null) { if (active) activeContent() else inactiveContent?.invoke() }
}

@Composable
fun SingleChoiceSegmentedButtonRowScope.SegmentedButton(
    selected: Boolean, onClick: () -> Unit, shape: Shape, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: SegmentedButtonColors = SegmentedButtonDefaults.colors(), border: BorderStroke? = null, icon: (@Composable () -> Unit)? = null,
    label: @Composable () -> Unit,
) {
    val c = Studio.colors
    Row(
        Modifier.weight(1f).then(modifier).height(40.dp).border(1.dp, c.lineStrong, shape)
            .studioInteractive(null, shape, Modifier, enabled, Role.RadioButton, hoverFill = if (selected) c.inkPrimary else c.control, restFill = if (selected) c.inkPrimary else Color.Transparent)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) c.ground else c.inkBody, LocalTextStyle provides Studio.type.label) {
            icon?.let { it(); Spacer(Modifier.width(6.dp)) }
            label()
        }
    }
}

@Immutable
class TextFieldColors(
    val focusedContainerColor: Color, val unfocusedContainerColor: Color, val focusedIndicatorColor: Color, val unfocusedIndicatorColor: Color,
    val focusedTextColor: Color, val unfocusedTextColor: Color, val cursorColor: Color,
)

object TextFieldDefaults {
    @Composable fun colors(
        focusedTextColor: Color = Color.Unspecified, unfocusedTextColor: Color = Color.Unspecified, focusedContainerColor: Color = Color.Unspecified, unfocusedContainerColor: Color = Color.Unspecified,
        cursorColor: Color = Color.Unspecified, focusedIndicatorColor: Color = Color.Unspecified, unfocusedIndicatorColor: Color = Color.Unspecified,
        disabledIndicatorColor: Color = Color.Unspecified, errorIndicatorColor: Color = Color.Unspecified, focusedLabelColor: Color = Color.Unspecified, unfocusedLabelColor: Color = Color.Unspecified,
        focusedPlaceholderColor: Color = Color.Unspecified, unfocusedPlaceholderColor: Color = Color.Unspecified,
    ): TextFieldColors {
        val c = Studio.colors
        return TextFieldColors(
            focusedContainerColor.takeOrElse { c.control }, unfocusedContainerColor.takeOrElse { c.control },
            focusedIndicatorColor.takeOrElse { c.inkSecondary }, unfocusedIndicatorColor.takeOrElse { c.line },
            focusedTextColor.takeOrElse { c.inkPrimary }, unfocusedTextColor.takeOrElse { c.inkPrimary }, cursorColor.takeOrElse { c.sung },
        )
    }
}

@Composable
private fun LegacyField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle,
    label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, leadingIcon: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?, isError: Boolean, visualTransformation: VisualTransformation, keyboardOptions: KeyboardOptions, keyboardActions: KeyboardActions,
    singleLine: Boolean, maxLines: Int, minLines: Int, interactionSource: MutableInteractionSource?, shape: Shape, colors: TextFieldColors, outlined: Boolean,
) {
    val c = Studio.colors
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val indicator = when { isError -> c.error; focused -> colors.focusedIndicatorColor; else -> colors.unfocusedIndicatorColor }
    val container = if (outlined) Color.Transparent else if (focused) colors.focusedContainerColor else colors.unfocusedContainerColor
    val ink = if (focused) colors.focusedTextColor else colors.unfocusedTextColor
    Column(modifier) {
        BasicTextField(
            value, onValueChange, Modifier.fillMaxWidth(), enabled, readOnly, textStyle.merge(TextStyle(color = ink)), keyboardOptions, keyboardActions, singleLine,
            if (singleLine) 1 else maxLines, minLines, visualTransformation, interactionSource = source, cursorBrush = SolidColor(colors.cursorColor),
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).clip(shape).background(container, shape).border(if (focused) 2.dp else 1.dp, indicator, shape).padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompositionLocalProvider(LocalContentColor provides c.inkSecondary) { leadingIcon?.let { it(); Spacer(Modifier.width(10.dp)) } }
                    Box(Modifier.weight(1f)) {
                        val empty = value.isEmpty()
                        if (label != null && !(empty && !focused)) CompositionLocalProvider(LocalContentColor provides c.inkSecondary, LocalTextStyle provides Studio.type.tiny) { Box(Modifier.padding(bottom = 18.dp)) { label() } }
                        if (empty) CompositionLocalProvider(LocalContentColor provides c.inkSecondary, LocalTextStyle provides Studio.type.body) {
                            if (label != null && !focused) label() else placeholder?.invoke()
                        }
                        Box(Modifier.padding(top = if (label != null && (!empty || focused)) 14.dp else 0.dp)) { inner() }
                    }
                    CompositionLocalProvider(LocalContentColor provides c.inkSecondary) { trailingIcon?.let { Spacer(Modifier.width(6.dp)); it() } }
                }
            },
        )
        if (supportingText != null) CompositionLocalProvider(LocalContentColor provides if (isError) c.error else c.inkSecondary, LocalTextStyle provides Studio.type.small) {
            Box(Modifier.padding(start = 14.dp, top = 4.dp)) { supportingText() }
        }
    }
}

private val fieldShape = RoundedCornerShape(12.dp)

@Composable
fun OutlinedTextField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, readOnly: Boolean = false, textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null, leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null, suffix: (@Composable () -> Unit)? = null, supportingText: (@Composable () -> Unit)? = null, isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None, keyboardOptions: KeyboardOptions = KeyboardOptions.Default, keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE, minLines: Int = 1, interactionSource: MutableInteractionSource? = null,
    shape: Shape = fieldShape, colors: TextFieldColors = TextFieldDefaults.colors(),
) = LegacyField(
    value, onValueChange,
    modifier, enabled, readOnly, textStyle, label, placeholder, leadingIcon, trailingIcon, supportingText, isError, visualTransformation, keyboardOptions, keyboardActions,
    singleLine, maxLines, minLines, interactionSource, shape, colors, outlined = true,
)

@Composable
fun TextField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, readOnly: Boolean = false, textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null, leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null, suffix: (@Composable () -> Unit)? = null, supportingText: (@Composable () -> Unit)? = null, isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None, keyboardOptions: KeyboardOptions = KeyboardOptions.Default, keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE, minLines: Int = 1, interactionSource: MutableInteractionSource? = null,
    shape: Shape = fieldShape, colors: TextFieldColors = TextFieldDefaults.colors(),
) = LegacyField(
    value, onValueChange,
    modifier, enabled, readOnly, textStyle, label, placeholder, leadingIcon, trailingIcon, supportingText, isError, visualTransformation, keyboardOptions, keyboardActions,
    singleLine, maxLines, minLines, interactionSource, shape, colors, outlined = false,
)

@Composable
fun Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, colors: Any? = null, interactionSource: MutableInteractionSource? = null) {
    val c = Studio.colors
    val shape = RoundedCornerShape(5.dp)
    Box(
        modifier.size(20.dp).clip(shape).background(if (checked) c.fill else Color.Transparent, shape).border(2.dp, if (checked) c.fill else c.lineStrong, shape)
            .then(if (onCheckedChange != null) Modifier.androidxToggle(checked, enabled, onCheckedChange) else Modifier),
        contentAlignment = Alignment.Center,
    ) { if (checked) cord.kasane.studio.components.StudioIcon(cord.kasane.studio.icons.KasaneIcons.Check, Color.White, 14.dp) }
}

private fun Modifier.androidxToggle(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit): Modifier =
    this.toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
