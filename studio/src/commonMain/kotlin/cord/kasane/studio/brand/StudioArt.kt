package cord.kasane.studio.brand

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import cord.kasane.studio.components.StudioIcon
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes

/**
 * Clean artwork frame: no overlays, strips, badges or text. [image] draws the loaded cover (the platform's loader);
 * when it is null the same-shaped placeholder is shown, so layout never changes when art is missing or late.
 */
@Composable
fun StudioArt(
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(if (size.value < 40f) StudioShapes.coverSmall else StudioShapes.cover),
    placeholder: ImageVector = KasaneIcons.MusicNote,
    image: (@Composable () -> Unit)? = null,
    /** Frame height when it differs from the width (videos). */
    height: Dp = size,
) {
    val c = Studio.colors
    Box(modifier.size(size, height).clip(shape).background(c.control), contentAlignment = Alignment.Center) {
        if (image != null) image() else StudioIcon(placeholder, c.inkFaint, size * 0.42f)
    }
}

/** Artist or account picture: a circle; [image] null shows the person placeholder. */
@Composable
fun StudioAvatar(size: Dp, modifier: Modifier = Modifier, image: (@Composable () -> Unit)? = null) =
    StudioArt(size, modifier, CircleShape, KasaneIcons.Person, image)
