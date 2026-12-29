package cord.kasane.ui.components

import cord.kasane.studio.components.StudioDialog
import cord.kasane.studio.components.StudioDialogAction

import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.components.StudioText

import cord.kasane.studio.theme.Studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val setoState by control.setoState.collectAsState()
    var dialogPack by remember { mutableStateOf<NeuralModelPack?>(null) }
    var deletingPack by remember { mutableStateOf<NeuralModelPack?>(null) }

    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StudioText("Neural audio analysis", style = Studio.type.title, modifier = Modifier.padding(horizontal = 16.dp))
        StudioText(
            "Optional local ONNX models for mood, Smart Mix and vocal-aware Automix transitions. YouTube Music shelves stay unchanged.",
            style = Studio.type.body,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        ModelPackCard(
            name = "Discogs-EffNet + Mood/Theme",
            summary = if (effnetState.installed) "${effnetState.count} tracks analyzed" else "20.8 MB · ${NeuralModelPack.ESSENTIA_DISCOGS_EFFNET.license}",
            state = effnetState,
            onToggle = control::enable,
            onView = { dialogPack = NeuralModelPack.ESSENTIA_DISCOGS_EFFNET },
            onDelete = { deletingPack = NeuralModelPack.ESSENTIA_DISCOGS_EFFNET },
        )

        StudioDivider(Modifier.padding(horizontal = 16.dp))

        ModelPackCard(
            name = "FireRedVAD AED (vocals)",
            summary = if (vadState.installed) "Detects speech & singing for Automix cues & ducking" else "2.35 MB · ${NeuralModelPack.FIRERED_VAD.license}",
            state = vadState,
            onToggle = control::enableVad,
            onView = { dialogPack = NeuralModelPack.FIRERED_VAD },
            onDelete = { deletingPack = NeuralModelPack.FIRERED_VAD },
        )

        StudioDivider(Modifier.padding(horizontal = 16.dp))

        ModelPackCard(
            name = "Seto-Audio (Mood + Smart Mix)",
            summary = if (setoState.installed) "${setoState.count} tracks analyzed" else "4.74 MB · ${NeuralModelPack.SETO_AUDIO.license}",
            state = setoState,
            onToggle = control::enableSeto,
            onView = { dialogPack = NeuralModelPack.SETO_AUDIO },
            onDelete = { deletingPack = NeuralModelPack.SETO_AUDIO },
        )
    }

    val activePack = deletingPack ?: dialogPack
    if (activePack != null) {
        val isDelete = deletingPack != null
        val isVad = activePack.id == NeuralModelPack.FIRERED_VAD.id
        val isSeto = activePack.id == NeuralModelPack.SETO_AUDIO.id
        val activeState = when {
            isVad -> vadState
            isSeto -> setoState
            else -> effnetState
        }
        StudioDialog(title = if (isDelete) "Delete ${activePack.title}?" else activePack.title, onDismiss = { dialogPack = null; deletingPack = null }, confirm = StudioDialogAction(if (isDelete) "Delete" else "Download", {
                        if (isDelete) {
                            when {
                                isVad -> control.deleteVad()
                                isSeto -> control.deleteSeto()
                                else -> control.delete()
                            }
                        } else {
                            when {
                                isVad -> control.downloadVad()
                                isSeto -> control.downloadSeto()
                                else -> control.download()
                            }
                        }
                        dialogPack = null
                        deletingPack = null
                    }, StudioButtonKind.Quiet, !activeState.busy && (isDelete || !offline)), dismiss = StudioDialogAction("Cancel", { dialogPack = null; deletingPack = null }, StudioButtonKind.Quiet)) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isDelete) {
                        StudioText("Removes the downloaded weights. Music and standard audio analysis are kept.")
                    } else {
                        StudioText("${activePack.version}\n${activePack.totalBytes} bytes\n${activePack.license}\n${activePack.licenseNote}\n${activePack.licenseUrl}")
                        if (offline) StudioText("Turn off Offline Only to download. Installed models work offline.")
                        activePack.files.forEach { StudioText("${it.url}\nSHA-256: ${it.sha256}", style = Studio.type.small) }
                    }
                }
            }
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
            StudioButton("Delete pack", onDelete, modifier = Modifier.padding(horizontal = 16.dp), kind = StudioButtonKind.Quiet, enabled = !state.busy)
        } else {
            StudioText("$name · $summary", style = Studio.type.label, modifier = Modifier.padding(horizontal = 16.dp))
            StudioButton("View pack", onView, modifier = Modifier.padding(horizontal = 16.dp), kind = StudioButtonKind.Paper, enabled = !state.busy)
        }
        if (state.busy) {
            val progress = state.progress
            if (progress == null) KasaneWavyProgressIndicator(Modifier.padding(horizontal = 16.dp)) else KasaneWavyProgressIndicator(progress = { progress }, modifier = Modifier.padding(horizontal = 16.dp))
        }
        state.error?.let { StudioText(it, color = Studio.colors.error, style = Studio.type.small, modifier = Modifier.padding(horizontal = 16.dp)) }
    }
}
