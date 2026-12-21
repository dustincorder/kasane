package cord.kasane.desktop.ui

import cord.kasane.ui.settings.SettingsIndex
import cord.kasane.ui.settings.SettingsPlatform
import cord.kasane.ui.settings.SettingsTopic
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import cord.kasane.studio.compat.AlertDialog
import cord.kasane.studio.compat.ButtonDefaults
import cord.kasane.studio.compat.FilledTonalButton
import cord.kasane.studio.compat.HorizontalDivider
import cord.kasane.studio.compat.Icon
import cord.kasane.studio.compat.LinearProgressIndicator
import cord.kasane.studio.compat.ListItem
import cord.kasane.studio.compat.ListItemDefaults
import cord.kasane.studio.compat.LegacyTheme
import cord.kasane.studio.compat.OutlinedButton
import cord.kasane.studio.compat.Surface
import cord.kasane.studio.compat.Switch
import cord.kasane.studio.compat.Text
import cord.kasane.studio.compat.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cord.kasane.desktop.DesktopApp
import cord.kasane.desktop.offline.DesktopOffline
import cord.kasane.music.auth.AccountState
import cord.kasane.ui.components.KasaneButton
import cord.kasane.ui.components.KasaneChoiceChip
import cord.kasane.ui.components.kasaneSecondaryBorder
import cord.kasane.ui.components.kasaneSecondaryButtonColors
import cord.kasane.ui.components.KasaneSlider
import cord.kasane.ui.screens.AppearanceSection
import cord.kasane.ui.screens.AutomixSection
import cord.kasane.ui.screens.SettingsSection
import cord.kasane.ui.screens.automixSummary
import cord.kasane.ui.settings.AccentSource
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val CachePresetsMb = listOf(512, 1024, 2048, 4096, 8192)

private fun formatCachePreset(mb: Int): String =
    if (mb >= 1024 && mb % 1024 == 0) "${mb / 1024} GB" else "$mb MB"

/**
 * Grouped settings navigation mirroring the Android pattern: a root list of groups with
 * summaries, each opening a sub-screen with its own back row (SubScreenHeader). Every
 * setting keeps the exact control it had in the flat layout — structure only, no new visuals.
 */
internal typealias SettingsGroup = SettingsTopic

internal fun SettingsTopic.icon(): androidx.compose.ui.graphics.vector.ImageVector = when (this) {
    SettingsTopic.Account -> KasaneIcons.Person
    SettingsTopic.Appearance -> KasaneIcons.Palette
    SettingsTopic.Playback -> KasaneIcons.CompareArrows
    SettingsTopic.Sound -> KasaneIcons.GraphicEq
    SettingsTopic.Personalization -> KasaneIcons.SparklesMotion
    SettingsTopic.Storage -> KasaneIcons.DownloadDone
    SettingsTopic.Devices -> KasaneIcons.Devices
    SettingsTopic.Integrations -> KasaneIcons.Ear
    SettingsTopic.Privacy -> KasaneIcons.Lock
    SettingsTopic.Network -> KasaneIcons.Globe
    SettingsTopic.About -> KasaneIcons.Info
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    app: DesktopApp,
    onConnect: () -> Unit,
    onAccount: () -> Unit,
    onManageSaved: (() -> Unit)? = null,
) {
    val prefs by app.settings.prefs.collectAsState()
    val account by app.account.state.collectAsState()
    val usage by app.offline.usage.collectAsState()
    val records by app.offline.records.collectAsState()
    val activeDownloads = records.count { it.state == "downloading" || it.state == "queued" }
    var group by remember { mutableStateOf<SettingsGroup?>(null) }

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        Row(Modifier.fillMaxSize()) {
            if (wide && group != null) {
                Column(
                    Modifier.width(268.dp).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "Settings",
                        style = LegacyTheme.typography.headlineSmall,
                        modifier = Modifier.padding(start = 10.dp, bottom = 12.dp),
                    )
                    SettingsTopic.entries.filter { SettingsPlatform.Desktop in it.platforms }.forEach { destination ->
                        val active = group == destination
                        Surface(
                            color = if (active) LegacyTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { group = destination },
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    destination.icon(),
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp),
                                    tint = if (active) LegacyTheme.colorScheme.onSurface else LegacyTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    destination.title,
                                    style = if (active) LegacyTheme.typography.labelLargeEmphasized else LegacyTheme.typography.labelLarge,
                                    color = if (active) LegacyTheme.colorScheme.onSurface else LegacyTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                cord.kasane.studio.compat.VerticalDivider(color = LegacyTheme.colorScheme.outlineVariant)
            }
            Box(Modifier.weight(1f)) {
    when (group) {
        SettingsTopic.Account -> SettingsSubScreen(SettingsGroup.Account, { group = null }, showBack = !wide) {
            SettingsSection("Account") {
                val signedIn = account as? AccountState.SignedIn
                ListItem(
                    headlineContent = {
                        Text(
                            signedIn?.identity?.name ?: "Listening as a guest",
                            style = LegacyTheme.typography.titleSmall,
                        )
                    },
                    supportingContent = {
                        Text(
                            if (signedIn != null) "YouTube Music channel connected" else "Sign in to sync your liked songs, playlists, and history",
                            style = LegacyTheme.typography.bodySmall,
                            color = LegacyTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingContent = { AccountAvatar(account, 40.dp) },
                    trailingContent = {
                        Icon(
                            KasaneIcons.ChevronRight,
                            contentDescription = null,
                            tint = LegacyTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clip(LegacyTheme.shapes.small).clickable(onClick = onAccount),
                )
            }

        }

        SettingsTopic.Devices -> SettingsSubScreen(SettingsGroup.Devices, { group = null }, showBack = !wide) {
            if (app.connect != null || app.connectError != null) {
                SettingsSection("Devices") {
                    ListItem(
                        headlineContent = { Text("Kasane Connect", style = LegacyTheme.typography.titleSmall) },
                        supportingContent = {
                            Text(
                                when {
                                    app.connect == null -> "Unavailable"
                                    prefs.connectEnabled -> "On · ${app.connect.identity.deviceName}"
                                    else -> "Off"
                                },
                                style = LegacyTheme.typography.bodySmall,
                                color = LegacyTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        leadingContent = {
                            Icon(KasaneIcons.Devices, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
                        },
                        trailingContent = {
                            Icon(
                                KasaneIcons.ChevronRight,
                                contentDescription = null,
                                tint = LegacyTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clip(LegacyTheme.shapes.small).clickable(onClick = onConnect),
                    )
                }
            }
        }

        SettingsTopic.Network -> SettingsSubScreen(SettingsGroup.Network, { group = null }, showBack = !wide) {
            SettingsSection("Network & proxy") {
                cord.kasane.ui.screens.ProxySection(
                    config = prefs.proxy,
                    onSave = app.settings::setProxy,
                    onTest = { cfg ->
                        cord.kasane.music.network.testProxyConnection(
                            baseClient = app.http,
                            config = cfg,
                            singBoxPort = app.singBox.state.value.activePort,
                        ).summary
                    },
                    singBox = app.singBox,
                    showCustomBinaryPath = true,
                )
            }
        }

        SettingsTopic.Appearance -> SettingsSubScreen(SettingsGroup.Appearance, { group = null }, showBack = !wide) {
            val isNightly = cord.kasane.desktop.BuildInfo.isNightly
            val brandName = if (isNightly) "Nightly Blue" else "Teto Red"
            val wallpaperLabel = LocalMatugenWallpaperLabel.current
            val hint = when {
                prefs.accentSource == AccentSource.AUTO && wallpaperLabel != null ->
                    "Wallpaper active: \"$wallpaperLabel\" (via matugen). Use Monet palette style below — Expressive shifts hues."
                prefs.accentSource == AccentSource.AUTO ->
                    "Wallpaper palette unavailable — falling back to $brandName."
                else ->
                    "$brandName is the default for this channel. Switch to Wallpaper (matugen) or pick a custom Monet palette."
            }
            AppearanceSection(
                mode = prefs.theme,
                source = prefs.accentSource,
                accent = Color(prefs.accent),
                automaticHint = hint,
                onMode = { m -> app.settings.update { it.copy(theme = m) } },
                onAuto = { app.settings.update { it.copy(accentSource = AccentSource.AUTO) } },
                onAccent = { c -> app.settings.update { it.copy(accentSource = AccentSource.MANUAL, accent = c.toArgb().toLong() and 0xFFFFFFFFL) } },
                onBrand = { app.settings.update { it.copy(accentSource = AccentSource.BRAND) } },
                brandLabel = brandName,
                monetStyle = prefs.monetStyle,
                onMonetStyle = { s -> app.settings.update { it.copy(monetStyle = s) } },
                tintSurfaces = prefs.tintSurfaces,
                onTintSurfaces = { v -> app.settings.update { it.copy(tintSurfaces = v) } },
                pureBlack = prefs.pureBlack,
                onPureBlack = { v -> app.settings.update { it.copy(pureBlack = v) } },
                showSectionHeader = false,
                extra = { ScaleControl(app, prefs.uiScale) },
            )
        }

        SettingsTopic.Playback -> SettingsSubScreen(SettingsGroup.Playback, { group = null }, showBack = !wide) {
            SettingsSection("Automix & transitions") {
                AutomixSection(
                    settings = cord.kasane.desktop.DesktopSettings.automixSettingsOf(prefs),
                    onChange = app.settings::setAutomixSettings,
                )
                cord.kasane.ui.components.KasaneSettingsSwitch("Skip non-music sections", "Use SponsorBlock music-video markers; saved markers work offline", prefs.skipNonMusic) {
                    app.settings.update { p -> p.copy(skipNonMusic = it) }
                }
            }
        }

        SettingsTopic.Sound -> SettingsSubScreen(SettingsGroup.Sound, { group = null }, showBack = !wide) {
            SettingsSection("Sound") {
                cord.kasane.ui.components.KasaneSettingsSwitch("Skip silence", "Automatically pass analyzed silent sections", prefs.skipSilence) {
                    app.settings.update { p -> p.copy(skipSilence = it) }
                }
                EqualizerSettingsSection(app.settings)
            }
        }

        SettingsTopic.Personalization -> SettingsSubScreen(SettingsGroup.Personalization, { group = null }, showBack = !wide) {
            cord.kasane.ui.components.NeuralSettings(app.neural, prefs.offlineOnly)
        }

        SettingsTopic.Storage -> SettingsSubScreen(SettingsGroup.Storage, { group = null }, showBack = !wide) {
            SettingsSection("Offline") {
                SettingSwitch(
                    title = "Offline Only",
                    supporting = "Block network requests and play only saved and cached music",
                    checked = prefs.offlineOnly,
                ) { app.settings.update { it.copy(offlineOnly = !prefs.offlineOnly) } }
            }
            SettingsSection("Library & storage") {
                val fmt = DesktopOffline::formatBytes
                ListItem(
                    headlineContent = { Text("Saved music", style = LegacyTheme.typography.titleSmall) },
                    supportingContent = {
                        Text(
                            buildString {
                                append("${usage.savedCount} saved · ${fmt(usage.savedBytes)}")
                                if (activeDownloads > 0) append(" · $activeDownloads downloading")
                            },
                            style = LegacyTheme.typography.bodySmall,
                            color = LegacyTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingContent = {
                        Icon(KasaneIcons.DownloadDone, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
                    },
                    trailingContent = if (onManageSaved != null) {
                        {
                            FilledTonalButton(onClick = onManageSaved, shape = LegacyTheme.shapes.small) {
                                Text("Manage")
                            }
                        }
                    } else null,
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )

                SettingSwitch(
                    title = "Cache streamed music",
                    supporting = "Keep recently played songs so they replay without the network",
                    checked = prefs.cacheEnabled,
                ) { app.settings.update { it.copy(cacheEnabled = !prefs.cacheEnabled) } }

                SettingSwitch(
                    title = "Save release details and covers",
                    supporting = "Release date, genre and official artwork via MusicBrainz for saved songs",
                    checked = prefs.enrichMetadata,
                ) { app.settings.update { it.copy(enrichMetadata = !prefs.enrichMetadata) } }

                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Temporary cache", style = LegacyTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text(
                            "${fmt(usage.tempBytes)} of ${fmt(usage.tempLimitBytes)}",
                            style = LegacyTheme.typography.bodySmall,
                            color = LegacyTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    cord.kasane.ui.components.KasaneWavyProgressIndicator(
                        progress = { if (usage.tempLimitBytes > 0) (usage.tempBytes.toFloat() / usage.tempLimitBytes).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (prefs.cacheEnabled) {
                        Text(
                            "Maximum cache size",
                            style = LegacyTheme.typography.labelLarge,
                            color = LegacyTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CachePresetsMb.forEach { mb ->
                                KasaneChoiceChip(
                                    label = formatCachePreset(mb),
                                    selected = prefs.cacheLimitMb == mb,
                                    onClick = { app.settings.update { it.copy(cacheLimitMb = mb) } },
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { app.offline.clearTemporaryCache(); app.offline.refreshUsage() },
                            shape = LegacyTheme.shapes.small,
                        ) { Text("Clear cache") }
                        if (activeDownloads > 0) {
                            OutlinedButton(
                                onClick = { app.offline.cancelAll() },
                                shape = LegacyTheme.shapes.small,
                            ) { Text("Cancel downloads") }
                        }
                    }
                }
            }
        }

        SettingsTopic.Integrations -> SettingsSubScreen(SettingsGroup.Integrations, { group = null }, showBack = !wide) {
            SettingsSection("Scrobbling") {
                val scrobbleConfig = cord.kasane.desktop.DesktopSettings.scrobbleConfigOf(prefs)
                var pending by remember(scrobbleConfig) { mutableIntStateOf(app.scrobbler.pendingCount()) }
                cord.kasane.ui.screens.ScrobblingSection(
                    config = scrobbleConfig,
                    pendingCount = pending,
                    onSelectService = {
                        app.settings.setScrobbleConfig(scrobbleConfig.copy(service = it))
                        pending = app.scrobbler.pendingCount()
                    },
                    onLastfmSignIn = { apiKey, secret, user, pass ->
                        val key = cord.kasane.music.scrobble.LastFmScrobbler.signIn(
                            app.http, apiKey, secret, user, pass)
                        if (key == null) "Sign-in failed — check the API credentials, username and password."
                        else {
                            app.settings.setScrobbleConfig(scrobbleConfig.copy(
                                lastfmApiKey = apiKey, lastfmApiSecret = secret, lastfmSessionKey = key))
                            null
                        }
                    },
                    onSaveListenBrainzToken = { token ->
                        if (!cord.kasane.music.scrobble.ListenBrainzScrobbler.validateToken(app.http, token))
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
                            val submitter = scrobbleConfig.submitter(app.http)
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
                            if (cord.kasane.music.scrobble.ListenBrainzScrobbler.validateToken(app.http, scrobbleConfig.listenBrainzToken))
                                "Connection works — ListenBrainz accepted the token."
                            else "ListenBrainz rejected the token — paste a fresh one."
                        })
                        else -> null
                    })
            }
        }

        SettingsTopic.Privacy -> SettingsSubScreen(SettingsGroup.Privacy, { group = null }, showBack = !wide) {
            SettingsSection("Diagnostics") {
                DiagnosticsSection(app)
            }
        }

        SettingsTopic.About -> SettingsSubScreen(SettingsGroup.About, { group = null }, showBack = !wide) {
            SettingsSection("Kasane") {
                val updateState by app.updates.state.collectAsState()
                ListItem(
                    headlineContent = { Text(cord.kasane.desktop.BuildInfo.appName, style = LegacyTheme.typography.titleSmall) },
                    supportingContent = {
                        Text(
                            "${cord.kasane.desktop.BuildInfo.version} · Desktop" +
                                if (cord.kasane.desktop.BuildInfo.isNightly) " · Nightly" else "",
                            style = LegacyTheme.typography.bodySmall,
                            color = LegacyTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingContent = {
                        Icon(KasaneIcons.Info, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
                UpdateRow(app, updateState)
            }
        }

        null -> SettingsRootList(app, prefs, account, usage) { group = it }
    }
            }
        }
    }

}

/** Root list of settings groups with summaries — the Android SettingsRoot pattern. */
@Composable
private fun SettingsRootList(
    app: DesktopApp,
    prefs: cord.kasane.desktop.Preferences,
    account: AccountState,
    usage: cord.kasane.desktop.offline.StorageUsage,
    onOpen: (SettingsGroup) -> Unit,
) {
    val signedIn = account as? AccountState.SignedIn
    val summaries = mapOf(
        SettingsTopic.Account to (signedIn?.identity?.name ?: "Guest"),
        SettingsTopic.Appearance to run {
            val mode = prefs.theme.name.lowercase().replaceFirstChar { it.uppercase() }
            val accent = when (prefs.accentSource) {
                AccentSource.BRAND -> if (cord.kasane.desktop.BuildInfo.isNightly) "Nightly Blue" else "Teto Red"
                AccentSource.AUTO -> "wallpaper accent"
                AccentSource.MANUAL -> "custom accent"
            }
            "$mode · $accent · ${prefs.monetStyle.label}"
        },
        SettingsTopic.Playback to automixSummary(cord.kasane.desktop.DesktopSettings.automixSettingsOf(prefs)),
        SettingsTopic.Sound to "Equalizer and silence skipping",
        SettingsTopic.Personalization to "Music analysis",
        SettingsTopic.Storage to "${usage.savedCount} saved · ${DesktopOffline.formatBytes(usage.savedBytes)}",
        SettingsTopic.Devices to "Kasane Connect",
        SettingsTopic.Integrations to run {
            val cfg = cord.kasane.desktop.DesktopSettings.scrobbleConfigOf(prefs)
            val name = when (cfg.service) {
                cord.kasane.music.scrobble.ScrobbleService.LASTFM -> "Last.fm"
                cord.kasane.music.scrobble.ScrobbleService.LISTENBRAINZ -> "ListenBrainz"
                cord.kasane.music.scrobble.ScrobbleService.CUSTOM -> "Custom"
                cord.kasane.music.scrobble.ScrobbleService.OFF -> null
            }
            when {
                name == null -> "Off"
                !cfg.enabled -> "$name · paused"
                else -> name
            }
        },
        SettingsTopic.Privacy to "Crash reports and diagnostics",
        SettingsTopic.Network to if (prefs.proxy.mode.name == "OFF") "No proxy" else "Proxy on",
        SettingsTopic.About to cord.kasane.desktop.BuildInfo.version,
    )
    var query by remember { mutableStateOf("") }
    val results = remember(query) { SettingsIndex.search(query, SettingsPlatform.Desktop) }
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp)) {
            Text(
                "Settings",
                style = LegacyTheme.typography.headlineSmall,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
            cord.kasane.studio.components.StudioSearchField(query, { query = it }, "Search settings", Modifier.padding(bottom = 12.dp), clearLabel = "Clear search")
            if (query.isNotBlank() && results.isEmpty()) Text("No settings match \"${query.trim()}\"", Modifier.padding(8.dp), style = LegacyTheme.typography.bodyMediumMuted)
            val rows: List<Pair<SettingsTopic, Pair<String, String>>> =
                if (query.isNotBlank()) results.map { it.topic to (it.title to it.topic.title) }
                else SettingsTopic.entries.filter { SettingsPlatform.Desktop in it.platforms }.map { it to (it.title to summaries.getValue(it)) }
            if (rows.isNotEmpty()) Surface(
                color = LegacyTheme.colorScheme.surfaceContainerLow,
                shape = LegacyTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, LegacyTheme.colorScheme.outlineVariant, LegacyTheme.shapes.large),
            ) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    rows.forEachIndexed { idx, (dest, texts) ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = LegacyTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                            )
                        }
                        ListItem(
                            headlineContent = { Text(texts.first, style = LegacyTheme.typography.titleSmall) },
                            supportingContent = {
                                Text(
                                    texts.second,
                                    style = LegacyTheme.typography.bodySmall,
                                    color = LegacyTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            leadingContent = {
                                Icon(dest.icon(), null, tint = LegacyTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            },
                            trailingContent = {
                                Icon(KasaneIcons.ChevronRight, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier
                                .heightIn(min = 60.dp)
                                .clickable { onOpen(dest) },
                        )
                    }
                }
            }
            }
        }
    }
}

/** One settings group: pinned static back row on top, scrollable content underneath. */
@Composable
private fun SettingsSubScreen(
    group: SettingsGroup,
    onBack: () -> Unit,
    showBack: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showBack) {
            SubScreenHeader(group.title, onBack)
        } else {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp)) {
                Text(group.title, style = LegacyTheme.typography.headlineSmall, modifier = Modifier.padding(start = 4.dp))
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                color = LegacyTheme.colorScheme.surfaceContainerLow,
                shape = LegacyTheme.shapes.large,
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
                    .border(1.dp, LegacyTheme.colorScheme.outlineVariant, LegacyTheme.shapes.large),
            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), content = content)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionRule() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        color = LegacyTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun SettingSwitch(title: String, supporting: String, checked: Boolean, enabled: Boolean = true, onToggle: () -> Unit) {
    cord.kasane.ui.components.KasaneSettingsSwitch(title, supporting, checked, enabled, { onToggle() })
}

/**
 * Opt-in P4 diagnostics UI: three independent toggles (all default off), manual export that
 * works without the opt-in, one-off send when the build can upload, and a nightly preview of
 * the exact bundle contents (post-redaction). No internal paths, DSN or statuses in copy.
 */
@Composable
internal fun DiagnosticsSection(app: DesktopApp) {
    val diag by app.diagnostics.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    var previewOpen by remember { mutableStateOf(false) }

    if (diag.pendingCrashes > 0) {
        ListItem(
            headlineContent = { Text("Kasane quit unexpectedly last time", style = LegacyTheme.typography.titleSmall) },
            supportingContent = {
                Text(
                    "A crash report is saved on this device — send it or include it in an export.",
                    style = LegacyTheme.typography.bodySmall,
                    color = LegacyTheme.colorScheme.onSurfaceVariant,
                )
            },
            leadingContent = {
                Icon(KasaneIcons.Warning, null, tint = LegacyTheme.colorScheme.error)
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }

    SettingSwitch(
        title = "Share diagnostics",
        supporting = "Keep crash details, playback errors and technical logs on this device so you can share them when something goes wrong — export a bundle below",
        checked = diag.diagnosticsEnabled,
    ) { app.diagnostics.setDiagnosticsEnabled(!diag.diagnosticsEnabled) }

    SettingSwitch(
        title = "Send crash reports",
        supporting = if (diag.diagnosticsEnabled) "Automatically send saved reports after Kasane crashes"
            else "Turn on Share diagnostics first",
        checked = diag.crashReportsEnabled,
        enabled = diag.diagnosticsEnabled,
    ) { app.diagnostics.setCrashReportsEnabled(!diag.crashReportsEnabled) }

    SettingSwitch(
        title = "Usage analytics",
        supporting = "Anonymous usage statistics — nothing is collected yet; the choice is saved for when it exists",
        checked = diag.analyticsEnabled,
    ) { app.diagnostics.setAnalyticsEnabled(!diag.analyticsEnabled) }

    ListItem(
        headlineContent = { Text("Export diagnostics", style = LegacyTheme.typography.titleSmall) },
        supportingContent = {
            Text(
                "Logs, crash reports and settings as a zip — personal data is removed",
                style = LegacyTheme.typography.bodySmall,
                color = LegacyTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingContent = {
            Icon(KasaneIcons.Download, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clip(LegacyTheme.shapes.small).clickable {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val xdgDownload = runCatching {
                    ProcessBuilder("xdg-user-dir", "DOWNLOAD").start()
                        .inputStream.bufferedReader().readLine()?.trim()?.takeIf { it.isNotEmpty() }
                        ?.let { path -> java.io.File(path) }?.takeIf { it.isDirectory }
                }.getOrNull()
                val home = System.getProperty("user.home")
                val dest = xdgDownload
                    ?: java.io.File(home, "Downloads").takeIf { it.isDirectory }
                    ?: java.io.File(home, "Загрузки").takeIf { it.isDirectory }
                    ?: cord.kasane.desktop.dataDir
                val zip = runCatching { app.diagnostics.exportBundle(dest) }.getOrNull()
                app.player.notify(if (zip != null) "Diagnostics bundle saved: ${zip.absolutePath}" else "Could not export diagnostics")
            }
        },
    )

    if (diag.diagnosticsEnabled && diag.dsnConfigured) {
        ListItem(
            headlineContent = { Text("Send diagnostics", style = LegacyTheme.typography.titleSmall) },
            supportingContent = {
                Text(
                    "Send saved crash reports now" + (diag.lastSendResult?.let { " · $it" } ?: ""),
                    style = LegacyTheme.typography.bodySmall,
                    color = LegacyTheme.colorScheme.onSurfaceVariant,
                )
            },
            leadingContent = {
                Icon(KasaneIcons.Upload, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clip(LegacyTheme.shapes.small).clickable {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) { app.diagnostics.sendPending() }
            },
        )
        ListItem(
            headlineContent = { Text("Send logs to GlitchTip", style = LegacyTheme.typography.titleSmall) },
            supportingContent = {
                Text(
                    "Upload recent redacted logs (max 1 per 10 min, 5/day)" + (diag.lastSendResult?.let { " · $it" } ?: ""),
                    style = LegacyTheme.typography.bodySmall,
                    color = LegacyTheme.colorScheme.onSurfaceVariant,
                )
            },
            leadingContent = {
                Icon(KasaneIcons.Upload, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clip(LegacyTheme.shapes.small).clickable {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    app.diagnostics.sendLogs()
                    app.diagnostics.uiState.value.lastSendResult?.let { app.player.notify(it) }
                }
            },
        )
    } else if (diag.diagnosticsEnabled) {
        Text(
            "Direct crash upload is not configured in this build — use Export diagnostics above to save a redacted .zip bundle.",
            style = LegacyTheme.typography.bodySmall,
            color = LegacyTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }

    if (cord.kasane.desktop.BuildInfo.isNightly) {
        ListItem(
            headlineContent = { Text("Preview bundle contents", style = LegacyTheme.typography.titleSmall) },
            supportingContent = {
                Text(
                    "See exactly what an exported bundle contains — sensitive data already removed",
                    style = LegacyTheme.typography.bodySmall,
                    color = LegacyTheme.colorScheme.onSurfaceVariant,
                )
            },
            leadingContent = {
                Icon(KasaneIcons.FileSearch, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
            },
            trailingContent = {
                Icon(KasaneIcons.ChevronRight, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clip(LegacyTheme.shapes.small).clickable { previewOpen = true },
        )
    }

    ListItem(
        headlineContent = { Text("Delete local diagnostics", style = LegacyTheme.typography.titleSmall) },
        supportingContent = {
            Text(
                "Remove every log and crash report stored on this device",
                style = LegacyTheme.typography.bodySmall,
                color = LegacyTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingContent = {
            Icon(KasaneIcons.Delete, null, tint = LegacyTheme.colorScheme.onSurfaceVariant)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clip(LegacyTheme.shapes.small).clickable {
            app.diagnostics.deleteAll()
            app.player.notify("Local diagnostics deleted")
        },
    )

    if (previewOpen) {
        BundlePreviewDialog(app) { previewOpen = false }
    }
}

/** Nightly: the exact file list of a diagnostics bundle; tapping an entry shows its redacted content. */
@Composable
private fun BundlePreviewDialog(app: DesktopApp, onDismiss: () -> Unit) {
    var entry by remember { mutableStateOf<String?>(null) }
    val files = remember { app.diagnostics.bundlePreview() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Diagnostics bundle") },
        text = {
            Column(Modifier.height(320.dp).width(420.dp)) {
                Text(
                    "Every file below is cleaned before it is packed — tokens, cookie values and personal paths never leave this device.",
                    style = LegacyTheme.typography.bodySmall,
                    color = LegacyTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(files) { f ->
                        ListItem(
                            headlineContent = { Text(f.name, style = LegacyTheme.typography.bodyMedium) },
                            supportingContent = {
                                Text(
                                    if (f.sizeBytes >= 0) DesktopOffline.formatBytes(f.sizeBytes) else "generated at export",
                                    style = LegacyTheme.typography.bodySmall,
                                    color = LegacyTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clip(LegacyTheme.shapes.small)
                                .clickable { entry = f.name },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(shape = KasaneButtonShape, onClick = onDismiss) { Text("Close") } },
    )
    entry?.let { name ->
        AlertDialog(
            onDismissRequest = { entry = null },
            title = { Text(name, style = LegacyTheme.typography.titleSmall) },
            text = {
                Text(
                    app.diagnostics.previewEntry(name) ?: "Generated when the bundle is packed.",
                    style = LegacyTheme.typography.bodySmall,
                    modifier = Modifier.height(320.dp).width(420.dp).verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton(shape = KasaneButtonShape, onClick = { entry = null }) { Text("Back") } },
        )
    }
}

/** Interface scale: a multiplier over the detected display scale, applied to the whole window through the density. */
@Composable
private fun ScaleControl(app: DesktopApp, scale: Float) {
    var value by remember(scale) { mutableStateOf(scale) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Interface scale", style = LegacyTheme.typography.titleSmall)
            Text(
                "Ctrl + / Ctrl − to adjust · Ctrl + 0 to reset",
                style = LegacyTheme.typography.bodySmall,
                color = LegacyTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            KasaneSlider(
                value = value,
                onValueChange = { value = ((it * 20).roundToInt() / 20f) },
                valueRange = cord.kasane.desktop.MIN_UI_SCALE..cord.kasane.desktop.MAX_UI_SCALE,
                onValueChangeFinished = { app.settings.update { it.copy(uiScale = value) } },
                modifier = Modifier.weight(1f),
            )
            Text(
                "${(value * 100).roundToInt()}%",
                style = LegacyTheme.typography.labelLarge,
                textAlign = TextAlign.End,
                modifier = Modifier.width(48.dp),
            )
            TextButton(shape = KasaneButtonShape, 
                onClick = { app.settings.update { it.copy(uiScale = 1f) } },
                enabled = scale != 1f,
            ) { Text("Reset") }
        }
    }
}

/** Manual update check + download/install entry (auto-check runs daily from app start). */
@Composable
private fun UpdateRow(app: DesktopApp, state: cord.kasane.desktop.update.DesktopUpdates.State) {
    val supporting = when (state) {
        is cord.kasane.desktop.update.DesktopUpdates.State.UpToDate ->
            "Latest version: ${state.latest}"
        is cord.kasane.desktop.update.DesktopUpdates.State.Available ->
            "Update available: ${state.release.tag}" + (state.asset?.let { " · ${it.name}" } ?: "")
        is cord.kasane.desktop.update.DesktopUpdates.State.Downloading ->
            if (state.totalBytes > 0) "Downloading… ${state.doneBytes * 100 / state.totalBytes}%" else "Downloading…"
        is cord.kasane.desktop.update.DesktopUpdates.State.Installed ->
            "Installed ${state.release.tag} — restart ${cord.kasane.desktop.BuildInfo.appName} to run it."
        is cord.kasane.desktop.update.DesktopUpdates.State.Failed -> state.message
        is cord.kasane.desktop.update.DesktopUpdates.State.Checking -> "Checking for updates…"
        is cord.kasane.desktop.update.DesktopUpdates.State.Idle -> {
            val b = cord.kasane.desktop.BuildInfo.nightlyBuildNumber
            if (b > 0) "Build #$b · Check for updates" else "Check for updates"
        }
    }
    ListItem(
        headlineContent = { Text("Updates", style = LegacyTheme.typography.titleSmall) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(supporting, style = LegacyTheme.typography.bodySmall,
                    color = LegacyTheme.colorScheme.onSurfaceVariant)
                if (state is cord.kasane.desktop.update.DesktopUpdates.State.Downloading && state.totalBytes > 0)
                    LinearProgressIndicator(
                        progress = { state.doneBytes.toFloat() / state.totalBytes },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                if (state is cord.kasane.desktop.update.DesktopUpdates.State.Available) {
                    val notes = remember(state.release.changelog) { cord.kasane.music.ota.ReleaseNotes.parse(state.release.changelog) }
                    if (notes.isNotEmpty()) Box(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(top = 4.dp)) {
                        cord.kasane.ui.components.ReleaseNotesView(notes, onOpenUrl = { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(it)) } })
                    }
                    TextButton(
                        shape = KasaneButtonShape,
                        onClick = { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(state.release.htmlUrl)) } },
                        colors = ButtonDefaults.textButtonColors(contentColor = LegacyTheme.colorScheme.onSurfaceVariant),
                    ) { Text("View on GitHub") }
                }
            }
        },
        trailingContent = {
            when (state) {
                is cord.kasane.desktop.update.DesktopUpdates.State.Available ->
                    state.asset?.let { asset ->
                        KasaneButton(onClick = { app.updates.downloadAndInstall(state.release, asset) }, elevation = null) {
                            Text("Install")
                        }
                    } ?: KasaneButton(
                        onClick = { java.awt.Desktop.getDesktop().browse(java.net.URI(state.release.htmlUrl)) },
                        colors = kasaneSecondaryButtonColors(), border = kasaneSecondaryBorder(), elevation = null,
                    ) { Text("Open") }
                is cord.kasane.desktop.update.DesktopUpdates.State.Checking,
                is cord.kasane.desktop.update.DesktopUpdates.State.Downloading -> Unit
                else -> TextButton(shape = KasaneButtonShape, onClick = { app.updates.checkNow() }) { Text("Check") }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
