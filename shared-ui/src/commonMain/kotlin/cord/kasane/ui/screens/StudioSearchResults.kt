package cord.kasane.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind
import cord.kasane.studio.components.StudioCaption
import cord.kasane.studio.components.StudioText
import cord.kasane.studio.theme.Studio

/** Search overview shared by both clients. The dedicated filters own their own pages. */
@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.studioSearchOverview(
    results: List<CatalogItem>,
    featured: CatalogItem?,
    onFilter: (CatalogKind) -> Unit,
    onOpen: (CatalogItem) -> Unit,
    result: @Composable (CatalogItem) -> Unit,
    query: String,
    featuredArtwork: @Composable (CatalogItem) -> Unit,
    albumShelf: @Composable (List<CatalogItem>) -> Unit,
    onArtistPlay: ((CatalogItem) -> Unit)? = null,
    onArtistRadio: ((CatalogItem) -> Unit)? = null,
    topResult: CatalogItem? = null,
) {
    if (featured?.kind == CatalogKind.ARTIST) {
        item(key = "featured-artist") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.layout.Box(Modifier.clickable { onOpen(featured) }) { featuredArtwork(featured) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val term = query.trim()
                    val match = featured.title.indexOf(term, ignoreCase = true)
                    val accent = Studio.colors.sung
                    val title = buildAnnotatedString {
                        append(featured.title)
                        if (term.isNotEmpty() && match >= 0) {
                            addStyle(SpanStyle(color = accent), match, match + term.length)
                        }
                    }
                    StudioText(title, Modifier.clickable { onOpen(featured) }, style = Studio.type.h2, maxLines = 2)
                    StudioCaption(listOf("Artist", featured.subtitle).filter(String::isNotBlank).joinToString(" · "), maxLines = 2)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (onArtistPlay != null) {
                            StudioButton("Play", { onArtistPlay(featured) }, kind = StudioButtonKind.Paper, icon = cord.kasane.studio.icons.KasaneIcons.Play)
                        }
                        if (onArtistRadio != null) {
                            StudioButton("Radio", { onArtistRadio(featured) }, icon = cord.kasane.studio.icons.KasaneIcons.Radio)
                        }
                        if (onArtistPlay == null && onArtistRadio == null) {
                            StudioButton("Open artist", { onOpen(featured) }, kind = StudioButtonKind.Paper)
                        }
                    }
                }
            }
        }
    } else if (topResult != null && topResult.kind != CatalogKind.ARTIST) {
        item(key = "section:top-result") {
            StudioText(
                "Top result",
                Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                Studio.type.title,
            )
        }
        item(key = "top-result:${topResult.kind.name}:${topResult.id}") {
            result(topResult)
        }
    }
    val groups = results.groupBy(CatalogItem::kind)
    for (kind in CatalogKind.entries) {
        val group = groups[kind].orEmpty().filter {
            !(featured != null && it.kind == featured.kind && it.id == featured.id) &&
                !(topResult != null && it.kind == topResult.kind && it.id == topResult.id)
        }
        if (group.isEmpty()) continue
        item(key = "section:${kind.name}") {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StudioText(kind.label, Modifier.weight(1f), Studio.type.title)
                StudioButton("More ${kind.label.lowercase()}", { onFilter(kind) })
            }
        }
        if (kind == CatalogKind.ALBUM) item(key = "album-shelf") { albumShelf(group) }
        else items(group, key = { "${it.kind.name}:${it.id}" }) { entry -> result(entry) }
    }
}
