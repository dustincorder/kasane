package cord.kasane.music.ui
import cord.kasane.ui.icons.KasaneIcons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cord.kasane.music.KasaneApplication
import cord.kasane.music.auth.AccountIdentity
import cord.kasane.music.auth.AccountState
import cord.kasane.music.offline.OfflinePolicy
import cord.kasane.music.settings.AccentSource
import cord.kasane.music.settings.ThemeMode
import androidx.compose.ui.graphics.toArgb
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        content()
    }
}

@Composable
fun SettingsSwitchRow(title: String, summary: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    cord.kasane.ui.components.KasaneSettingsSwitch(title, summary, checked, enabled, onChange)
}

internal enum class SettingsDestination(val title: String, val icon: ImageVector) {
    GENERAL("General", KasaneIcons.Tune),
    APPEARANCE("Appearance", KasaneIcons.Palette),
    PLAYBACK("Playback", KasaneIcons.PlayCircle),
    STORAGE("Downloads & storage", KasaneIcons.Download),
    PRIVACY("Data & privacy", KasaneIcons.Lock),
    ABOUT("About", KasaneIcons.Info),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSubScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(KasaneIcons.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    app: KasaneApplication,
    state: AccountState,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onExportLocalData: () -> Unit,
    onManageSaved: () -> Unit,
    onOpenConnect: () -> Unit = {},
) {
    var destination by remember { mutableStateOf<SettingsDestination?>(null) }
    // A submenu is a navigation level: system back returns to the settings root, not out of Settings.
    androidx.activity.compose.BackHandler(enabled = destination != null) { destination = null }
    val scope = rememberCoroutineScope()
    when (destination) {
        SettingsDestination.GENERAL -> SettingsSubScreen("General", { destination = null }) {
            SettingsSection("Account") { AccountBlock(state, onSignIn, onSignOut, onRetry, onCancel) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsSection("Devices") {
                val connectOn by app.settings.connectEnabled.collectAsState()
                ListItem(
                    headlineContent = { Text("Kasane Connect", style = MaterialTheme.typography.titleSmall) },
                    supportingContent = { Text(if (connectOn) "On" else "Off", style = MaterialTheme.typography.bodySmallMuted) },
                    leadingContent = { Icon(KasaneIcons.Devices, null) },
                    trailingContent = { Icon(KasaneIcons.ChevronRight, null) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    modifier = Modifier.clickable(onClickLabel = "Open devices", onClick = onOpenConnect),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsSection("Network & proxy") {
                val proxyCfg by app.settings.proxyConfig.collectAsState()
                cord.kasane.ui.screens.ProxySection(
                    config = proxyCfg,
                    onSave = app.settings::setProxyConfig,
                    onTest = { cfg ->
                        cord.kasane.music.network.testProxyConnection(
                            baseClient = app.httpClient,
                            config = cfg,
                            singBoxPort = app.singBox.state.value.activePort,
                        ).summary
                    },
                    singBox = app.singBox,
                    showCustomBinaryPath = false,
                )
            }
        }
        SettingsDestination.APPEARANCE -> SettingsSubScreen("Appearance", { destination = null }) {
            val mode by app.settings.themeMode.collectAsState()
            val source by app.settings.accentSource.collectAsState()
            val accent by app.settings.accentColor.collectAsState()
            val monetStyle by app.settings.monetStyle.collectAsState()
            val tintSurfaces by app.settings.tintSurfaces.collectAsState()
            val pureBlack by app.settings.pureBlack.collectAsState()
            AppearanceSection(
                mode = mode,
                source = source,
                accent = androidx.compose.ui.graphics.Color(accent),
                onMode = app.settings::setThemeMode,
                onAuto = { app.settings.setAccentSource(AccentSource.AUTO) },
                onAccent = { app.settings.setAccentColor(it.toArgb()) },
                onBrand = { app.settings.setAccentSource(AccentSource.BRAND) },
                monetStyle = monetStyle,
                onMonetStyle = app.settings::setMonetStyle,
                tintSurfaces = tintSurfaces,
                onTintSurfaces = app.settings::setTintSurfaces,
                pureBlack = pureBlack,
                onPureBlack = app.settings::setPureBlack,
                showSectionHeader = false,
            )
        }
        SettingsDestination.PLAYBACK -> SettingsSubScreen("Playback", { destination = null }) {
            val autoplay by app.settings.autoplayFlow.collectAsState()
            SettingsSection("Playback") {
                SettingsSwitchRow("Autoplay", "Build radio for single songs and continue after collections.", autoplay) {
                    app.settings.setAutoplay(it)
                }
                AutomixSettingsRows(app)
                val skipNonMusic by app.settings.skipNonMusic.collectAsState()
                val skipSilence by app.settings.skipSilence.collectAsState()
                SettingsSwitchRow("Skip non-music sections", "Use SponsorBlock music-video markers; saved markers work offline", skipNonMusic, onChange = app.settings::setSkipNonMusic)
                SettingsSwitchRow("Skip silence", "Automatically pass silent sections", skipSilence, onChange = app.settings::setSkipSilence)
                cord.kasane.music.ui.components.EqualizerSettingsSection(app.settings)
            }
            cord.kasane.ui.components.NeuralSettings(app.neural, app.settings.offlineOnly.collectAsState().value)
            SettingsSection("Scrobbling") {
                val scrobbleConfig by app.settings.scrobbleConfig.collectAsState()
                var pending by remember(scrobbleConfig) { mutableIntStateOf(app.scrobbler.pendingCount()) }
                cord.kasane.ui.screens.ScrobblingSection(
                    config = scrobbleConfig,
                    pendingCount = pending,
                    onSelectService = {
                        app.settings.setScrobbleService(it)
                        pending = app.scrobbler.pendingCount()
                    },
                    onLastfmSignIn = { apiKey, secret, user, pass ->
                        val key = cord.kasane.music.scrobble.LastFmScrobbler.signIn(
                            app.httpClient, apiKey, secret, user, pass)
                        if (key == null) "Sign-in failed — check the API credentials, username and password."
                        else {
                            app.settings.setScrobbleConfig(scrobbleConfig.copy(
                                lastfmApiKey = apiKey, lastfmApiSecret = secret, lastfmSessionKey = key))
                            null
                        }
                    },
                    onSaveListenBrainzToken = { token ->
                        if (!cord.kasane.music.scrobble.ListenBrainzScrobbler.validateToken(app.httpClient, token))
                            "ListenBrainz rejected the token."
                        else {
                            app.settings.setScrobbleConfig(scrobbleConfig.copy(listenBrainzToken = token))
                            null
                        }
                    },
                    onSaveCustom = { url, type, token ->
                        app.settings.setScrobbleConfig(scrobbleConfig.copy(customUrl = url, customType = type, customToken = token))
                    },
                    onDisconnect = {
                        app.settings.setScrobbleConfig(scrobbleConfig.copy(
                            service = cord.kasane.music.scrobble.ScrobbleService.OFF,
                            lastfmSessionKey = "", listenBrainzToken = ""))
                    },
                    onToggleEnabled = { enabled ->
                        app.settings.setScrobbleConfig(scrobbleConfig.copy(enabled = enabled))
                    },
                    onTestConnection = when (scrobbleConfig.service) {
                        cord.kasane.music.scrobble.ScrobbleService.LASTFM -> ({
                            val submitter = scrobbleConfig.submitter(app.httpClient)
                            if (submitter !is cord.kasane.music.scrobble.LastFmScrobbler) "No saved session to test."
                            else when (submitter.probe()) {
                                cord.kasane.music.scrobble.LastFmScrobbler.ProbeResult.VALID ->
                                    "Connection works — Last.fm accepted the session."
                                cord.kasane.music.scrobble.LastFmScrobbler.ProbeResult.SESSION_INVALID ->
                                    "Last.fm rejected the session — sign in again."
                                cord.kasane.music.scrobble.LastFmScrobbler.ProbeResult.UNREACHABLE ->
                                    "Last.fm is unreachable — check the network."
                            }
                        })
                        cord.kasane.music.scrobble.ScrobbleService.LISTENBRAINZ -> ({
                            if (cord.kasane.music.scrobble.ListenBrainzScrobbler.validateToken(app.httpClient, scrobbleConfig.listenBrainzToken))
                                "Connection works — ListenBrainz accepted the token."
                            else "ListenBrainz rejected the token — paste a fresh one."
                        })
                        else -> null
                    })
            }
        }
        SettingsDestination.STORAGE -> SettingsSubScreen("Downloads & storage", { destination = null }) {
            StorageSection(app, onManageSaved)
        }
        SettingsDestination.PRIVACY -> SettingsSubScreen("Data & privacy", { destination = null }) {
            var confirmClear by remember { mutableStateOf(false) }
            val signedIn = state is AccountState.SignedIn
            SettingsSection("Personalization") {
                val historyOn by (if (signedIn) app.settings.saveListeningHistory else app.settings.guestSaveHistory).collectAsState()
                ListItem(
                    headlineContent = { Text("Save listening history", style = MaterialTheme.typography.titleSmall) },
                    supportingContent = { Text(if (signedIn) "Feeds History and Home picks"
                        else "Off for guests by default", style = MaterialTheme.typography.bodySmallMuted) },
                    trailingContent = { Switch(checked = historyOn, onCheckedChange = {
                        if (signedIn) app.settings.setSaveListeningHistory(it) else app.settings.setGuestSaveHistory(it) }) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    modifier = Modifier.clickable(onClickLabel = "Save listening history") {
                        if (signedIn) app.settings.setSaveListeningHistory(!historyOn)
                        else app.settings.setGuestSaveHistory(!historyOn) })
            }
            SettingsSection("Local data") {
                ListItem(
                    headlineContent = { Text("Export local data", style = MaterialTheme.typography.titleSmall) },
                    supportingContent = { Text("Favorites, history and settings as JSON", style = MaterialTheme.typography.bodySmallMuted) },
                    trailingContent = { Icon(KasaneIcons.ChevronRight, null) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    modifier = Modifier.clickable(onClickLabel = "Export local data", onClick = onExportLocalData))
                ListItem(
                    headlineContent = { Text("Clear listening history", style = MaterialTheme.typography.titleSmall) },
                    supportingContent = { Text("Also resets Home picks built from your plays", style = MaterialTheme.typography.bodySmallMuted) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    modifier = Modifier.clickable(onClickLabel = "Clear listening history") { confirmClear = true })
            }
            if (confirmClear) AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text("Clear listening history?") },
                text = { Text("History and the picks Home built from it are removed. Favorites and saved music are not affected.") },
                confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch {
                    app.database.trackDao().clearHistory()
                    app.cachedCatalog.evict(cord.kasane.music.data.CatalogCache.accountScope(
                        app.accountRepository.session(), (state as? AccountState.SignedIn)?.identity),
                        "browse:FEmusic_history")
                } }) { Text("Clear") } },
                dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Keep") } })
            SettingsSection("Diagnostics") {
                DiagnosticsSection(app)
            }
        }
        SettingsDestination.ABOUT -> SettingsSubScreen("About", { destination = null }) {
            SettingsSection("Kasane") { UpdateSection(app.updates) }
        }
        null -> SettingsRoot(
            account = (state as? AccountState.SignedIn)?.identity,
            appearanceSummary = run {
                val mode by app.settings.themeMode.collectAsState()
                val source by app.settings.accentSource.collectAsState()
                val monetStyle by app.settings.monetStyle.collectAsState()
                val accentLabel = when (source) {
                    AccentSource.BRAND -> if (isAndroidNightlyChannel) "Nightly Blue" else "Teto Red"
                    AccentSource.AUTO -> "wallpaper accent"
                    AccentSource.MANUAL -> "custom accent"
                }
                "${mode.name.lowercase().replaceFirstChar { it.uppercase() }} · $accentLabel · ${monetStyle.label}"
            },
            storageSummary = run {
                val usage by app.offline.usage.collectAsState()
                "${plural(usage.savedCount, "song")} saved · ${OfflinePolicy.formatBytes(usage.savedBytes + usage.tempBytes)}"
            },
            onBack = onBack,
            onOpen = { destination = it })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsRoot(account: AccountIdentity?, appearanceSummary: String, storageSummary: String,
    onBack: () -> Unit, onOpen: (SettingsDestination) -> Unit) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(KasaneIcons.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            val summaries = mapOf(
                SettingsDestination.GENERAL to (account?.name ?: "Guest"),
                SettingsDestination.APPEARANCE to appearanceSummary,
                SettingsDestination.PLAYBACK to "Autoplay and radio",
                SettingsDestination.STORAGE to storageSummary,
                SettingsDestination.PRIVACY to "Export data and listening history",
                SettingsDestination.ABOUT to cord.kasane.music.BuildConfig.VERSION_NAME)
            SettingsDestination.entries.forEach { dest ->
                val summary = summaries.getValue(dest)
                ListItem(
                    headlineContent = { Text(dest.title, style = MaterialTheme.typography.titleSmall) },
                    supportingContent = if (summary.isNotBlank()) ({ Text(summary, style = MaterialTheme.typography.bodySmallMuted) }) else null,
                    leadingContent = { Icon(dest.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    trailingContent = { Icon(KasaneIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    modifier = Modifier.heightIn(min = 56.dp).clickable(onClickLabel = "Open ${dest.title}") { onOpen(dest) })
            }
        }
    }
}

/**
 * Opt-in P4 diagnostics UI: three independent toggles (all default off), manual export via a
 * share sheet that works without the opt-in, a one-off send when the build can upload, and a
 * nightly preview of the exact bundle contents (post-redaction). No internal paths or statuses.
 */
@Composable
private fun DiagnosticsSection(app: KasaneApplication) {
    val diag by app.diagnostics.uiState.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var previewOpen by remember { mutableStateOf(false) }

    if (diag.pendingCrashes > 0) {
        ListItem(
            headlineContent = { Text("Kasane closed unexpectedly last time", style = MaterialTheme.typography.titleSmall) },
            supportingContent = { Text("A crash report is saved on this device — send it or include it in an export.",
                style = MaterialTheme.typography.bodySmallMuted) },
            leadingContent = { Icon(KasaneIcons.Warning, null, tint = MaterialTheme.colorScheme.error) },
            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        )
    }

    SettingsSwitchRow(
        title = "Share diagnostics",
        summary = "Keep crash details and technical logs on this device so you can share them when something goes wrong",
        checked = diag.diagnosticsEnabled,
    ) { app.diagnostics.setDiagnosticsEnabled(it) }

    SettingsSwitchRow(
        title = "Send crash reports",
        summary = if (diag.diagnosticsEnabled) "Automatically send saved reports after Kasane crashes"
            else "Turn on Share diagnostics first",
        checked = diag.crashReportsEnabled,
        enabled = diag.diagnosticsEnabled,
    ) { app.diagnostics.setCrashReportsEnabled(it) }

    SettingsSwitchRow(
        title = "Usage analytics",
        summary = "Anonymous usage statistics — nothing is collected yet; the choice is saved for when it exists",
        checked = diag.analyticsEnabled,
    ) { app.diagnostics.setAnalyticsEnabled(it) }

    ListItem(
        headlineContent = { Text("Export diagnostics", style = MaterialTheme.typography.titleSmall) },
        supportingContent = { Text("Logs, crash reports and settings as a zip — personal data is removed",
            style = MaterialTheme.typography.bodySmallMuted) },
        leadingContent = { Icon(KasaneIcons.Download, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.clickable(onClickLabel = "Export diagnostics") {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    context.startActivity(android.content.Intent.createChooser(
                        app.diagnostics.exportShareIntent(), "Share diagnostics"))
                }
            }
        },
    )

    if (diag.diagnosticsEnabled && diag.dsnConfigured) {
        ListItem(
            headlineContent = { Text("Send diagnostics", style = MaterialTheme.typography.titleSmall) },
            supportingContent = { Text("Send saved crash reports now" + (diag.lastSendResult?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmallMuted) },
            leadingContent = { Icon(KasaneIcons.Upload, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
            modifier = Modifier.clickable(onClickLabel = "Send diagnostics") {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) { app.diagnostics.sendPending() }
            },
        )
        ListItem(
            headlineContent = { Text("Send logs to GlitchTip", style = MaterialTheme.typography.titleSmall) },
            supportingContent = { Text("Upload recent redacted logs (max 1 per 10 min, 5/day)" + (diag.lastSendResult?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmallMuted) },
            leadingContent = { Icon(KasaneIcons.Upload, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
            modifier = Modifier.clickable(onClickLabel = "Send logs to GlitchTip") {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) { app.diagnostics.sendLogs() }
            },
        )
    }

    if (cord.kasane.music.BuildConfig.UPDATE_CHANNEL == "nightly") {
        ListItem(
            headlineContent = { Text("Preview bundle contents", style = MaterialTheme.typography.titleSmall) },
            supportingContent = { Text("See exactly what an exported bundle contains — sensitive data already removed",
                style = MaterialTheme.typography.bodySmallMuted) },
            leadingContent = { Icon(KasaneIcons.FileSearch, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            trailingContent = { Icon(KasaneIcons.ChevronRight, null) },
            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
            modifier = Modifier.clickable(onClickLabel = "Preview bundle contents") { previewOpen = true },
        )
    }

    ListItem(
        headlineContent = { Text("Delete local diagnostics", style = MaterialTheme.typography.titleSmall) },
        supportingContent = { Text("Remove every log and crash report stored on this device",
            style = MaterialTheme.typography.bodySmallMuted) },
        leadingContent = { Icon(KasaneIcons.Delete, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.clickable(onClickLabel = "Delete local diagnostics") { app.diagnostics.deleteAll() },
    )

    if (previewOpen) BundlePreviewDialog(app) { previewOpen = false }
}

/** Nightly: the exact file list of a diagnostics bundle; tapping an entry shows its redacted content. */
@Composable
private fun BundlePreviewDialog(app: KasaneApplication, onDismiss: () -> Unit) {
    var entry by remember { mutableStateOf<String?>(null) }
    val files = remember { app.diagnostics.bundlePreview() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Diagnostics bundle") },
        text = {
            Column(Modifier.height(320.dp).fillMaxWidth()) {
                Text("Every file below is cleaned before it is packed — tokens, cookie values and personal paths never leave this device.",
                    style = MaterialTheme.typography.bodySmallMuted)
                Spacer(Modifier.height(12.dp))
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth()) {
                    items(files.size) { i ->
                        val f = files[i]
                        ListItem(
                            headlineContent = { Text(f.name, style = MaterialTheme.typography.bodyMedium) },
                            supportingContent = {
                                Text(if (f.sizeBytes >= 0) cord.kasane.music.offline.OfflinePolicy.formatBytes(f.sizeBytes)
                                    else "generated at export", style = MaterialTheme.typography.bodySmallMuted)
                            },
                            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                            modifier = Modifier.clickable { entry = f.name },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
    entry?.let { name ->
        AlertDialog(
            onDismissRequest = { entry = null },
            title = { Text(name, style = MaterialTheme.typography.titleSmall) },
            text = {
                Text(app.diagnostics.previewEntry(name) ?: "Generated when the bundle is packed.",
                    style = MaterialTheme.typography.bodySmallMuted,
                    modifier = Modifier.height(320.dp).fillMaxWidth().verticalScroll(rememberScrollState()))
            },
            confirmButton = { TextButton(onClick = { entry = null }) { Text("Back") } },
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
fun SettingsRootGuestPreview() {
    KasaneTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            SettingsRoot(null, "Dark · automatic accent", "21 songs saved · 340 MB", {}, {})
        }
    }
}


/**
 * Automix mode + transition knobs (spec §4). Minimal honest surface: the mode picker explains
 * what each mode does in one line — no internals, no marketing. Crossfade length and selection
 * aggressiveness only matter when a mixing mode is on and say so. Everything persists through
 * AppSettings and is read by the playback service's AutomixController.
 */
@Composable
private fun AutomixSettingsRows(app: cord.kasane.music.KasaneApplication) {
    val mode by app.settings.automixMode.collectAsState()
    val crossfade by app.settings.automixCrossfadeSec.collectAsState()
    val aggression by app.settings.automixAggression.collectAsState()
    val online by app.settings.automixOnlineCandidates.collectAsState()
    val strictness by app.settings.automixMoodStrictness.collectAsState()
    val vibe by app.settings.automixVibe.collectAsState()
    var open by remember { mutableStateOf(false) }
    val current = cord.kasane.music.automix.AutomixSettings(
        mode = mode,
        crossfadeSec = crossfade,
        aggression = aggression,
        onlineCandidates = online,
        moodStrictness = strictness,
        vibe = vibe,
    )
    ListItem(
        headlineContent = { Text("Automix", style = MaterialTheme.typography.titleSmall) },
        supportingContent = { Text(cord.kasane.ui.screens.automixSummary(current), style = MaterialTheme.typography.bodySmallMuted) },
        trailingContent = {
            Icon(
                KasaneIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.clickable(onClickLabel = "Automix settings") { open = true },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
            title = { Text("Automix") },
            text = {
                Column(
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    cord.kasane.ui.screens.AutomixSection(
                        settings = current,
                        onChange = app.settings::applyAutomixSettings,
                        compact = false,
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        )
    }
}
