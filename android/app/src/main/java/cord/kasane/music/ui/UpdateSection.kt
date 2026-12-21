package cord.kasane.music.ui

import cord.kasane.studio.compat.Text

import cord.kasane.studio.components.StudioText

import cord.kasane.studio.theme.Studio

import cord.kasane.ui.components.KasaneButtonShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import cord.kasane.studio.compat.AlertDialog
import cord.kasane.studio.compat.LinearProgressIndicator
import cord.kasane.studio.compat.ListItem
import cord.kasane.studio.compat.ListItemDefaults
import cord.kasane.studio.compat.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cord.kasane.music.update.AndroidUpdates

/**
 * OTA surface inside Settings → About: version/channel, a manual check row and the
 * update card (changelog, download progress, install). Functional-minimum
 * implementation in existing components — visual polish is @designer's.
 */
@Composable
fun UpdateSection(updates: AndroidUpdates) {
    val state by updates.state.collectAsState()
    Column {
        ListItem(
            headlineContent = { Text("Version", style = Studio.type.title) },
            supportingContent = {
                val buildBadge = if (cord.kasane.music.BuildConfig.NIGHTLY_BUILD_NUMBER > 0)
                    " #${cord.kasane.music.BuildConfig.NIGHTLY_BUILD_NUMBER}" else ""
                StudioText(
                    "${cord.kasane.music.BuildConfig.VERSION_NAME}$buildBadge · ${cord.kasane.music.BuildConfig.UPDATE_CHANNEL} · Android",
                    style = Studio.type.small.copy(color = Studio.colors.inkSecondary))
            },
            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        ListItem(
            headlineContent = { Text("Check for updates", style = Studio.type.title) },
            supportingContent = { StudioText(when (val s = state) {
                AndroidUpdates.State.Idle -> "GitHub releases"
                AndroidUpdates.State.Checking -> "Checking…"
                AndroidUpdates.State.UpToDate -> "Up to date"
                is AndroidUpdates.State.Failed -> s.reason
                is AndroidUpdates.State.Available -> "Update available: ${s.release.name}"
                is AndroidUpdates.State.Downloading ->
                    if (s.totalBytes > 0) "Downloading… ${(s.doneBytes * 100 / s.totalBytes).toInt()}%" else "Downloading…"
                is AndroidUpdates.State.ReadyToInstall -> "Ready to install: ${s.release.name}"
            }, style = Studio.type.small.copy(color = Studio.colors.inkSecondary)) },
            trailingContent = {
                when (val s = state) {
                    is AndroidUpdates.State.Downloading ->
                        LinearProgressIndicator(
                            progress = { if (s.totalBytes > 0) s.doneBytes.toFloat() / s.totalBytes else 0f },
                            modifier = Modifier.padding(start = 12.dp))
                    is AndroidUpdates.State.ReadyToInstall ->
                        TextButton(shape = KasaneButtonShape, onClick = { updates.installNow() }) { Text("Install") }
                    else -> TextButton(shape = KasaneButtonShape, 
                        onClick = { if (state is AndroidUpdates.State.Failed) updates.dismiss() else updates.checkNow() },
                        enabled = state !is AndroidUpdates.State.Checking) {
                        Text(if (state is AndroidUpdates.State.Failed) "Dismiss" else "Check") }
                }
            },
            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
            modifier = Modifier.fillMaxWidth())
    }

    val available = state as? AndroidUpdates.State.Available
    if (available != null) AlertDialog(
        onDismissRequest = { updates.dismiss() },
        title = { Text(available.release.name) },
        text = {
            val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
            val notes = remember(available.release.changelog) { cord.kasane.music.ota.ReleaseNotes.parse(available.release.changelog) }
            Column {
                if (notes.isNotEmpty()) Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                    cord.kasane.ui.components.ReleaseNotesView(notes, onOpenUrl = { runCatching { uriHandler.openUri(it) } })
                }
                if (available.asset == null)
                    StudioText("No Android package attached to this release.",
                        style = Studio.type.small.copy(color = Studio.colors.inkSecondary))
                TextButton(shape = KasaneButtonShape, onClick = { runCatching { uriHandler.openUri(available.release.htmlUrl) } }) { Text("View on GitHub") }
            }
        },
        confirmButton = {
            TextButton(shape = KasaneButtonShape, onClick = { updates.download(available.release, available.asset) },
                enabled = available.asset != null) { Text("Download") }
        },
        dismissButton = { TextButton(shape = KasaneButtonShape, onClick = { updates.dismiss() }) { Text("Later") } })
}
