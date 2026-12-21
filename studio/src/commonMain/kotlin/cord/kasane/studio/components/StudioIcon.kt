package cord.kasane.studio.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Tinted vector icon. The glyph is decorative for accessibility unless [contentDescription] is given: the control that owns it carries the label.
 * Stroke weight belongs to the vector (see KasaneIcons); selection uses the filled variants.
 */
@Composable
fun StudioIcon(icon: ImageVector, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier, contentDescription: String? = null) {
    Image(rememberVectorPainter(icon), contentDescription = contentDescription, modifier = modifier.size(size), colorFilter = ColorFilter.tint(tint))
}
