package cord.kasane.studio.brand

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.components.StudioIcon
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio

/** What a track or collection is doing on this device (docs/design-system.md §4). Marks sit in the text line, never on artwork. */
enum class StudioState { None, Playing, Saved, Saving }

/**
 * Compact state mark: rising bars (playing), check-circle (saved on this device), progress ring (saving).
 * [label] is the accessibility description ("Playing", "Saved on this device", "Saving 64 %").
 */
@Composable
fun StudioStateMark(state: StudioState, label: String, modifier: Modifier = Modifier, progress: Float = 0f, size: Dp = 16.dp) {
    val c = Studio.colors
    val desc = Modifier.semantics { contentDescription = label }
    when (state) {
        StudioState.None -> {}
        StudioState.Playing -> Canvas(modifier.then(desc).size(size)) {
            val w = this.size.width * 0.22f; val gap = this.size.width * 0.12f
            listOf(0.55f, 1f, 0.75f).forEachIndexed { i, h ->
                drawRoundRect(c.sung, Offset(i * (w + gap), this.size.height * (1 - h)), Size(w, this.size.height * h), CornerRadius(w / 2))
            }
        }
        StudioState.Saved -> StudioIcon(KasaneIcons.CheckCircle, c.inkBody, size, modifier.then(desc))
        StudioState.Saving -> Canvas(modifier.then(desc).size(size)) {
            val st = 2.dp.toPx(); val d = this.size.width - st
            drawArc(c.track, 0f, 360f, false, Offset(st / 2, st / 2), Size(d, d), style = Stroke(st))
            drawArc(c.voice2, -90f, 360f * progress.coerceIn(0f, 1f), false, Offset(st / 2, st / 2), Size(d, d), style = Stroke(st, cap = StrokeCap.Round))
        }
    }
}
