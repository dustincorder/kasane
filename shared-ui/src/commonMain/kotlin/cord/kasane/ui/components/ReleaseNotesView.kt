package cord.kasane.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import cord.kasane.music.ota.ReleaseNotes.Block
import cord.kasane.music.ota.ReleaseNotes.Span

/** Renders parsed release notes in Studio styling: neutral text, plain links, no accent. */
@Composable
fun ReleaseNotesView(
    blocks: List<Block>,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val linkStyles = kasaneLinkStyles()
    val typography = MaterialTheme.typography
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is Block.Heading -> Text(
                    text = spansToText(block.spans, colors.onSurface, colors.onSurface, colors.surfaceContainerHigh, linkStyles, onOpenUrl),
                    style = typography.titleSmall,
                    color = colors.onSurface,
                    modifier = Modifier.padding(top = if (index == 0) 0.dp else 8.dp),
                )
                is Block.Bullet -> Row(Modifier.padding(start = (block.depth * 12).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.padding(top = 7.dp).size(4.dp).clip(CircleShape).background(colors.onSurfaceVariant.copy(alpha = 0.6f)))
                    Text(
                        text = spansToText(block.spans, colors.onSurfaceVariant, colors.onSurface, colors.surfaceContainerHigh, linkStyles, onOpenUrl),
                        style = typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
                is Block.Commit -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val sha = remember(block.url, block.shortSha) {
                        listOf(Span.Link(block.shortSha, block.url))
                    }
                    Text(
                        text = spansToText(sha, colors.onSurfaceVariant, colors.onSurface, colors.surfaceContainerHigh, linkStyles, onOpenUrl),
                        style = typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = block.subject,
                        style = typography.bodySmall,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width(2.dp).fillMaxHeight().background(colors.outlineVariant))
                    Text(
                        text = spansToText(block.spans, colors.onSurfaceVariant, colors.onSurface, colors.surfaceContainerHigh, linkStyles, onOpenUrl),
                        style = typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
                is Block.Paragraph -> Text(
                    text = spansToText(block.spans, colors.onSurfaceVariant, colors.onSurface, colors.surfaceContainerHigh, linkStyles, onOpenUrl),
                    style = typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

private fun spansToText(
    spans: List<Span>,
    base: Color,
    strong: Color,
    codeBackground: Color,
    linkStyles: TextLinkStyles,
    onOpenUrl: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        when (span) {
            is Span.Text -> append(span.text)
            is Span.Bold -> withStyle(SpanStyle(color = strong, fontWeight = FontWeight.SemiBold)) { append(span.text) }
            is Span.Code -> withStyle(SpanStyle(color = strong, background = codeBackground)) { append(span.text) }
            is Span.Link -> withLink(LinkAnnotation.Clickable(span.url, linkStyles) { onOpenUrl(span.url) }) {
                withStyle(SpanStyle(color = base)) { append(span.text) }
            }
        }
    }
}
