package cord.kasane.ui.screens

import cord.kasane.ui.components.KasaneButtonShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cord.kasane.music.scrobble.ScrobbleConfig
import cord.kasane.music.scrobble.ScrobbleService
import kotlinx.coroutines.launch

/**
 * Scrobbling settings shared by Android and desktop: the service pick plus each provider's
 * credential flow (Last.fm sign-in → session key, ListenBrainz token check). Secrets go straight
 * to the platform settings store through the callbacks — the UI never logs or retains them past
 * the field state.
 */
@Composable
fun ScrobblingSection(
    config: ScrobbleConfig,
    /** Queued scrobbles waiting for the network — shown so offline counts are explainable. */
    pendingCount: Int,
    onSelectService: (ScrobbleService) -> Unit,
    /** username+password → session key. Returns an error message, or null on success. */
    onLastfmSignIn: suspend (apiKey: String, apiSecret: String, username: String, password: String) -> String?,
    /** Persists a validated token. Returns an error message, or null on success. */
    onSaveListenBrainzToken: suspend (token: String) -> String?,
    /** Persists the custom endpoint triple (url, type, token); empty url keeps the server off. */
    onSaveCustom: (url: String, type: String, token: String) -> Unit = { _, _, _ -> },
    onDisconnect: () -> Unit,
    /** Pause/resume reporting without dropping the connection. */
    onToggleEnabled: (Boolean) -> Unit = {},
    /** Live API probe of the saved session; returns a user-readable verdict. */
    onTestConnection: (suspend () -> String)? = null,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ScrobbleService.entries.forEachIndexed { i, service ->
                SegmentedButton(
                    selected = config.service == service,
                    onClick = { onSelectService(service) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = ScrobbleService.entries.size),
                ) {
                    Text(when (service) {
                        ScrobbleService.OFF -> "Off"
                        ScrobbleService.LASTFM -> "Last.fm"
                        ScrobbleService.LISTENBRAINZ -> "ListenBrainz"
                        ScrobbleService.CUSTOM -> "Custom"
                    }, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        when (config.service) {
            ScrobbleService.OFF -> Text("Plays are not reported anywhere.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ScrobbleService.LASTFM -> if (config.lastfmReady) {
                ConnectedActions(config, onToggleEnabled, onTestConnection, onDisconnect,
                    serviceName = "Last.fm", scope, busy, { busy = it })
            } else {
                var apiKey by remember { mutableStateOf(config.lastfmApiKey) }
                var apiSecret by remember { mutableStateOf(config.lastfmApiSecret) }
                var username by remember { mutableStateOf("") }
                var password by remember { mutableStateOf("") }
                Text("Enter your own Last.fm API account (last.fm/api/account/create) and sign in.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(apiKey, { apiKey = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("API key") })
                OutlinedTextField(apiSecret, { apiSecret = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("API secret") }, visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Username") })
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
                Button(shape = KasaneButtonShape, enabled = !busy && apiKey.isNotBlank() && apiSecret.isNotBlank()
                        && username.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        scope.launch {
                            busy = true; error = null
                            error = onLastfmSignIn(apiKey.trim(), apiSecret.trim(), username.trim(), password)
                            busy = false
                        }
                    }) { Text(if (busy) "Signing in…" else "Sign in") }
            }
            ScrobbleService.LISTENBRAINZ -> if (config.listenBrainzReady) {
                ConnectedActions(config, onToggleEnabled, onTestConnection, onDisconnect,
                    serviceName = "ListenBrainz", scope, busy, { busy = it })
            } else {
                var token by remember { mutableStateOf("") }
                Text("Paste the user token from listenbrainz.org/profile.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("User token") }, visualTransformation = PasswordVisualTransformation())
                Button(shape = KasaneButtonShape, enabled = !busy && token.isNotBlank(), onClick = {
                    scope.launch {
                        busy = true; error = null
                        error = onSaveListenBrainzToken(token.trim())
                        busy = false
                    }
                }) { Text(if (busy) "Checking…" else "Check & save") }
            }
            ScrobbleService.CUSTOM -> {
                var url by remember { mutableStateOf(config.customUrl) }
                var type by remember { mutableStateOf(config.customType) }
                var token by remember { mutableStateOf(config.customToken) }
                Text("Self-hosted server: ListenBrainz-compatible covers Maloja and other LB-API servers; Last.fm-compatible uses your Last.fm credentials above against the custom host; webhook POSTs a simple JSON document per event.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Server URL (https://host or https://host/apis/listenbrainz)") })
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("listenbrainz" to "ListenBrainz API", "lastfm" to "Last.fm API", "webhook" to "Webhook").forEachIndexed { i, (key, label) ->
                        SegmentedButton(selected = type == key, onClick = { type = key },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = 3)) {
                            Text(label, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(if (type == "webhook") "Bearer token (optional)" else "API token / key") },
                    visualTransformation = PasswordVisualTransformation())
                Button(shape = KasaneButtonShape, enabled = url.isNotBlank(), onClick = { onSaveCustom(url.trim(), type, token.trim()) }) { Text("Save") }
                if (config.customReady) Text("Custom endpoint saved — scrobbles go out after half the track or 4 minutes.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (pendingCount > 0) Text("$pendingCount scrobbles queued — will send when the network is back.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}


/** The honest state of a live connection: pause switch, real probe, disconnect. */
@Composable
private fun ConnectedActions(
    config: ScrobbleConfig,
    onToggleEnabled: (Boolean) -> Unit,
    onTestConnection: (suspend () -> String)?,
    onDisconnect: () -> Unit,
    serviceName: String,
    scope: kotlinx.coroutines.CoroutineScope,
    busy: Boolean,
    setBusy: (Boolean) -> Unit,
) {
    var testResult by remember { mutableStateOf<String?>(null) }
    Text(
        if (config.enabled) "Connected to $serviceName — scrobbles go out after half the track or 4 minutes."
        else "Connected to $serviceName — scrobbling is paused.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        cord.kasane.ui.components.KasaneSwitch(
            checked = config.enabled,
            onCheckedChange = { onToggleEnabled(it) },
        )
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(12.dp))
        Text(if (config.enabled) "Scrobbling on" else "Scrobbling off",
            style = MaterialTheme.typography.bodyMedium)
    }
    androidx.compose.foundation.layout.Row {
        if (onTestConnection != null) {
            TextButton(shape = KasaneButtonShape, enabled = !busy, onClick = {
                scope.launch {
                    setBusy(true); testResult = null
                    testResult = runCatching { onTestConnection() }.getOrElse { "Test failed to run." }
                    setBusy(false)
                }
            }) { Text(if (busy) "Testing…" else "Test connection") }
        }
        TextButton(shape = KasaneButtonShape, onClick = onDisconnect) { Text("Disconnect") }
    }
    testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}
