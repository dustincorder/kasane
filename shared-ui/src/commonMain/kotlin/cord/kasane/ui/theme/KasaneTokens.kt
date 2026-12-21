package cord.kasane.ui.theme

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import cord.kasane.studio.theme.Studio

/** One-pixel hairline in the Studio line colours. */
@Composable
fun Modifier.kasaneBorder(shape: Shape = RoundedCornerShape(8.dp), strong: Boolean = false): Modifier =
    border(1.dp, if (strong) Studio.colors.lineStrong else Studio.colors.line, shape)
