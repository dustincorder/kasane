package cord.kasane.music.ui.components

import cord.kasane.music.io.readBounded
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import cord.kasane.music.audio.*
import cord.kasane.music.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun EqualizerSettingsSection(settings: AppSettings) {
    val current by settings.equalizer.collectAsState()
    val presets by settings.equalizerPresets.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var pendingExport by rememberSaveable { mutableStateOf("") }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBounded(EqualizerPresets.MAX_BYTES) }
                    ?: error("Could not open file.")
                require(bytes.size <= EqualizerPresets.MAX_BYTES) { "Preset file is too large." }
                EqualizerPresets.decode(bytes.toString(Charsets.UTF_8))
            } }
            result.onSuccess { imported ->
                runCatching { settings.setEqualizerPresets(EqualizerPresets.merge(settings.equalizerPresets.value, imported)) }
                    .onSuccess { message = "Presets imported." }.onFailure { message = it.message ?: "Could not import presets." }
            }.onFailure { message = "Could not import. Choose a Kasane equalizer JSON file." }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(pendingExport.toByteArray()) }
                    ?: error("Could not write file.")
            } }
            message = if (result.isSuccess) "Presets exported." else "Could not save presets. Choose another location."
        }
    }
    cord.kasane.ui.screens.EqualizerSection(current, settings::setEqualizer, presets,
        settings::setEqualizerPresets,
        onImport = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
        onExport = {
            val export = if (presets.isEmpty()) listOf(SavedEqualizerPreset("Current sound", current)) else presets
            pendingExport = EqualizerPresets.encode(export)
            exporter.launch("kasane-equalizer.json")
        }, message = message)
}
