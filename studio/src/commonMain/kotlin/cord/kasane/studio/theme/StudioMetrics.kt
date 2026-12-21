package cord.kasane.studio.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The primary input of the platform; it decides control sizes and which states exist (hover, focus ring, tooltips). */
enum class StudioInput { Touch, Pointer, Remote }

/** Radii of docs/design-system.md §3. */
object StudioShapes {
    val coverSmall = 8.dp
    val cover = 10.dp
    val card = 16.dp
    val menu = 14.dp
    val sheetTop = 24.dp
    val segmented = 12.dp
    val round4 = RoundedCornerShape(4.dp)
    val round8 = RoundedCornerShape(8.dp)
    val round12 = RoundedCornerShape(12.dp)
    val round16 = RoundedCornerShape(16.dp)
    val round24 = RoundedCornerShape(24.dp)
    val capsule = RoundedCornerShape(percent = 50)
    val circle = CircleShape
    /** Button radius scales with height: 14 dp at 44 dp. */
    fun button(height: Dp): Dp = (14f * height.value / 44f).dp
}

/** Control sizes per input model (docs/design-system.md §6, §11). */
@Immutable
data class StudioMetrics(
    val input: StudioInput,
    val buttonHeight: Dp,
    val iconButtonHit: Dp,
    val chipHeight: Dp,
    val rowHeight: Dp,
    val minTouchTarget: Dp,
    val focusRing: Dp,
) {
    companion object {
        fun forInput(input: StudioInput) = when (input) {
            StudioInput.Touch -> StudioMetrics(input, 44.dp, 48.dp, 34.dp, 64.dp, 48.dp, 2.dp)
            StudioInput.Pointer -> StudioMetrics(input, 36.dp, 40.dp, 30.dp, 56.dp, 32.dp, 2.dp)
            StudioInput.Remote -> StudioMetrics(input, 48.dp, 56.dp, 40.dp, 72.dp, 48.dp, 3.dp)
        }
    }
}
