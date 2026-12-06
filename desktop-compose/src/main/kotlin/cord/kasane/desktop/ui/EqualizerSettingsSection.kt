package cord.kasane.desktop.ui

import cord.kasane.music.io.readBounded
import androidx.compose.runtime.*
import cord.kasane.desktop.DesktopSettings
import cord.kasane.music.audio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.io.File

@Composable
fun EqualizerSettingsSection(settings: DesktopSettings) {
    val prefs by settings.prefs.collectAsState()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    suspend fun choose(save: Boolean): File? = withContext(Dispatchers.Swing) {
        val dialog = FileDialog(null as java.awt.Frame?, if (save) "Export equalizer presets" else "Import equalizer presets",
            if (save) FileDialog.SAVE else FileDialog.LOAD)
        try {
            if (save) dialog.file = "kasane-equalizer.json"
            dialog.isVisible = true
            dialog.file?.let { File(dialog.directory, it) }
        } finally { dialog.dispose() }
    }
    cord.kasane.ui.screens.EqualizerSection(prefs.equalizer, { eq -> settings.update { it.copy(equalizer = eq) } },
        prefs.equalizerPresets, { values -> settings.update { it.copy(equalizerPresets = values) } },
        onImport = { if (!busy) scope.launch {
            busy = true
            try {
                val file = choose(false) ?: return@launch
                val imported = withContext(Dispatchers.IO) {
                    val bytes = file.inputStream().use { it.readBounded(EqualizerPresets.MAX_BYTES) }
                    require(bytes.size <= EqualizerPresets.MAX_BYTES)
                    EqualizerPresets.decode(bytes.toString(Charsets.UTF_8))
                }
                settings.update { it.copy(equalizerPresets = EqualizerPresets.merge(it.equalizerPresets, imported)) }
                message = "Presets imported."
            } catch (_: Exception) { message = "Could not import. Choose a Kasane equalizer JSON file." }
            finally { busy = false }
        } },
        onExport = { if (!busy) scope.launch {
            busy = true
            try {
                val snapshot = settings.prefs.value
                val text = EqualizerPresets.encode(snapshot.equalizerPresets.ifEmpty {
                    listOf(SavedEqualizerPreset("Current sound", snapshot.equalizer)) })
                val file = choose(true) ?: return@launch
                withContext(Dispatchers.IO) { file.writeText(text) }
                message = "Presets exported."
            } catch (_: Exception) { message = "Could not save presets. Choose another location." }
            finally { busy = false }
        } }, message = message)
}
