package cord.kasane.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cord.kasane.music.neural.NeuralControl
import cord.kasane.music.neural.NeuralModelPack

@Composable
fun NeuralSettings(control: NeuralControl, offline: Boolean) {
    val state by control.state.collectAsState()
    val pack = NeuralModelPack.ESSENTIA_MUSICNN
    var details by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Neural audio analysis", style = MaterialTheme.typography.titleMedium)
        Text("Use local audio analysis for mood, Smart Mix and offline suggestions. YouTube Music shelves stay unchanged.",
            style = MaterialTheme.typography.bodyMedium)
        if (state.installed) {
            KasaneSettingsSwitch("MusiCNN", "${state.count} tracks analyzed", state.enabled, !state.busy, control::enable)
            TextButton({ deleting = true }, enabled = !state.busy) { Text("Delete pack and results") }
        } else {
            Text("MusiCNN · 3.66 MB · ${pack.license}", style = MaterialTheme.typography.labelLarge)
            Button({ details = true }, enabled = !state.busy) { Text("View pack") }
        }
        if (state.busy) {
            val progress = state.progress
            if (progress == null) LinearProgressIndicator() else LinearProgressIndicator(progress = { progress })
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    if (details || deleting) AlertDialog(
        onDismissRequest = { details = false; deleting = false },
        title = { Text(if (deleting) "Delete MusiCNN?" else pack.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (deleting) Text("Removes the weights and cached results. Music and standard audio analysis are kept.")
                else {
                    Text("${pack.version}\n${pack.totalBytes} bytes\n${pack.license}\n${pack.licenseNote}\n${pack.licenseUrl}")
                    if (offline) Text("Turn off Offline Only to download. Installed models work offline.")
                    pack.files.forEach { Text("${it.url}\nSHA-256: ${it.sha256}", style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = {
            TextButton({
                if (deleting) control.delete() else control.download()
                details = false
                deleting = false
            }, enabled = !state.busy && (deleting || !offline)) { Text(if (deleting) "Delete" else "Download") }
        },
        dismissButton = { TextButton({ details = false; deleting = false }) { Text("Cancel") } },
    )
}
