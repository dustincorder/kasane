package cord.kasane.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration

/** Link look from the design system: plain at rest, `onSurface` (underlined where hover exists) on hover, focus and press. */
@Composable
fun kasaneLinkStyles(): TextLinkStyles {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val active = SpanStyle(color = onSurface, textDecoration = TextDecoration.Underline)
    return TextLinkStyles(
        style = SpanStyle(textDecoration = TextDecoration.None),
        focusedStyle = active,
        hoveredStyle = active,
        pressedStyle = SpanStyle(color = onSurface),
    )
}
