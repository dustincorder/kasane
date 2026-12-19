package cord.kasane.ui.screens

import cord.kasane.ui.components.KasaneButtonShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import cord.kasane.music.audio.SavedEqualizerPreset
import cord.kasane.music.audio.EqualizerPresets
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cord.kasane.music.audio.EqualizerPreset
import cord.kasane.music.audio.EqualizerSettings
import cord.kasane.ui.components.KasaneChoiceChip
import cord.kasane.ui.components.KasaneSettingsSwitch
import cord.kasane.ui.components.KasaneSlider
import kotlin.math.roundToInt

/** Same control and labels on phone/tablet/Desktop; rows stay usable at large text sizes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerSection(
    settings: EqualizerSettings,
    onChange: (EqualizerSettings) -> Unit,
    presets: List<SavedEqualizerPreset> = emptyList(),
    onPresetsChange: ((List<SavedEqualizerPreset>) -> Unit)? = null,
    onImport: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    message: String? = null,
) {
    var saveDialog by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<SavedEqualizerPreset?>(null) }
    if (saveDialog) AlertDialog(onDismissRequest = { saveDialog = false }, title = { Text("Save preset") },
        text = { Column {
            OutlinedTextField(value = name, onValueChange = { name = it.take(60); error = null }, label = { Text("Name") }, singleLine = true)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(shape = KasaneButtonShape, onClick = {
            runCatching {
                require(presets.none { it.name.equals(name.trim(), true) }) { "This name is already in use." }
                val next = EqualizerPresets.validate(presets + SavedEqualizerPreset(name, settings.sanitized()))
                onPresetsChange?.invoke(next)
            }.onSuccess { saveDialog = false }.onFailure { error = it.message }
        }) { Text("Save") } }, dismissButton = { TextButton(shape = KasaneButtonShape, onClick = { saveDialog = false }) { Text("Cancel") } })
    remove?.let { p -> AlertDialog(onDismissRequest = { remove = null }, title = { Text("Delete ${p.name}?") },
        text = { Text("The current sound will stay unchanged.") },
        confirmButton = { TextButton(shape = KasaneButtonShape, onClick = { onPresetsChange?.invoke(presets - p); remove = null }) { Text("Delete") } },
        dismissButton = { TextButton(shape = KasaneButtonShape, onClick = { remove = null }) { Text("Cancel") } }) }

    val s = settings.sanitized()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KasaneSettingsSwitch("Equalizer", "Shape the sound on this device. Applies to both tracks while mixing.", s.enabled) {
            onChange(s.copy(enabled = it))
        }
        if (s.enabled) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EqualizerPreset.entries.forEach { preset ->
                    KasaneChoiceChip(label = preset.label, selected = s.bandsDb == preset.gains, onClick = {
                        onChange(s.copy(bandsDb = preset.gains))
                    })
                }
            }
            if (presets.isNotEmpty()) {
                Text("Your presets", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                presets.forEach { preset ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(shape = KasaneButtonShape, onClick = { onChange(preset.settings.copy(enabled = true)) }, modifier = Modifier.weight(1f)) { Text(preset.name) }
                        if (onPresetsChange != null) TextButton(shape = KasaneButtonShape, onClick = { remove = preset }) { Text("Delete") }
                    }
                }
            }
            EqualizerSettings.frequencies.forEachIndexed { index, frequency ->
                val label = when (frequency) { 14000 -> "14 kHz"; 3600 -> "3.6 kHz"; else -> "$frequency Hz" }
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text("${s.bandsDb[index].roundToInt()} dB", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    KasaneSlider(value = s.bandsDb[index], onValueChange = { value ->
                        onChange(s.copy(bandsDb = s.bandsDb.mapIndexed { i, old -> if (i == index) value else old }))
                    }, valueRange = -12f..12f, steps = 23,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$label gain" })
                }
            }
            Text("Headroom is adjusted automatically when bands are boosted.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(shape = KasaneButtonShape, onClick = { onChange(EqualizerSettings(enabled = true)) }) { Text("Reset") }
                if (onPresetsChange != null) TextButton(shape = KasaneButtonShape, onClick = { name = ""; error = null; saveDialog = true }) { Text("Save preset") }
                if (onExport != null) TextButton(shape = KasaneButtonShape, onClick = onExport) { Text("Export") }
            }
        }
        if (onImport != null) TextButton(shape = KasaneButtonShape, onClick = onImport) { Text("Import presets") }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
