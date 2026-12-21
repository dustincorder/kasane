package cord.kasane.ui.components

import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.compat.Icon

import cord.kasane.studio.compat.Text

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import cord.kasane.studio.compat.AlertDialog
import cord.kasane.studio.compat.Button
import cord.kasane.studio.compat.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cord.kasane.music.connect.ConnectDeviceView
import cord.kasane.music.connect.ConnectPairingPrompt
import cord.kasane.music.connect.DeviceState

/** The icon is chosen by what the device announces about itself; an unknown device never looks like a desktop. */
fun deviceIcon(platform: String?): ImageVector = when (platform) {
    "android" -> KasaneIcons.Smartphone
    "tablet" -> KasaneIcons.Tablet
    "linux", "windows", "macos" -> KasaneIcons.Computer
    else -> KasaneIcons.Devices
}

fun deviceStateLabel(device: ConnectDeviceView): String = when (device.state) {
    DeviceState.AVAILABLE -> "Available to pair"
    DeviceState.PAIRING -> "Pairing…"
    DeviceState.PAIRED -> "Paired · available"
    DeviceState.CONNECTED -> "Connected"
    DeviceState.PLAYING -> "Playing"
    DeviceState.PAUSED -> "Connected · not playing"
    DeviceState.OFFLINE -> "Offline"
}

/**
 * Pairing, as both devices show it. The receiving device asks once ("Pair with X?", the code, Confirm/Reject);
 * the initiating device only displays the same code and waits ("Confirm on X", Cancel).
 */
@Composable
fun PairingDialog(prompt: ConnectPairingPrompt, onConfirm: () -> Unit, onReject: () -> Unit) {
    AlertDialog(
        onDismissRequest = onReject,
        icon = { Icon(KasaneIcons.Devices, null) },
        title = { Text(if (prompt.incoming) "Pair with ${prompt.peerName}?" else "Confirm on ${prompt.peerName}") },
        text = {
            Column {
                Text(if (prompt.incoming) "Check that this code matches the one on ${prompt.peerName}, then confirm."
                    else "Waiting for ${prompt.peerName}. Confirm there if this code matches.")
                Spacer(Modifier.height(12.dp))
                StudioText(prompt.code.chunked(3).joinToString(" "), style = Studio.type.h1,
                    fontWeight = FontWeight.Bold, color = Studio.colors.inkPrimary)
            }
        },
        confirmButton = { if (prompt.incoming) StudioButton("Confirm", onConfirm, kind = StudioButtonKind.Paper) },
        dismissButton = { StudioButton(if (prompt.incoming) "Reject" else "Cancel", onReject, kind = StudioButtonKind.Quiet) },
        shape = StudioShapes.round24,
    )
}

/** One device in a list: icon, name and an honest state line. [trailing] holds the actions. */
@Composable
fun DeviceRow(device: ConnectDeviceView, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        StudioIcon(deviceIcon(device.platform), Studio.colors.inkSecondary)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(device.name, style = Studio.type.body)
            StudioText(device.lastError ?: deviceStateLabel(device), style = Studio.type.small,
                color = if (device.lastError != null) Studio.colors.error else Studio.colors.inkSecondary)
        }
        trailing?.invoke()
    }
}
