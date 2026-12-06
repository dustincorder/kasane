package cord.kasane.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.music.backgroundwork.BackgroundWorkState

/** Concise player-bar chip summary shared between Desktop and Android. */
fun formatBackgroundWorkSummary(s: BackgroundWorkState): String {
    val parts = mutableListOf<String>()
    if (s.analysis.active) {
        val a = s.analysis
        val currentIdx = (a.completed + a.failed + 1).coerceAtMost(a.total.coerceAtLeast(1))
        parts += if (a.paused) "Analysis paused" else "Analyzing $currentIdx of ${a.total.coerceAtLeast(currentIdx)}"
    }
    if (s.downloads.isNotEmpty()) parts += "Saving ${s.downloads.size}"
    return parts.joinToString(" · ")
}

/**
 * Shared Background Activity body rendered inside Desktop's `AlertDialog` and Android's
 * `ModalBottomSheet`:
 * - Names the currently analyzed track (`Title — Artist`, single-line ellipsized; never raw IDs).
 * - Handles between-track gaps (`Preparing next track…`), paused state (without stale track name),
 *   and completion while open (`All background tasks finished.`) cleanly.
 */
@Composable
fun BackgroundWorkContent(
    state: BackgroundWorkState,
    pauseHint: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val a = state.analysis

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (a.active) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.GraphicEq,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = colors.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Music analysis", style = MaterialTheme.typography.titleSmall)
                        val countLine = buildString {
                            append("${a.completed} of ${a.total} tracks")
                            if (a.failed > 0) append(" · ${a.failed} skipped")
                            if (a.paused) append(" · Paused")
                        }
                        Text(
                            text = countLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                        val activeDetail = when {
                            a.paused -> pauseHint
                            a.currentTrackId != null -> a.currentTrackLabel() ?: "Analyzing current track…"
                            a.pending > 0 -> "Preparing next track…"
                            else -> null
                        }
                        if (activeDetail != null) {
                            Text(
                                text = activeDetail,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (a.paused || a.currentTrackLabel() == null) colors.onSurfaceVariant else colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!a.paused && a.currentTrackId != null) {
                        Spacer(Modifier.width(8.dp))
                        KasaneLoadingIndicator(size = 24.dp, contained = false, color = colors.primary)
                    }
                }
                if (a.total > 0) {
                    val frac = ((a.completed + a.failed).toFloat() / a.total.coerceAtLeast(1)).coerceIn(0f, 1f)
                    if (!a.paused && a.currentTrackId != null) {
                        KasaneWavyProgressIndicator(
                            progress = { frac.coerceAtLeast(0.03f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                            color = colors.primary,
                            trackColor = colors.surfaceContainerHighest,
                        )
                    }
                }
            }
        }

        if (a.active && state.downloads.isNotEmpty()) {
            HorizontalDivider(color = colors.outlineVariant)
        }

        if (state.downloads.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Saving for offline", style = MaterialTheme.typography.titleSmall)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.downloads.take(8).forEach { d ->
                        val frac = d.fraction
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                                tint = colors.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                val label = buildString {
                                    append(d.title.ifBlank { "Track" })
                                    if (d.artist.isNotBlank()) append(" — ${d.artist}")
                                }
                                Text(
                                    text = label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (frac != null) {
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier.fillMaxWidth().height(4.dp),
                                        color = colors.primary,
                                        trackColor = colors.surfaceContainerHighest,
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth().height(4.dp),
                                        color = colors.primary,
                                        trackColor = colors.surfaceContainerHighest,
                                    )
                                }
                            }
                            frac?.let {
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    "${(it * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!a.active && state.downloads.isEmpty()) {
            Text(
                "All background tasks finished.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
}
