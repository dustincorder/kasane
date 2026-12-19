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
import cord.kasane.music.neural.PackState

@Composable
fun NeuralSettings(control: NeuralControl, offline: Boolean) {
    val effnetState by control.state.collectAsState()
    val vadState by control.vadState.collectAsState()
    var dialogPack by remember { mutableStateOf<NeuralModelPack?>(null) }
    var deletingPack by remember { mutableStateOf<NeuralModelPack?>(null) }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Neural audio analysis", style = MaterialTheme.typography.titleMedium)
        Text(
            "Optional local ONNX models for mood, Smart Mix and vocal-aware Automix transitions. YouTube Music shelves stay unchanged.",
            style = MaterialTheme.typography.bodyMedium,
        )

        ModelPackCard(
            name = "Discogs-EffNet + Mood/Theme",
            summary = if (effnetState.installed) "${effnetState.count} tracks analyzed" else "20.8 MB · ${NeuralModelPack.ESSENTIA_DISCOGS_EFFNET.license}",
            state = effnetState,
            onToggle = control::enable,
            onView = { dialogPack = NeuralModelPack.ESSENTIA_DISCOGS_EFFNET },
            onDelete = { deletingPack = NeuralModelPack.ESSENTIA_DISCOGS_EFFNET },
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        ModelPackCard(
            name = "FireRedVAD AED (vocals)",
            summary = if (vadState.installed) "Detects speech & singing for Automix cues & ducking" else "2.35 MB · ${NeuralModelPack.FIRERED_VAD.license}",
            state = vadState,
            onToggle = control::enableVad,
            onView = { dialogPack = NeuralModelPack.FIRERED_VAD },
            onDelete = { deletingPack = NeuralModelPack.FIRERED_VAD },
        )
    }

    val activePack = deletingPack ?: dialogPack
    if (activePack != null) {
        val isDelete = deletingPack != null
        val isVad = activePack.id == NeuralModelPack.FIRERED_VAD.id
        val activeState = if (isVad) vadState else effnetState
        AlertDialog(
            onDismissRequest = { dialogPack = null; deletingPack = null },
            title = { Text(if (isDelete) "Delete ${activePack.title}?" else activePack.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isDelete) {
                        Text("Removes the downloaded weights. Music and standard audio analysis are kept.")
                    } else {
                        Text("${activePack.version}\n${activePack.totalBytes} bytes\n${activePack.license}\n${activePack.licenseNote}\n${activePack.licenseUrl}")
                        if (offline) Text("Turn off Offline Only to download. Installed models work offline.")
                        activePack.files.forEach { Text("${it.url}\nSHA-256: ${it.sha256}", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            confirmButton = {
                TextButton(shape = KasaneButtonShape, 
                    onClick = {
                        if (isDelete) {
                            if (isVad) control.deleteVad() else control.delete()
                        } else {
                            if (isVad) control.downloadVad() else control.download()
                        }
                        dialogPack = null
                        deletingPack = null
                    },
                    enabled = !activeState.busy && (isDelete || !offline),
                ) {
                    Text(if (isDelete) "Delete" else "Download")
                }
            },
            dismissButton = {
                TextButton(onClick = { dialogPack = null; deletingPack = null }, shape = KasaneButtonShape) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ModelPackCard(
    name: String,
    summary: String,
    state: PackState,
    onToggle: (Boolean) -> Unit,
    onView: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.installed) {
            KasaneSettingsSwitch(name, summary, state.enabled, !state.busy, onToggle)
            TextButton(onClick = onDelete, shape = KasaneButtonShape, enabled = !state.busy) { Text("Delete pack") }
        } else {
            Text("$name · $summary", style = MaterialTheme.typography.labelLarge)
            Button(onClick = onView, shape = KasaneButtonShape, enabled = !state.busy) { Text("View pack") }
        }
        if (state.busy) {
            val progress = state.progress
            if (progress == null) KasaneWavyProgressIndicator() else KasaneWavyProgressIndicator(progress = { progress })
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}
