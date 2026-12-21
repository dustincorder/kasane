package cord.kasane.studio.compat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioContrast
import cord.kasane.studio.components.studioInteractive

inline fun Color.takeOrElse(block: () -> Color): Color = if (this != Color.Unspecified) this else block()

/** Ink that reads on [background]: primary ink on dark and mid surfaces, the ground colour on light ink fills. */
@Composable
fun contentColorFor(background: Color): Color {
    val c = Studio.colors
    return if (StudioContrast.ratio(c.inkPrimary, background) >= 3.0) c.inkPrimary else c.ground
}

@Composable
fun Text(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null, fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null, textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null, style: TextStyle = LocalTextStyle.current,
) = Text(AnnotatedString(text), modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing, textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, onTextLayout = onTextLayout, style = style)

@Composable
fun Text(
    text: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null, fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null, textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1,
    inlineContent: Map<String, androidx.compose.foundation.text.InlineTextContent> = mapOf(),
    onTextLayout: ((TextLayoutResult) -> Unit)? = null, style: TextStyle = LocalTextStyle.current,
) {
    val resolved = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current.takeOrElse { Studio.colors.inkPrimary } } }
    val merged = style.merge(
        TextStyle(
            color = resolved, fontSize = fontSize, fontWeight = fontWeight, fontStyle = fontStyle, fontFamily = fontFamily, letterSpacing = letterSpacing,
            textDecoration = textDecoration, textAlign = textAlign ?: TextAlign.Unspecified, lineHeight = lineHeight,
        ),
    )
    BasicText(text, modifier, merged, onTextLayout, overflow, softWrap, maxLines, minLines, inlineContent)
}

@Composable
fun Icon(imageVector: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(rememberVectorPainter(imageVector), contentDescription, modifier, tint)

@Composable
fun Icon(painter: Painter, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    val semantic = if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription; role = Role.Image } else Modifier
    val color = tint.takeOrElse { Studio.colors.inkPrimary }
    Image(painter, null, modifier.then(semantic).size(24.dp), colorFilter = ColorFilter.tint(color))
}

@Composable
fun Icon(bitmap: androidx.compose.ui.graphics.ImageBitmap, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(androidx.compose.ui.graphics.painter.BitmapPainter(bitmap), contentDescription, modifier, tint)

/** A plain container: fill, shape, border, and the content colour for what it holds. Flat: elevation parameters are accepted and ignored. */
@Composable
fun Surface(
    modifier: Modifier = Modifier, shape: Shape = RectangleShape, color: Color = Studio.colors.ground, contentColor: Color = contentColorFor(color),
    tonalElevation: Dp = 0.dp, shadowElevation: Dp = 0.dp, border: BorderStroke? = null, content: @Composable () -> Unit,
) {
    Box(
        modifier.then(if (border != null) Modifier.border(border, shape) else Modifier).clip(shape).background(color, shape),
        propagateMinConstraints = true,
    ) { CompositionLocalProvider(LocalContentColor provides contentColor, content = content) }
}

@Composable
fun Surface(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = RectangleShape, color: Color = Studio.colors.ground,
    contentColor: Color = contentColorFor(color), tonalElevation: Dp = 0.dp, shadowElevation: Dp = 0.dp, border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null, content: @Composable () -> Unit,
) {
    Surface(
        Modifier.then(modifier).studioInteractive(onClick, shape, Modifier, enabled, Role.Button, hoverFill = Studio.colors.control.copy(alpha = 0.6f), interaction = interactionSource ?: remember { MutableInteractionSource() }),
        shape, color, contentColor, tonalElevation, shadowElevation, border, content,
    )
}

@Composable
fun HorizontalDivider(modifier: Modifier = Modifier, thickness: Dp = 1.dp, color: Color = LegacyTheme.colorScheme.outlineVariant) =
    Box(modifier.fillMaxWidth().height(thickness).background(color))

@Composable
fun VerticalDivider(modifier: Modifier = Modifier, thickness: Dp = 1.dp, color: Color = LegacyTheme.colorScheme.outlineVariant) =
    Box(modifier.fillMaxHeight().width(thickness).background(color))

@Composable
fun LinearProgressIndicator(
    progress: () -> Float, modifier: Modifier = Modifier, color: Color = Studio.colors.sung, trackColor: Color = Studio.colors.track,
    strokeCap: StrokeCap = StrokeCap.Round, gapSize: Dp = 0.dp, drawStopIndicator: (androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit)? = null,
) {
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        val h = size.height
        drawRoundRect(trackColor, Offset.Zero, size, androidx.compose.ui.geometry.CornerRadius(h / 2))
        drawRoundRect(color, Offset.Zero, Size(size.width * progress().coerceIn(0f, 1f), h), androidx.compose.ui.geometry.CornerRadius(h / 2))
    }
}

@Composable
fun LinearProgressIndicator(
    modifier: Modifier = Modifier, color: Color = Studio.colors.sung, trackColor: Color = Studio.colors.track, strokeCap: StrokeCap = StrokeCap.Round, gapSize: Dp = 0.dp,
) {
    val t = rememberInfiniteTransition(label = "linear")
    val x by t.animateFloat(-0.4f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "x")
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        val h = size.height
        drawRoundRect(trackColor, Offset.Zero, size, androidx.compose.ui.geometry.CornerRadius(h / 2))
        val start = (size.width * x).coerceAtLeast(0f); val end = (size.width * (x + 0.4f)).coerceAtMost(size.width)
        if (end > start) drawRoundRect(color, Offset(start, 0f), Size(end - start, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
    }
}

@Composable
fun CircularProgressIndicator(
    modifier: Modifier = Modifier, color: Color = Studio.colors.sung, strokeWidth: Dp = 3.dp, trackColor: Color = Color.Transparent, strokeCap: StrokeCap = StrokeCap.Round,
) {
    val t = rememberInfiniteTransition(label = "circular")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "angle")
    Canvas(modifier.size(40.dp)) {
        val st = strokeWidth.toPx()
        val d = Size(size.width - st, size.height - st)
        if (trackColor != Color.Transparent) drawArc(trackColor, 0f, 360f, false, Offset(st / 2, st / 2), d, style = Stroke(st))
        drawArc(color, angle, 270f, false, Offset(st / 2, st / 2), d, style = Stroke(st, cap = strokeCap))
    }
}

@Composable
fun CircularProgressIndicator(
    progress: () -> Float, modifier: Modifier = Modifier, color: Color = Studio.colors.sung, strokeWidth: Dp = 3.dp, trackColor: Color = Studio.colors.track, strokeCap: StrokeCap = StrokeCap.Round,
) {
    Canvas(modifier.size(40.dp)) {
        val st = strokeWidth.toPx()
        val d = Size(size.width - st, size.height - st)
        drawArc(trackColor, 0f, 360f, false, Offset(st / 2, st / 2), d, style = Stroke(st))
        drawArc(color, -90f, 360f * progress().coerceIn(0f, 1f), false, Offset(st / 2, st / 2), d, style = Stroke(st, cap = strokeCap))
    }
}
