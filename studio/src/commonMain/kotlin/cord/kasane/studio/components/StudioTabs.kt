package cord.kasane.studio.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.theme.Studio

/**
 * Text tabs (design-system `StudioTabs`): selected label and a 2 dp underline in `onSurface`, idle `onSurfaceVariant`,
 * a 1 dp hairline under the whole row. Scrolls horizontally when the labels do not fit.
 */
@Composable
fun StudioTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    edgePadding: Dp = 16.dp,
    chips: Boolean = false,
) {
    if (chips) {
        Row(
            modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()
                .padding(horizontal = edgePadding, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            labels.forEachIndexed { index, label ->
                StudioChip(label, index == selectedIndex, { onSelect(index) })
            }
        }
        return
    }
    val colors = Studio.colors
    Box(modifier.fillMaxWidth()) {
        StudioDivider(Modifier.align(Alignment.BottomStart))
        Row(
            Modifier.horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = edgePadding),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            labels.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Column(
                    Modifier
                        .height(Studio.metrics.buttonHeight)
                        .width(IntrinsicSize.Max)
                        .selectable(selected, role = Role.Tab) { onSelect(index) },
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
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (selected) colors.inkPrimary else Color.Transparent))
                }
            }
        }
    }
}
