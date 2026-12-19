package cord.kasane.ui.screens

import cord.kasane.ui.components.KasaneButtonShape
import androidx.compose.foundation.background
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cord.kasane.music.network.ProxyConfig
import cord.kasane.music.network.ProxyMode
import cord.kasane.music.network.ProxyScope
import cord.kasane.music.network.SingBoxBuildResult
import cord.kasane.music.network.SingBoxConfigBuilder
import cord.kasane.music.network.SingBoxControl
import cord.kasane.music.network.SingBoxState
import cord.kasane.ui.theme.kasaneBorder
import kotlinx.coroutines.launch

/**
 * Shared proxy configuration section for Android and Desktop. Supports Direct, HTTP, SOCKS5,
 * and built-in `sing-box` (VLESS, Hysteria2, TUIC, Trojan, Shadowsocks, VMess, AnyTLS, raw JSON),
 * one-tap local-core presets (Xray, Mihomo, sing-box, qWDTT/TURN), routing scopes, custom bypass
 * domains, and live connection probing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProxySection(
    config: ProxyConfig,
    onSave: (ProxyConfig) -> Unit,
    onTest: suspend (ProxyConfig) -> String,
    singBox: SingBoxControl? = null,
    showCustomBinaryPath: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var mode by remember(config) { mutableStateOf(config.mode) }
    var host by remember(config) { mutableStateOf(config.host) }
    var portText by remember(config) { mutableStateOf(config.port.toString()) }
    var username by remember(config) { mutableStateOf(config.username) }
    var password by remember(config) { mutableStateOf(config.password) }
    var proxyScope by remember(config) { mutableStateOf(config.scope) }
    var bypassHosts by remember(config) { mutableStateOf(config.bypassHosts) }
    var singBoxProfile by remember(config) { mutableStateOf(config.singBoxProfile) }
    var singBoxPortText by remember(config) { mutableStateOf(config.singBoxLocalPort.toString()) }
    var singBoxBinary by remember(config) { mutableStateOf(config.singBoxCustomBinary) }
    var uriPaste by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    val sbState by (singBox?.state?.collectAsState() ?: remember {
        mutableStateOf(SingBoxState(supported = false))
    })

    LaunchedEffect(config) {
        mode = config.mode
        host = config.host
        portText = config.port.toString()
        username = config.username
        password = config.password
        proxyScope = config.scope
        bypassHosts = config.bypassHosts
        singBoxProfile = config.singBoxProfile
        singBoxPortText = config.singBoxLocalPort.toString()
        singBoxBinary = config.singBoxCustomBinary
    }

    fun draftConfig(): ProxyConfig = ProxyConfig(
        mode = mode,
        host = host,
        port = portText.toIntOrNull() ?: config.port,
        username = username,
        password = password,
        scope = proxyScope,
        bypassHosts = bypassHosts,
        singBoxProfile = singBoxProfile,
        singBoxLocalPort = singBoxPortText.toIntOrNull() ?: config.singBoxLocalPort,
        singBoxCustomBinary = singBoxBinary,
    ).sanitized()

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Route Kasane traffic through HTTP, SOCKS5 (e.g. Xray, Mihomo, qWDTT) or built-in sing-box (VLESS, Hysteria2, TUIC, custom JSON).",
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
                            ProxyMode.SING_BOX -> "sing-box"
                        }
                    )
                }
            }
        }

        if (mode == ProxyMode.HTTP || mode == ProxyMode.SOCKS5) {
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
                FilterChip(
                    selected = mode == ProxyMode.SOCKS5 && host == "127.0.0.1" && portText == "1080",
                    onClick = {
                        mode = ProxyMode.SOCKS5
                        host = "127.0.0.1"
                        portText = "1080"
                        status = null
                    },
                    label = { Text("qWDTT / TURN (1080)") },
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
        } else if (mode == ProxyMode.SING_BOX) {
            val shape = MaterialTheme.shapes.medium
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .kasaneBorder(shape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val headline = when {
                    sbState.busy && sbState.progress != null -> "Downloading sing-box v${sbState.version ?: ""}..."
                    sbState.busy -> "Starting sing-box..."
                    sbState.running -> "Running on 127.0.0.1:${sbState.activePort ?: singBoxPortText}"
                    sbState.installed -> "Core installed${sbState.version?.let { " (v$it)" } ?: ""}"
                    sbState.supported -> "Core not installed (v${sbState.version ?: "1.14.9"})"
                    else -> "Core unavailable on this build"
                }
                Text(headline, style = MaterialTheme.typography.titleSmall)

                sbState.outboundSummary?.let { summary ->
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                sbState.error?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                sbState.unsupportedReason?.takeIf { !sbState.installed && !sbState.supported }?.let { reason ->
                    Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (sbState.busy && sbState.progress != null) {
                    LinearProgressIndicator(
                        progress = { (sbState.progress ?: 0f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (singBox != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!sbState.installed && sbState.supported && !sbState.bundled) {
                            Button(shape = KasaneButtonShape, enabled = !sbState.busy, onClick = singBox::install) {
                                Text("Download sing-box (v${sbState.version ?: "1.14.9"})")
                            }
                        }
                        if (sbState.running) {
                            OutlinedButton(shape = KasaneButtonShape, enabled = !sbState.busy, onClick = singBox::restart) {
                                Text("Restart")
                            }
                            OutlinedButton(shape = KasaneButtonShape, enabled = !sbState.busy, onClick = singBox::stop) {
                                Text("Stop")
                            }
                        }
                        if (sbState.installed && !sbState.bundled) {
                            OutlinedButton(shape = KasaneButtonShape, enabled = !sbState.busy, onClick = singBox::removeCore) {
                                Text("Remove core")
                            }
                        }
                    }
                }
            }

            val preview = remember(singBoxProfile, singBoxPortText, proxyScope, bypassHosts) {
                if (singBoxProfile.isBlank()) null
                else SingBoxConfigBuilder.buildConfig(
                    profile = singBoxProfile,
                    localPort = singBoxPortText.toIntOrNull() ?: 20808,
                    scope = proxyScope,
                    bypassHosts = bypassHosts,
                )
            }

            OutlinedTextField(
                value = singBoxProfile,
                onValueChange = { singBoxProfile = it; status = null },
                label = { Text("Share URI or sing-box JSON") },
                placeholder = { Text("vless://... | hy2://... | tuic://... | trojan://... | ss://... | anytls://... | { ... }") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                minLines = 3,
                maxLines = 6,
                supportingText = {
                    when (preview) {
                        is SingBoxBuildResult.Success -> Text(preview.outboundSummary)
                        is SingBoxBuildResult.Error -> Text(preview.message, color = MaterialTheme.colorScheme.error)
                        null -> Text("Supports VLESS (Reality/WS/gRPC), Hysteria2, TUIC, Trojan, Shadowsocks, VMess, AnyTLS, or JSON.")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = singBoxPortText,
                    onValueChange = { singBoxPortText = it.filter(Char::isDigit).take(5); status = null },
                    label = { Text("Local SOCKS5 port") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                if (showCustomBinaryPath) {
                    OutlinedTextField(
                        value = singBoxBinary,
                        onValueChange = { singBoxBinary = it; status = null },
                        label = { Text("Custom binary path (optional)") },
                        placeholder = { Text("/usr/bin/sing-box") },
                        singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                }
            }
        }

        if (mode != ProxyMode.DIRECT) {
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
                Button(shape = KasaneButtonShape, 
                    onClick = {
                        val cfg = draftConfig()
                        if (!cfg.isActive) {
                            status = if (cfg.mode == ProxyMode.SING_BOX) {
                                "Paste a valid sing-box share URI or JSON config."
                            } else {
                                "Enter a valid host and port (1–65535)."
                            }
                        } else {
                            onSave(cfg)
                            status = if (cfg.mode == ProxyMode.SING_BOX) {
                                "sing-box profile saved; starting core on 127.0.0.1:${cfg.singBoxLocalPort}..."
                            } else {
                                "Proxy saved (${cfg.mode.key}://${cfg.host}:${cfg.port})."
                            }
                        }
                    },
                ) {
                    Text(if (mode == ProxyMode.SING_BOX) "Save & start" else "Save proxy")
                }
                OutlinedButton(shape = KasaneButtonShape, 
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
            OutlinedButton(shape = KasaneButtonShape, 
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
