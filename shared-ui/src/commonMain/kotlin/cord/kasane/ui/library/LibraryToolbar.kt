package cord.kasane.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.components.StudioIconButton
import cord.kasane.studio.components.StudioMenu
import cord.kasane.studio.components.StudioMenuEntry
import cord.kasane.studio.components.StudioSearchField
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio

/** Search, sort and list/grid switch of a Library view. Sort opens a menu; the layout button names the layout it switches to. */
@Composable
fun LibraryToolbar(
    query: String,
    onQuery: (String) -> Unit,
    sort: LibrarySort,
    onSort: (LibrarySort) -> Unit,
    layout: LibraryLayout,
    onLayout: (LibraryLayout) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    pad: Dp = 16.dp,
) {
    var menu by remember { mutableStateOf(false) }
    LibrarySearchBar(query, onQuery, placeholder, modifier, pad) {
        Box {
            StudioIconButton(KasaneIcons.Sort, "Sort: ${sort.label}", { menu = true }, tint = Studio.colors.inkSecondary)
            if (menu) StudioMenu(LibrarySort.entries.map { s -> StudioMenuEntry(s.label, { onSort(s) }, checked = s == sort) }, onDismiss = { menu = false })
        }
        if (layout == LibraryLayout.List) StudioIconButton(KasaneIcons.Grid, "Show as grid", { onLayout(LibraryLayout.Grid) }, tint = Studio.colors.inkSecondary)
        else StudioIconButton(KasaneIcons.Rows, "Show as list", { onLayout(LibraryLayout.List) }, tint = Studio.colors.inkSecondary)
    }
}


/** Search within an existing library view. Optional controls share the same row. */
@Composable
fun LibrarySearchBar(
    query: String,
    onQuery: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    pad: Dp = 16.dp,
    controls: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = pad, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        StudioSearchField(query, onQuery, placeholder, Modifier.weight(1f), clearLabel = "Clear search", height = 44.dp)
        controls()
    }
}
