package cord.kasane.music.ui

import cord.kasane.studio.components.StudioDialog
import cord.kasane.studio.components.StudioDialogAction

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.components.StudioText

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes

import cord.kasane.ui.components.KasaneButtonShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import cord.kasane.studio.compat.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cord.kasane.music.KasaneApplication
import cord.kasane.music.offline.OfflinePolicy
import cord.kasane.music.offline.StorageUsage
import cord.kasane.music.settings.StorageLocation
import cord.kasane.music.ui.components.KasaneChoiceChip
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.theme.*
import kotlinx.coroutines.delay

@Composable
fun StorageSection(app: KasaneApplication, onManageSaved: () -> Unit) {
    val settings = app.settings
    val offlineOnly by settings.offlineOnly.collectAsState()
    val wifiOnly by settings.wifiOnlyDownloads.collectAsState()
    val cacheOn by settings.cacheEnabled.collectAsState()
    val limitMb by settings.cacheLimitMb.collectAsState()
    val location by settings.cacheLocation.collectAsState()
    val usage by app.offline.usage.collectAsState()
    val locationApplied = remember(location) { app.offline.locationApplied(location) }
    LaunchedEffect(Unit) { while (true) { app.offline.refreshUsage(); delay(2000) } }
    StorageContent(offlineOnly, wifiOnly, cacheOn, limitMb, location, locationApplied, usage,
        settings::setOfflineOnly, settings::setWifiOnlyDownloads, settings::setCacheEnabled, settings::setCacheLimitMb,
        settings::setCacheLocation, app.offline::clearTemporaryCache, onManageSaved)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StorageContent(
    offlineOnly: Boolean, wifiOnly: Boolean, cacheOn: Boolean, limitMb: Int, location: StorageLocation, locationApplied: Boolean,
    usage: StorageUsage,
    onOfflineOnly: (Boolean) -> Unit, onWifiOnly: (Boolean) -> Unit, onCacheOn: (Boolean) -> Unit, onLimit: (Int) -> Unit,
    onLocation: (StorageLocation) -> Unit, onClearTemp: () -> Unit, onManageSaved: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    SettingsSection("Storage") {
        ListItem(
            headlineContent = { Text("Saved music", style = Studio.type.title) },
            supportingContent = { Text("${plural(usage.savedCount, "song")} · ${OfflinePolicy.formatBytes(usage.savedBytes)}\nSongs you chose to keep. They stay until you remove them.") },
            trailingContent = { StudioButton("Manage", onManageSaved, kind = StudioButtonKind.Quiet) },
            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("Temporary cache", style = Studio.type.title, modifier = Modifier.weight(1f))
                StudioText("${OfflinePolicy.formatBytes(usage.tempBytes)} of ${OfflinePolicy.limitLabel(limitMb)}", style = Studio.type.small.copy(color = Studio.colors.inkSecondary))
            }
            StudioText("Audio kept automatically from songs you streamed, so they replay without data. " +
                (if (usage.replayableCount == 0) "No complete song is cached yet; partly played songs only replay once fully heard. "
                else "${plural(usage.replayableCount, "song")} can replay offline now. ") +
                "These are not in Saved music and are removed oldest-first when the cache is full.",
                style = Studio.type.small.copy(color = Studio.colors.inkSecondary))
            cord.kasane.ui.components.KasaneWavyProgressIndicator(progress = { if (usage.tempLimitBytes > 0) (usage.tempBytes.toFloat() / usage.tempLimitBytes).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth())
            Text("Maximum size", style = Studio.type.label, modifier = Modifier.padding(top = 6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OfflinePolicy.CACHE_PRESETS_MB.forEach { mb -> KasaneChoiceChip(OfflinePolicy.limitLabel(mb), limitMb == mb, { onLimit(mb) }, enabled = cacheOn) }
                val isCustom = limitMb !in OfflinePolicy.CACHE_PRESETS_MB
                KasaneChoiceChip(if (isCustom) "Custom · ${OfflinePolicy.limitLabel(limitMb)}" else "Custom…", isCustom, { custom = true }, enabled = cacheOn)
            }
            StudioButton("Clear temporary cache", { confirmClear = true }, modifier = Modifier.padding(top = 4.dp), kind = StudioButtonKind.Quiet)
        }
        SettingsSwitchRow("Cache streamed songs", "Replay recent songs without the network", cacheOn, onChange = onCacheOn)
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cache location", style = Studio.type.title)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(location == StorageLocation.INTERNAL, { onLocation(StorageLocation.INTERNAL) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Internal") }
                SegmentedButton(location == StorageLocation.EXTERNAL, { onLocation(StorageLocation.EXTERNAL) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("External app storage") }
            }
            if (!locationApplied) StudioText("Applies the next time Kasane starts.", style = Studio.type.small.copy(color = Studio.colors.inkSecondary))
        }
    }
    StudioDivider()
    SettingsSection("Offline") {
        SettingsSwitchRow("Offline Only", "Play only saved and cached music", offlineOnly, onChange = onOfflineOnly)
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Download network", style = Studio.type.title)
            StudioText(
                if (wifiOnly) "Downloads wait for Wi-Fi" else "Downloads can use mobile data and Wi-Fi",
                style = Studio.type.small.copy(color = Studio.colors.inkSecondary),
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(wifiOnly, { onWifiOnly(true) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Wi-Fi only") }
                SegmentedButton(!wifiOnly, { onWifiOnly(false) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Wi-Fi & mobile") }
            }
        }
        StudioButton(if (help) "Hide details" else "How offline music works", { help = !help }, modifier = Modifier.padding(horizontal = 12.dp), kind = StudioButtonKind.Quiet)
        AnimatedVisibility(help) {
            StudioText("Saved music is what you chose to keep. It stays until you remove it, and only tracks YouTube delivers as a plain audio file can be saved. " +
                "The temporary cache holds songs you streamed and removes the least recently played first when it is full; clearing it never touches saved music. " +
                "Saved music always lives in Kasane's private internal storage. You can also import your own audio files from Library → Local files.",
                style = Studio.type.small.copy(color = Studio.colors.inkSecondary), modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        }
    }
    if (confirmClear) StudioDialog(title = "Clear temporary cache?", onDismiss = { confirmClear = false }, confirm = StudioDialogAction("Clear", { confirmClear = false; onClearTemp() }, StudioButtonKind.Quiet), dismiss = StudioDialogAction("Keep", { confirmClear = false }, StudioButtonKind.Quiet)) { Text("Streamed songs will need the network again. Saved music is not affected.") }
    if (custom) CustomLimitDialog(limitMb, { custom = false }) { onLimit(it); custom = false }
}

@Composable
private fun CustomLimitDialog(currentMb: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var gigabytes by remember { mutableStateOf(currentMb >= 1024) }
    var text by remember { mutableStateOf(if (gigabytes) "%.1f".format(currentMb / 1024.0).removeSuffix(".0") else currentMb.toString()) }
    val parsed = OfflinePolicy.customLimitMb(text, gigabytes)
    StudioDialog(title = "Custom cache limit", onDismiss = onDismiss, confirm = StudioDialogAction("Set limit", { parsed?.let(onConfirm) }, StudioButtonKind.Quiet, parsed != null), dismiss = StudioDialogAction("Cancel", onDismiss, StudioButtonKind.Quiet)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(text, { text = it }, singleLine = true, isError = parsed == null, label = { Text("Size") },
                    supportingText = { Text(if (parsed == null) "Enter 128 MB to 64 GB" else "Limit: ${OfflinePolicy.limitLabel(parsed)}") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(!gigabytes, { gigabytes = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("MB") }
                    SegmentedButton(gigabytes, { gigabytes = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("GB") }
                }
            }
        }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 900)
@Composable
fun StoragePreview() {
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            Column {
                StorageContent(false, true, true, 2048, StorageLocation.INTERNAL, true, StorageUsage(84_000_000, 312_000_000, 2L shl 30, 21),
                    {}, {}, {}, {}, {}, {}, {})
            }
        }
    }
}
