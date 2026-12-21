package cord.kasane.studio.brand

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import cord.kasane.studio.theme.Studio

/** Per-line fill of a wrapped wipe: whole lines first, the current line to its own width (docs/design-system.md §5). */
fun wipeLineFractions(lineCount: Int, progress: Float): List<Float> {
    if (lineCount <= 0) return emptyList()
    val p = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
    val total = p * lineCount
    return List(lineCount) { (total - it).coerceIn(0f, 1f) }
}

/** The revealed rectangle of one text line. Right-to-left text is revealed from the right edge. */
fun wipeLineRect(left: Float, right: Float, top: Float, bottom: Float, fraction: Float, rtl: Boolean): Rect {
    val w = (right - left) * fraction
    return if (rtl) Rect(right - w, top, right, bottom) else Rect(left, top, left + w, bottom)
}

/**
 * Progress sung through text: [text] is drawn in [base] and again in [fill]; the second copy is revealed in reading order.
 * Wraps up to [maxLines] and is never clipped. Linear, driven by real time, static when [fraction] does not move.
 */
@Composable
fun StudioWipeText(
    text: String,
    style: TextStyle,
    fraction: Float,
    modifier: Modifier = Modifier,
    base: Color = Studio.colors.inkPrimary,
    fill: Color = Studio.colors.sung,
    maxLines: Int = 1,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var layout by remember(text, style) { mutableStateOf<TextLayoutResult?>(null) }
    Box(modifier) {
        BasicText(text, style = style.copy(color = base), maxLines = maxLines, overflow = TextOverflow.Ellipsis, onTextLayout = { layout = it })
        BasicText(
            text, style = style.copy(color = fill), maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics { }.drawWithContent {
                val l = layout
                if (l == null) {
                    val f = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
                    clipRect(left = if (rtl) size.width * (1 - f) else 0f, right = if (rtl) size.width else size.width * f) { this@drawWithContent.drawContent() }
                } else {
                    val path = Path()
                    wipeLineFractions(l.lineCount, fraction).forEachIndexed { i, f ->
                        if (f > 0f) path.addRect(wipeLineRect(l.getLineLeft(i), l.getLineRight(i), l.getLineTop(i), l.getLineBottom(i), f, rtl))
                    }
                    clipPath(path) { this@drawWithContent.drawContent() }
                }
            },
        )
    }
}
