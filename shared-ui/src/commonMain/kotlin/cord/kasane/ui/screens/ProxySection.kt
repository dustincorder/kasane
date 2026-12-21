package cord.kasane.ui.screens

import cord.kasane.studio.components.StudioSegmented

import cord.kasane.studio.components.StudioTextField

import cord.kasane.studio.components.StudioProgressBar
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.compat.Text

import cord.kasane.studio.components.StudioText

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes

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
        StudioText(
            "Route Kasane traffic through HTTP, SOCKS5 (e.g. Xray, Mihomo, qWDTT) or built-in sing-box (VLESS, Hysteria2, TUIC, custom JSON).",
            style = Studio.type.small,
            color = Studio.colors.inkSecondary,
        )

        StudioSegmented(
            ProxyMode.entries.map { entry -> when (entry) {
                ProxyMode.DIRECT -> "Direct"
                ProxyMode.HTTP -> "HTTP"
                ProxyMode.SOCKS5 -> "SOCKS5"
                ProxyMode.SING_BOX -> "sing-box"
            } },
            ProxyMode.entries.indexOf(mode),
            { idx ->
                val entry = ProxyMode.entries[idx]
                mode = entry
                status = null
                if (entry == ProxyMode.DIRECT) onSave(draftConfig().copy(mode = ProxyMode.DIRECT))
            },
            Modifier.fillMaxWidth(),
        )

        if (mode != ProxyMode.DIRECT) {
            Text("Routing scope", style = Studio.type.label)
            StudioSegmented(
                ProxyScope.entries.map { entry -> when (entry) {
                    ProxyScope.ALL -> "All"
                    ProxyScope.YOUTUBE_ONLY -> "YouTube"
                    ProxyScope.API_ONLY -> "API only"
                } },
                ProxyScope.entries.indexOf(proxyScope), { proxyScope = ProxyScope.entries[it]; status = null }, Modifier.fillMaxWidth(),
            )
            StudioText(
                when (proxyScope) {
                    ProxyScope.ALL -> "Proxies catalog, playback streams, artwork, lyrics and updates."
                    ProxyScope.YOUTUBE_ONLY -> "Proxies YouTube Music & googlevideo.com; keeps lyrics, MusicBrainz and GitHub direct."
                    ProxyScope.API_ONLY -> "Proxies catalog & player API only; keeps googlevideo.com audio streams direct."
                },
                style = Studio.type.small,
                color = Studio.colors.inkSecondary,
            )

            StudioTextField(bypassHosts, { bypassHosts = it; status = null }, "Bypass domains (optional)", modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = "github.com, lrclib.net")

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioButton(if (mode == ProxyMode.SING_BOX) "Save & start" else "Save proxy", {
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
                    }, kind = StudioButtonKind.Paper)
                StudioButton(if (testing) "Testing..." else "Test connection", {
                        val cfg = draftConfig()
                        testing = true
                        status = "Testing..."
                        scope.launch {
                            status = onTest(cfg)
                            testing = false
                        }
                    }, kind = StudioButtonKind.Quiet, enabled = !testing)
            }
        } else {
            StudioButton(if (testing) "Testing..." else "Test connection", {
                    testing = true
                    status = "Testing direct connection..."
                    scope.launch {
                        status = onTest(ProxyConfig(mode = ProxyMode.DIRECT))
                        testing = false
                    }
                }, kind = StudioButtonKind.Quiet, enabled = !testing)
        }

        status?.let {
            StudioText(it, style = Studio.type.small, color = Studio.colors.inkSecondary)
        }
    }
}
