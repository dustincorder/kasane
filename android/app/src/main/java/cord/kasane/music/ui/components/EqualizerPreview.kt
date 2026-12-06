package cord.kasane.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cord.kasane.music.audio.EqualizerSettings
import cord.kasane.music.audio.EqualizerPreset
import cord.kasane.music.ui.theme.KasaneTheme
import cord.kasane.ui.screens.EqualizerSection

@Preview(widthDp = 360, heightDp = 780, showBackground = true)
@Composable
fun EqualizerPreview() {
    KasaneTheme(dynamicColor = false) {
        var settings by remember { mutableStateOf(EqualizerSettings(true, EqualizerPreset.BASS.gains)) }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text("Sound", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            var presets by remember { mutableStateOf(listOf(cord.kasane.music.audio.SavedEqualizerPreset("Headphones", settings))) }
            EqualizerSection(settings, { settings = it }, presets, { presets = it }, onImport = {}, onExport = {})
        }
    }
}
