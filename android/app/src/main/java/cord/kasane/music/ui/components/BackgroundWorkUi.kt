package cord.kasane.music.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.music.backgroundwork.BackgroundWorkBus
import cord.kasane.music.backgroundwork.BackgroundWorkState

/**
 * The modest background-activity indicator (SCREEN_SPEC §4): invisible while nothing
 * happens, a small chip counting active work otherwise; tap opens the detail sheet.
 * Words, not internals: music is "analyzed" for mood, songs are "saved".
 */
@Composable
fun BackgroundWorkChip(bus: BackgroundWorkBus) {
    val state by bus.state.collectAsState()
    if (state.idle) return
    var details by remember { mutableStateOf(false) }
    TextButton(onClick = { details = true }, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(Icons.Outlined.GraphicEq, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(workSummary(state), maxLines = 1, color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelMedium)
    }
    if (details) BackgroundWorkSheet(state) { details = false }
}

private fun workSummary(s: BackgroundWorkState): String {
    val parts = mutableListOf<String>()
    if (s.analysis.active) {
        val a = s.analysis
        parts += if (a.paused) "Analysis paused" else "Analyzing ${a.completed + a.failed + 1} of ${a.total}"
    }
    if (s.downloads.isNotEmpty()) parts += "Saving ${s.downloads.size}"
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackgroundWorkSheet(state: BackgroundWorkState, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Background activity", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            val a = state.analysis
            if (a.active) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.GraphicEq, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Music analysis", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (a.paused) "Paused — resumes when the device is idle and charging"
                            else "${a.completed} of ${a.total} tracks" + if (a.failed > 0) " · ${a.failed} couldn't be analyzed" else "",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!a.paused && a.currentTrackId != null) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
                if (a.total > 0) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (a.completed + a.failed).toFloat() / a.total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(16.dp))
            }
            if (state.downloads.isNotEmpty()) {
                Text("Saving for offline", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.fillMaxWidth().height((state.downloads.size.coerceAtMost(5) * 56).dp)) {
                    items(state.downloads, key = { it.trackId }) { d ->
                        val frac = d.fraction
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                            Icon(Icons.Outlined.CloudDownload, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d.title.ifBlank { "Track" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium)
                                if (frac != null) {
                                    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                            frac?.let {
                                Spacer(Modifier.width(8.dp))
                                Text("${(it * 100).toInt()}%", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
