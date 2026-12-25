package cord.kasane.desktop.diagnostics

import cord.kasane.desktop.BuildInfo
import cord.kasane.desktop.DesktopSettings
import cord.kasane.music.diagnostics.CrashHandler
import cord.kasane.music.diagnostics.CrashStore
import cord.kasane.music.diagnostics.DiagLog
import cord.kasane.music.diagnostics.DiagnosticsBundle
import cord.kasane.music.diagnostics.DiagnosticsInfo
import cord.kasane.music.diagnostics.DiagnosticsUploadLimiter
import cord.kasane.music.diagnostics.Redactor
import cord.kasane.music.diagnostics.RotatingFileLogSink
import cord.kasane.music.diagnostics.SentryClient
import cord.kasane.music.diagnostics.SentryDsn
import cord.kasane.music.diagnostics.StdErrSink
import cord.kasane.music.diagnostics.UploadGate
import cord.kasane.music.diagnostics.collectRecentLogs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** One entry of the bundle preview shown before export/send (nightly P4 extra). */
data class BundleFilePreview(val name: String, val sizeBytes: Long)

/** State the Settings screen binds to; the UI itself is @designer's. */
data class DiagnosticsUiState(
    val diagnosticsEnabled: Boolean = false,
    /** Auto-upload of captured crash reports; only meaningful when [diagnosticsEnabled]. */
    val crashReportsEnabled: Boolean = false,
    /** P4 analytics toggle — persisted now, nothing reads it yet. */
    val analyticsEnabled: Boolean = false,
    /** Crash records captured but not yet exported/sent (≈ "crashed last run" after restart). */
    val pendingCrashes: Int = 0,
    /** A usable Sentry DSN is baked into this build or `KASANE_SENTRY_DSN` env. */
    val dsnConfigured: Boolean = false,
    /** Result of the last manual "send crash reports" action, human-readable. */
    val lastSendResult: String? = null,
)

/**
 * Desktop wiring for the shared diagnostics module: rotating file log + crash capture under
 * the `diagnosticsEnabled` opt-in, bundle export, Sentry envelope upload. With the opt-in
 * off the file sink is detached and the uploader never runs — zero network, zero files.
 * Nightly keeps its own tree because `root` is already the per-channel data dir.
 */
class DesktopDiagnostics(
    private val root: File,
    private val settings: DesktopSettings,
    private val http: OkHttpClient,
    scope: CoroutineScope,
    /** Test seam: a mock-server DSN; production resolves env/build-config. */
    internal val injectedDsn: SentryDsn? = null,
    /** Test seam: override env/build-config DSN resolution (`{ null }` = definitely no DSN). */
    internal val dsnFallback: () -> SentryDsn? = {
        SentryDsn.parse(
            System.getenv("KASANE_SENTRY_DSN")?.takeIf { it.isNotBlank() } ?: BuildInfo.sentryDsn)
    },
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    val logsDir = File(root, "logs")
    val crashesDir = File(root, "crashes")
    val info = DiagnosticsInfo(
        appName = BuildInfo.appName, version = BuildInfo.version, channel = BuildInfo.channel,
        platform = "desktop",
        osName = System.getProperty("os.name") ?: "unknown",
        osVersion = System.getProperty("os.version") ?: "unknown",
    )
    private val store = CrashStore(crashesDir)
    private val sink = RotatingFileLogSink(logsDir)
    private val limiter = DiagnosticsUploadLimiter(File(root, "diagnostics-rate.txt"), nowMs)
    private val dsn = injectedDsn ?: dsnFallback()
    val stanzaAnalytics = cord.kasane.music.diagnostics.StanzaAnalytics(
        http = http,
        scope = scope,
        platform = "desktop",
        appVersion = BuildInfo.version,
        enabled = { settings.prefs.value.analyticsEnabled },
        offlineOnly = { settings.prefs.value.offlineOnly },
        ingestUrl = {
            System.getenv("KASANE_STANZA_INGEST_URL")?.takeIf { it.isNotBlank() }
                ?: BuildInfo.stanzaIngestUrl.takeIf { it.isNotBlank() }
        },
        allowLocalHttp = !System.getenv("KASANE_STANZA_INGEST_URL").isNullOrBlank(),
        nowMs = nowMs,
    )

    private val _uiState = MutableStateFlow(DiagnosticsUiState())
    val uiState: StateFlow<DiagnosticsUiState> = _uiState.asStateFlow()

    init {
        DiagLog.install(StdErrSink)
        scope.launch {
            settings.prefs.collect { p ->
                enabled.set(p.diagnosticsEnabled)
                if (p.diagnosticsEnabled) DiagLog.install(sink) else DiagLog.uninstall(sink)
                if (!p.analyticsEnabled) stanzaAnalytics.clear()
                refresh(p.diagnosticsEnabled, p.crashReportsEnabled, p.analyticsEnabled)
            }
        }
        installCrashHandler()
        installPlaybackSink(scope)
        val p = settings.prefs.value
        if (p.diagnosticsEnabled && p.crashReportsEnabled) sendPending()
    }

    /**
     * Non-fatal playback errors → GlitchTip. Consent is re-read per event: the toggle is the
     * upload gate, the reporter object itself is consent-agnostic. Upload runs off the playback
     * thread; failures drop silently — the local log line is the guaranteed artifact.
     */
    private fun installPlaybackSink(scope: CoroutineScope) {
        cord.kasane.music.diagnostics.PlaybackErrorReporter.sink = { error ->
            if (settings.prefs.value.diagnosticsEnabled && settings.prefs.value.crashReportsEnabled) {
                val client = dsn?.let { SentryClient(http, it) }
                if (client != null && limiter.allowNonFatalError("${error.stage.key}:${error.message.take(80)}")) {
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        client.sendError(
                            type = "PlaybackError",
                            message = error.message,
                            tags = mapOf("stage" to error.stage.key, "track_id" to error.trackId),
                            app = info,
                        )
                    }
                }
            }
        }
    }

    private fun refresh(diag: Boolean, crashReports: Boolean, analytics: Boolean) {
        _uiState.value = DiagnosticsUiState(diag, crashReports, analytics, store.pendingCount(), dsn != null,
            _uiState.value.lastSendResult)
    }

    fun setDiagnosticsEnabled(on: Boolean) = settings.update { it.copy(diagnosticsEnabled = on) }
    fun setCrashReportsEnabled(on: Boolean) = settings.update { it.copy(crashReportsEnabled = on) }
    fun setAnalyticsEnabled(on: Boolean) {
        if (!on) stanzaAnalytics.clear()
        settings.update { it.copy(analyticsEnabled = on) }
    }

    fun recordTrackPlay(track: cord.kasane.music.model.Track) = stanzaAnalytics.recordPlay(track)

    fun recordLyricsResolution(
        track: cord.kasane.music.model.Track,
        resolution: cord.kasane.music.lyrics.LyricsResolution,
    ) = stanzaAnalytics.recordLyrics(track, resolution)

    /** Wipes every local diagnostic artifact: log files, crash records (pending and sent).
     *  Sends are synchronous, so there is no upload queue beyond files on disk. */
    fun deleteAll() {
        store.deleteAll()
        logsDir.listFiles { f -> f.name.startsWith("kasane.log") }?.forEach { it.delete() }
        refresh(settings.prefs.value.diagnosticsEnabled, settings.prefs.value.crashReportsEnabled,
            settings.prefs.value.analyticsEnabled)
    }

    /** `diagnostics-<ts>.zip` next to the data dir; every text entry is redacted on write. */
    fun exportBundle(destDir: File): File {
        val dest = File(destDir, "diagnostics-${System.currentTimeMillis()}.zip")
        return DiagnosticsBundle.export(dest, info, logsDir, crashesDir, File(root, "settings.json"))
    }

    /** Files the bundle would contain right now — for the pre-send preview UI. */
    fun bundlePreview(): List<BundleFilePreview> = buildList {
        logsDir.listFiles { f -> f.isFile && f.name.endsWith(".log") }?.sortedBy { it.name }
            ?.forEach { add(BundleFilePreview("logs/${it.name}", it.length())) }
        crashesDir.listFiles { f -> f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".sent")) }?.sortedBy { it.name }
            ?.forEach { add(BundleFilePreview("crashes/${it.name}", it.length())) }
        File(root, "settings.json").takeIf { it.isFile }
            ?.let { add(BundleFilePreview("settings-redacted.json", it.length())) }
        add(BundleFilePreview("manifest.json", -1))
    }

    /** Redacted content of one previewed entry — what the tester sees is exactly what ships. */
    fun previewEntry(name: String): String? {
        val file = when {
            name.startsWith("logs/") -> File(logsDir, name.removePrefix("logs/"))
            name.startsWith("crashes/") -> File(crashesDir, name.removePrefix("crashes/"))
            name == "settings-redacted.json" -> File(root, "settings.json")
            else -> null
        }?.takeIf { it.isFile } ?: return null
        return Redactor.redact(file.readText())
    }

    /** Upload pending crash records to Sentry when the opt-in is on and a DSN exists. */
    fun sendPending() {
        if (!settings.prefs.value.diagnosticsEnabled) return
        val client = dsn?.let { SentryClient(http, it) }
            ?: run { _uiState.value = _uiState.value.copy(lastSendResult = "no DSN configured"); return }
        var sent = 0
        for (crash in store.pending()) {
            // Consent is re-read per record: toggling diagnostics off mid-flight drops the
            // rest of the queue on the spot — no retry, no further outbound calls.
            if (!settings.prefs.value.diagnosticsEnabled) break
            if (client.send(crash)) { store.markSent(crash.id); sent++ }
        }
        _uiState.value = _uiState.value.copy(
            pendingCrashes = store.pendingCount(),
            lastSendResult = "sent $sent crash report(s)",
        )
    }

    /** Upload recent redacted logs to GlitchTip with client-side rate limiting. */
    fun sendLogs(): Boolean {
        if (!settings.prefs.value.diagnosticsEnabled) {
            _uiState.value = _uiState.value.copy(lastSendResult = "diagnostics disabled")
            return false
        }
        val client = dsn?.let { SentryClient(http, it) }
            ?: run {
                _uiState.value = _uiState.value.copy(lastSendResult = "no DSN configured")
                return false
            }
        when (val gate = limiter.checkLogUpload()) {
            is UploadGate.RateLimited -> {
                _uiState.value = _uiState.value.copy(
                    lastSendResult = "rate limited — try again in ${DiagnosticsUploadLimiter.formatWait(gate.retryAfterMs)}"
                )
                return false
            }
            UploadGate.Allowed -> Unit
        }
        val logs = collectRecentLogs(logsDir) ?: run {
            _uiState.value = _uiState.value.copy(lastSendResult = "no logs collected yet")
            return false
        }
        return if (client.sendLogs(logs, info)) {
            limiter.recordLogUploadSuccess()
            _uiState.value = _uiState.value.copy(lastSendResult = "logs sent to GlitchTip")
            true
        } else {
            limiter.recordLogUploadFailure()
            _uiState.value = _uiState.value.copy(lastSendResult = "failed to upload logs")
            false
        }
    }

    private fun installCrashHandler() {
        enabled.set(settings.prefs.value.diagnosticsEnabled)
        CrashHandler.install(CrashStore(crashesDir), info, enabled::get)
    }

    companion object {
        /** Live gate the early handler reads before `DesktopApp` exists. */
        private val enabled = AtomicBoolean(false)

        /**
         * Call from `main()` before `runUi`: installs the uncaught-exception handler so even a
         * crash during Compose application init lands a crash file. Reads `settings.json`
         * directly; `DesktopDiagnostics` keeps the gate in sync with the flow afterwards.
         */
        fun installEarly(root: File, preloadedSettings: DesktopSettings? = null) {
            val prefs = runCatching { (preloadedSettings ?: DesktopSettings(File(root, "settings.json"))).prefs.value }.getOrNull()
            enabled.set(prefs?.diagnosticsEnabled == true)
            val info = DiagnosticsInfo(
                appName = BuildInfo.appName, version = BuildInfo.version, channel = BuildInfo.channel,
                platform = "desktop",
                osName = System.getProperty("os.name") ?: "unknown",
                osVersion = System.getProperty("os.version") ?: "unknown",
            )
            CrashHandler.install(CrashStore(File(root, "crashes")), info, enabled::get)
            // Nightly testers get verbose logs — same rule the Android client applies.
            if (BuildInfo.isNightly) DiagLog.minLevel = cord.kasane.music.diagnostics.DiagLevel.DEBUG
        }
    }
}
