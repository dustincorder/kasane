package cord.kasane.ui.components

import cord.kasane.studio.compat.Text

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import cord.kasane.studio.compat.HorizontalDivider
import cord.kasane.studio.compat.Surface
import cord.kasane.studio.compat.TextButton
import cord.kasane.studio.compat.ButtonColors
import cord.kasane.studio.compat.ButtonDefaults
import cord.kasane.studio.compat.IconButtonColors
import cord.kasane.studio.compat.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.icons.KasaneIcons

/** Inline notice (design-system `KasaneBanner`): raised fill, hairline, radius 8, neutral icon and text, optional trailing action. */
@Composable
fun KasaneBanner(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = KasaneIcons.Info,
    isError: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    maxLines: Int = 2,
) {
    val colors = Studio.colors
    val shape = RoundedCornerShape(8.dp)
    Surface(
        color = colors.control,
        shape = shape,
        border = BorderStroke(1.dp, colors.line),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = if (actionLabel != null) 4.dp else 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StudioIcon(icon, if (isError) colors.error else colors.inkSecondary, modifier = Modifier.size(16.dp))
            StudioText(
                text,
                style = Studio.type.body,
                color = colors.inkPrimary,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                TextButton(
                    onClick = onAction,
                    shape = KasaneButtonShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.inkPrimary),
                ) { Text(actionLabel, maxLines = 1, softWrap = false, style = Studio.type.label) }
            }
        }
    }
}

/**
 * Text tabs (design-system `KasaneTabs`): selected label and a 2 dp underline in `onSurface`, idle `onSurfaceVariant`,
 * a 1 dp hairline under the whole row. Scrolls horizontally when the labels do not fit.
 */
@Composable
fun KasaneTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    edgePadding: Dp = 16.dp,
) {
    val colors = Studio.colors
    Box(modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.align(Alignment.BottomStart), color = colors.line)
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = edgePadding),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            labels.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Column(
                    Modifier
                        .height(36.dp)
                        .width(IntrinsicSize.Max)
                        .clickable(role = Role.Tab, onClickLabel = label) { onSelect(index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        StudioText(
                            label,
                            style = Studio.type.label,
                            color = if (selected) colors.inkPrimary else colors.inkSecondary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (selected) colors.inkPrimary else androidx.compose.ui.graphics.Color.Transparent))
                }
            }
        }
    }
}

/** Secondary variant (design-system): raised fill, hairline border, `onSurface` content. */
@Composable
fun kasaneSecondaryIconColors(): IconButtonColors =
    IconButtonDefaults.outlinedIconButtonColors(
        containerColor = Studio.colors.control,
        contentColor = Studio.colors.inkPrimary,
    )

@Composable
fun kasaneSecondaryButtonColors(): ButtonColors =
    ButtonDefaults.filledTonalButtonColors(
        containerColor = Studio.colors.control,
        contentColor = Studio.colors.inkPrimary,
    )

@Composable
fun kasaneSecondaryBorder(): BorderStroke = BorderStroke(1.dp, Studio.colors.line)
