package cord.kasane.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cord.kasane.music.network.ProxyConfig
import cord.kasane.music.network.ProxyMode
import cord.kasane.music.network.ProxyScope
import kotlinx.coroutines.launch

/**
 * Shared proxy configuration section for Android and Desktop. Supports Direct, HTTP and SOCKS5,
 * one-tap local-core presets (Xray/v2rayNG, Mihomo/Clash, sing-box), URI paste, routing scope
 * (`All` / `YouTube only` / `API only`), custom bypass domains, and live connection probing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProxySection(
    config: ProxyConfig,
    onSave: (ProxyConfig) -> Unit,
    onTest: suspend (ProxyConfig) -> String,
) {
    val scope = rememberCoroutineScope()
    var mode by remember(config) { mutableStateOf(config.mode) }
    var host by remember(config) { mutableStateOf(config.host) }
    var portText by remember(config) { mutableStateOf(config.port.toString()) }
    var username by remember(config) { mutableStateOf(config.username) }
    var password by remember(config) { mutableStateOf(config.password) }
    var proxyScope by remember(config) { mutableStateOf(config.scope) }
    var bypassHosts by remember(config) { mutableStateOf(config.bypassHosts) }
    var uriPaste by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    LaunchedEffect(config) {
        mode = config.mode
        host = config.host
        portText = config.port.toString()
        username = config.username
        password = config.password
        proxyScope = config.scope
        bypassHosts = config.bypassHosts
    }

    fun draftConfig(): ProxyConfig = ProxyConfig(
        mode = mode,
        host = host,
        port = portText.toIntOrNull() ?: config.port,
        username = username,
        password = password,
        scope = proxyScope,
        bypassHosts = bypassHosts,
    ).sanitized()

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Route Kasane traffic through an HTTP or SOCKS5 proxy (for example Xray, Mihomo, sing-box or a private server).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ProxyMode.entries.forEachIndexed { idx, entry ->
                SegmentedButton(
                    selected = mode == entry,
                    onClick = {
                        mode = entry
                        status = null
                        if (entry == ProxyMode.DIRECT) {
                            onSave(draftConfig().copy(mode = ProxyMode.DIRECT))
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = ProxyMode.entries.size),
                ) {
                    Text(
                        when (entry) {
                            ProxyMode.DIRECT -> "Direct"
                            ProxyMode.HTTP -> "HTTP"
                            ProxyMode.SOCKS5 -> "SOCKS5"
                        }
                    )
                }
            }
        }

        if (mode != ProxyMode.DIRECT) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mode == ProxyMode.SOCKS5 && host == "127.0.0.1" && portText == "10808",
                    onClick = {
                        mode = ProxyMode.SOCKS5
                        host = "127.0.0.1"
                        portText = "10808"
                        status = null
                    },
                    label = { Text("Xray / v2rayNG (10808)") },
                )
                FilterChip(
                    selected = mode == ProxyMode.HTTP && host == "127.0.0.1" && portText == "7890",
                    onClick = {
                        mode = ProxyMode.HTTP
                        host = "127.0.0.1"
                        portText = "7890"
                        status = null
                    },
                    label = { Text("Mihomo / Clash (7890)") },
                )
                FilterChip(
                    selected = mode == ProxyMode.SOCKS5 && host == "127.0.0.1" && portText == "2080",
                    onClick = {
                        mode = ProxyMode.SOCKS5
                        host = "127.0.0.1"
                        portText = "2080"
                        status = null
                    },
                    label = { Text("sing-box (2080)") },
                )
            }

            OutlinedTextField(
                value = uriPaste,
                onValueChange = { raw ->
                    uriPaste = raw
                    ProxyConfig.parseProxyUri(raw, proxyScope, bypassHosts)?.let { parsed ->
                        mode = parsed.mode
                        host = parsed.host
                        portText = parsed.port.toString()
                        username = parsed.username
                        password = parsed.password
                        status = "Parsed ${parsed.mode.key}://${parsed.host}:${parsed.port}."
                    }
                },
                label = { Text("Quick paste (optional)") },
                placeholder = { Text("socks5://user:pass@127.0.0.1:10808") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it; status = null },
                    label = { Text("Host") },
                    placeholder = { Text("127.0.0.1") },
                    singleLine = true,
                    modifier = Modifier.weight(2f),
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter(Char::isDigit).take(5); status = null },
                    label = { Text("Port") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it; status = null },
                    label = { Text("Username (optional)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; status = null },
                    label = { Text("Password (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            Text("Routing scope", style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ProxyScope.entries.forEachIndexed { idx, entry ->
                    SegmentedButton(
                        selected = proxyScope == entry,
                        onClick = { proxyScope = entry; status = null },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = ProxyScope.entries.size),
                    ) {
                        Text(
                            when (entry) {
                                ProxyScope.ALL -> "All"
                                ProxyScope.YOUTUBE_ONLY -> "YouTube"
                                ProxyScope.API_ONLY -> "API only"
                            }
                        )
                    }
                }
            }
            Text(
                when (proxyScope) {
                    ProxyScope.ALL -> "Proxies catalog, playback streams, artwork, lyrics and updates."
                    ProxyScope.YOUTUBE_ONLY -> "Proxies YouTube Music & googlevideo.com; keeps lyrics, MusicBrainz and GitHub direct."
                    ProxyScope.API_ONLY -> "Proxies catalog & player API only; keeps googlevideo.com audio streams direct."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = bypassHosts,
                onValueChange = { bypassHosts = it; status = null },
                label = { Text("Bypass domains (optional)") },
                placeholder = { Text("github.com, lrclib.net") },
                supportingText = { Text("localhost and local LAN addresses are always bypassed.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val cfg = draftConfig()
                        if (!cfg.isActive) {
                            status = "Enter a valid host and port (1–65535)."
                        } else {
                            onSave(cfg)
                            status = "Proxy saved (${cfg.mode.key}://${cfg.host}:${cfg.port})."
                        }
                    },
                ) {
                    Text("Save proxy")
                }
                OutlinedButton(
                    enabled = !testing,
                    onClick = {
                        val cfg = draftConfig()
                        testing = true
                        status = "Testing..."
                        scope.launch {
                            status = onTest(cfg)
                            testing = false
                        }
                    },
                ) {
                    Text(if (testing) "Testing..." else "Test connection")
                }
            }
        } else {
            OutlinedButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    status = "Testing direct connection..."
                    scope.launch {
                        status = onTest(ProxyConfig(mode = ProxyMode.DIRECT))
                        testing = false
                    }
                },
            ) {
                Text(if (testing) "Testing..." else "Test connection")
            }
        }

        status?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
