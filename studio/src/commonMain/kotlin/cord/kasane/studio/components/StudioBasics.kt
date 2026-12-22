package cord.kasane.studio.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes

/**
 * Text in a Studio role. [style] is one of `Studio.type`; the colour is [color] if given, else the style's own colour,
 * else the primary ink.
 */
@Composable
fun StudioText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Studio.type.body,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    textAlign: TextAlign? = null,
    fontWeight: FontWeight? = null,
    textDecoration: TextDecoration? = null,
    softWrap: Boolean = true,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = StudioText(AnnotatedString(text), modifier, style, color, maxLines, overflow, textAlign, fontWeight, textDecoration, softWrap, minLines, onTextLayout)

@Composable
fun StudioText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = Studio.type.body,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    textAlign: TextAlign? = null,
    fontWeight: FontWeight? = null,
    textDecoration: TextDecoration? = null,
    softWrap: Boolean = true,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val ink = if (color != Color.Unspecified) color else if (style.color != Color.Unspecified) style.color else Studio.colors.inkPrimary
    val merged = style.copy(color = ink, textAlign = textAlign ?: style.textAlign, fontWeight = fontWeight ?: style.fontWeight, textDecoration = textDecoration ?: style.textDecoration)
    BasicText(text, modifier, merged, onTextLayout, overflow, softWrap, maxLines, minLines)
}

/** Secondary line under a title: body role in the secondary ink. */
@Composable
fun StudioCaption(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) =
    StudioText(text, modifier, Studio.type.small, Studio.colors.inkSecondary, maxLines)

/** Top bar of a pushed screen: back arrow (when [onBack] is given), a heading and trailing actions. */
@Composable
fun StudioTopBar(title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, backLabel: String = "Back", actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) StudioIconButton(KasaneIcons.ArrowBack, backLabel, onBack)
        else Spacer(Modifier.width(16.dp))
        StudioText(title, Modifier.weight(1f).semantics { heading() }, Studio.type.h2, maxLines = 1)
        actions()
    }
}

/** Linear progress. [progress] null means unknown (a sliding segment). */
@Composable
fun StudioProgressBar(progress: Float?, modifier: Modifier = Modifier, color: Color = Studio.colors.sung, track: Color = Studio.colors.track) {
    val shape = RoundedCornerShape(2.dp)
    Box(modifier.fillMaxWidth().height(4.dp).clip(shape).background(track)) {
        if (progress != null) Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(color, shape))
        else {
            val x by rememberInfiniteTransition(label = "progress").animateFloat(-0.4f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "x")
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().fillMaxHeight()) {
                Box(Modifier.padding(start = maxWidth * x.coerceAtLeast(0f)).width(maxWidth * 0.4f).fillMaxHeight().background(color, shape))
            }
        }
    }
}

/** Boxed text input with a label above it. Never shrinks below a 48 dp touch target. */
@Composable
fun StudioTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    password: Boolean = false,
    error: String? = null,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    minLines: Int = 1,
) {
    val c = Studio.colors
    val shape = RoundedCornerShape(StudioShapes.card)
    Column(modifier.fillMaxWidth()) {
        if (label.isNotEmpty()) StudioText(label, Modifier.padding(bottom = 6.dp, start = 2.dp), Studio.type.label, c.inkSecondary)
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(c.control).border(1.dp, if (error != null) c.error else c.line, shape).padding(horizontal = 14.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty() && placeholder.isNotEmpty()) StudioText(placeholder, style = Studio.type.body, color = c.inkFaint, maxLines = 1)
            BasicTextField(
                value, onValueChange, Modifier.fillMaxWidth(), enabled = enabled, singleLine = singleLine, minLines = minLines,
                textStyle = Studio.type.body.copy(color = c.inkPrimary), cursorBrush = SolidColor(c.sung), keyboardOptions = keyboardOptions,
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            )
        }
        if (error != null) StudioText(error, Modifier.padding(top = 4.dp, start = 2.dp), Studio.type.small, c.error)
    }
}

/** A dialog button: [kind] is [StudioButtonKind.Paper] for the main answer, [StudioButtonKind.Red] when it destroys something. */
data class StudioDialogAction(val text: String, val onClick: () -> Unit, val kind: StudioButtonKind = StudioButtonKind.Quiet, val enabled: Boolean = true)

/** Modal dialog: heading, body, at most two answers. Dismisses on Back and on outside press unless [dismissible] is false. */
@Composable
fun StudioDialog(
    title: String,
    onDismiss: () -> Unit,
    confirm: StudioDialogAction?,
    modifier: Modifier = Modifier,
    dismiss: StudioDialogAction? = null,
    dismissible: Boolean = true,
    icon: ImageVector? = null,
    summary: String? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val c = Studio.colors
    val shape = RoundedCornerShape(StudioShapes.card + 4.dp)
    Dialog(onDismiss, DialogProperties(dismissOnBackPress = dismissible, dismissOnClickOutside = dismissible, usePlatformDefaultWidth = false)) {
        Column(modifier.padding(24.dp).widthIn(min = 280.dp, max = 520.dp).clip(shape).background(c.raised, shape).border(1.dp, c.lineStrong, shape).padding(24.dp)) {
            if (icon != null) StudioIcon(icon, c.inkSecondary, modifier = Modifier.padding(bottom = 8.dp))
            StudioText(title, Modifier.semantics { heading() }, Studio.type.h2, maxLines = 2)
            if (summary != null) StudioCaption(summary, Modifier.padding(top = 4.dp), maxLines = 2)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.weight(1f, fill = false).padding(bottom = 20.dp), content = body)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                if (dismiss != null) StudioButton(dismiss.text, dismiss.onClick, kind = dismiss.kind, enabled = dismiss.enabled)
                if (confirm != null) StudioButton(confirm.text, confirm.onClick, kind = confirm.kind, enabled = confirm.enabled)
            }
        }
    }
}

/** Check box with an optional label; the whole row is the target. */
@Composable
fun StudioCheckbox(checked: Boolean, onCheckedChange: (Boolean) -> Unit, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, summary: String? = null) {
    val c = Studio.colors
    Row(
        modifier.heightIn(min = 48.dp).studioInteractive({ onCheckedChange(!checked) }, RoundedCornerShape(8.dp), Modifier, enabled, Role.Checkbox, hoverFill = c.control)
            .semantics { toggleableState = ToggleableState(checked) }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape = RoundedCornerShape(5.dp)
        Box(Modifier.size(20.dp).clip(shape).background(if (checked) c.sung else Color.Transparent).border(1.5.dp, if (checked) c.sung else c.lineStrong, shape), contentAlignment = Alignment.Center) {
            if (checked) StudioIcon(KasaneIcons.Check, c.ground, 14.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            StudioText(label, style = Studio.type.body, color = if (enabled) c.inkPrimary else c.inkFaint, maxLines = 1)
            if (!summary.isNullOrBlank()) StudioCaption(summary, maxLines = 1)
        }
    }
}

/** Hairline between side-by-side regions. */
@Composable
fun StudioVerticalDivider(modifier: Modifier = Modifier) {
    Box(modifier.width(1.dp).fillMaxHeight().background(Studio.colors.line))
}
