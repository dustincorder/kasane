package cord.kasane.music.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import cord.kasane.music.BuildConfig
import cord.kasane.music.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Mirrors the desktop contract; the Settings UI is @designer's. */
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

/** One entry of the bundle preview shown before export/send (nightly P4 extra). */
data class BundleFilePreview(val name: String, val sizeBytes: Long)

/** DiagLog → Logcat. Always attached: the file sink is the opt-in part, not Logcat. */
class AndroidLogSink : DiagSink {
    override fun log(level: DiagLevel, tag: String, message: String, throwable: Throwable?) {
        val t = "Kasane:$tag"
        when (level) {
            DiagLevel.DEBUG -> android.util.Log.d(t, message, throwable)
            DiagLevel.INFO -> android.util.Log.i(t, message, throwable)
            DiagLevel.WARN -> android.util.Log.w(t, message, throwable)
            DiagLevel.ERROR -> android.util.Log.e(t, message, throwable)
        }
    }
}

/**
 * Android wiring for the shared diagnostics module: rotating file log + crash capture under
 * the `diagnosticsEnabled` opt-in, zip bundle export via share intent, Sentry envelope upload.
 * With the opt-in off the file sink is detached and the uploader never runs — zero network,
 * zero files. Nightly gets its own tree automatically (separate appId → separate filesDir)
 * and verbose logging (`DiagLevel.DEBUG`) comes from the nightly update channel.
 */
class AndroidDiagnostics(
    private val context: Context,
    private val settings: AppSettings,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    /** Test seam: a mock-server DSN; production resolves env/BuildConfig. */
    internal val injectedDsn: SentryDsn? = null,
    /** Test seam: override env/BuildConfig DSN resolution (`{ null }` = definitely no DSN). */
    internal val dsnFallback: () -> SentryDsn? = {
        SentryDsn.parse(
            System.getenv("KASANE_SENTRY_DSN")?.takeIf { it.isNotBlank() } ?: BuildConfig.SENTRY_DSN)
    },
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val root = context.filesDir
    val logsDir = File(root, "logs")
    val crashesDir = File(root, "crashes")
    val info = diagnosticsInfo()
    private val store = CrashStore(crashesDir)
    private val fileSink = RotatingFileLogSink(logsDir)
    private val limiter = DiagnosticsUploadLimiter(File(root, "diagnostics-rate.txt"), nowMs)
    private val dsn = injectedDsn ?: dsnFallback()
    val stanzaAnalytics = StanzaAnalytics(
        http = http,
        scope = scope,
        platform = "android",
        appVersion = BuildConfig.VERSION_NAME,
        enabled = { settings.analyticsEnabled.value },
        offlineOnly = { settings.offlineOnly.value },
        ingestUrl = {
            System.getenv("KASANE_STANZA_INGEST_URL")?.takeIf { it.isNotBlank() }
                ?: BuildConfig.STANZA_INGEST_URL.takeIf { it.isNotBlank() }
        },
        allowLocalHttp = BuildConfig.DEBUG,
        nowMs = nowMs,
    )

    private val _uiState = MutableStateFlow(DiagnosticsUiState())
    val uiState: StateFlow<DiagnosticsUiState> = _uiState.asStateFlow()

    init {
        DiagLog.install(AndroidLogSink())
        scope.launch {
            settings.diagnosticsEnabled.collect { on ->
                enabled.set(on)
                if (on) DiagLog.install(fileSink) else DiagLog.uninstall(fileSink)
                refresh()
            }
        }
        scope.launch {
            settings.analyticsEnabled.collect {
                if (!it) stanzaAnalytics.clear()
                refresh()
            }
        }
        scope.launch { settings.crashReportsEnabled.collect { refresh() } }
        installCrashHandler()
        installPlaybackSink()
        if (settings.diagnosticsEnabled.value && settings.crashReportsEnabled.value)
            scope.launch(Dispatchers.IO) { sendPending() }
    }

    /** Non-fatal playback errors → GlitchTip; consent re-read per event, drops silent on failure —
     *  the rotating-log line is the guaranteed artifact. */
    private fun installPlaybackSink() {
        cord.kasane.music.diagnostics.PlaybackErrorReporter.sink = { error ->
            if (settings.diagnosticsEnabled.value && settings.crashReportsEnabled.value) {
                val client = dsn?.let { SentryClient(http, it) }
                if (client != null && limiter.allowNonFatalError("${error.stage.key}:${error.message.take(80)}")) {
                    scope.launch(Dispatchers.IO) {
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

    private fun refresh() {
        _uiState.value = DiagnosticsUiState(
            settings.diagnosticsEnabled.value, settings.crashReportsEnabled.value,
            settings.analyticsEnabled.value, store.pendingCount(), dsn != null,
            _uiState.value.lastSendResult)
    }

    fun setDiagnosticsEnabled(on: Boolean) = settings.setDiagnosticsEnabled(on)
    fun setCrashReportsEnabled(on: Boolean) = settings.setCrashReportsEnabled(on)
    fun setAnalyticsEnabled(on: Boolean) {
        if (!on) stanzaAnalytics.clear()
        settings.setAnalyticsEnabled(on)
    }

    fun recordTrackPlay(track: cord.kasane.music.model.Track) = stanzaAnalytics.recordPlay(track)

    fun recordLyricsResolution(
        track: cord.kasane.music.model.Track,
        resolution: cord.kasane.music.lyrics.LyricsResolution,
    ) = stanzaAnalytics.recordLyrics(track, resolution)

    /** `diagnostics-<ts>.zip` under `cacheDir/diagnostics` (FileProvider-exposed). Every text entry is redacted on write. */
    fun exportBundle(): File {
        val dest = File(context.cacheDir, "diagnostics/diagnostics-${System.currentTimeMillis()}.zip")
        return DiagnosticsBundle.export(dest, info, logsDir, crashesDir, sharedPrefsFile())
    }

    /** Files the bundle would contain right now — for the pre-send preview UI. */
    fun bundlePreview(): List<BundleFilePreview> = buildList {
        logsDir.listFiles { f -> f.isFile && f.name.endsWith(".log") }?.sortedBy { it.name }
            ?.forEach { add(BundleFilePreview("logs/${it.name}", it.length())) }
        crashesDir.listFiles { f -> f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".sent")) }?.sortedBy { it.name }
            ?.forEach { add(BundleFilePreview("crashes/${it.name}", it.length())) }
        sharedPrefsFile()?.takeIf { it.isFile }?.let { add(BundleFilePreview("settings-redacted.json", it.length())) }
        add(BundleFilePreview("manifest.json", -1))
    }

    /** Redacted content of one previewed entry — what the tester sees is exactly what ships. */
    fun previewEntry(name: String): String? {
        val file = when {
            name.startsWith("logs/") -> File(logsDir, name.removePrefix("logs/"))
            name.startsWith("crashes/") -> File(crashesDir, name.removePrefix("crashes/"))
            name == "settings-redacted.json" -> sharedPrefsFile()
            else -> null
        }?.takeIf { it.isFile } ?: return null
        return Redactor.redact(file.readText())
    }

    /** Manual export channel: works with the opt-in OFF — testers' fallback when nothing was ever collected. */
    fun exportShareIntent(): Intent {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", exportBundle())
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Kasane diagnostics ${info.version} (${info.channel})")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Wipes every local diagnostic artifact: log files, crash records (pending and sent).
     *  Sends are synchronous, so there is no upload queue beyond files on disk. */
    fun deleteAll() {
        store.deleteAll()
        logsDir.listFiles { f -> f.name.startsWith("kasane.log") }?.forEach { it.delete() }
        refresh()
    }

    /** Upload pending crash records to Sentry when the opt-in is on and a DSN exists. */
    fun sendPending() {
        if (!settings.diagnosticsEnabled.value) return
        val client = dsn?.let { SentryClient(http, it) }
            ?: run {
                _uiState.value = _uiState.value.copy(
                    pendingCrashes = store.pendingCount(), lastSendResult = "no DSN configured")
                return
            }
        var sent = 0
        for (crash in store.pending()) {
            // Consent is re-read per record: toggling diagnostics off mid-flight drops the
            // rest of the queue on the spot — no retry, no further outbound calls.
            if (!settings.diagnosticsEnabled.value) break
            if (client.send(crash)) { store.markSent(crash.id); sent++ }
        }
        _uiState.value = _uiState.value.copy(
            pendingCrashes = store.pendingCount(),
            lastSendResult = "sent $sent crash report(s)",
        )
    }

    /** Upload recent redacted logs to GlitchTip with client-side rate limiting. */
    fun sendLogs(): Boolean {
        if (!settings.diagnosticsEnabled.value) {
            _uiState.value = _uiState.value.copy(lastSendResult = "diagnostics disabled")
            return false
        }
        val client = dsn?.let { SentryClient(http, it) }
            ?: run {
                _uiState.value = _uiState.value.copy(
                    pendingCrashes = store.pendingCount(), lastSendResult = "no DSN configured")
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
        enabled.set(settings.diagnosticsEnabled.value)
        CrashHandler.install(CrashStore(crashesDir), info, enabled::get)
    }

    private fun sharedPrefsFile(): File? =
        File(context.applicationInfo.dataDir, "shared_prefs/kasane_settings.xml").takeIf { it.isFile }

    companion object {
        /** Live gate the early handler reads before the Application finishes onCreate. */
        private val enabled = AtomicBoolean(false)
        internal fun traceEnabled() = enabled.get()

        fun diagnosticsInfo() = DiagnosticsInfo(
            appName = "Kasane", version = BuildConfig.VERSION_NAME, channel = BuildConfig.UPDATE_CHANNEL,
            platform = "android", osName = "Android",
            osVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        )

        /**
         * Call as the first line of `Application.onCreate` (also covers PlaybackService — same
         * process): installs the uncaught-exception handler so even a crash during service or
         * provider init lands a crash file. Reads SharedPreferences directly; verbose level
         * follows the nightly channel.
         */
        fun installEarly(context: Context) {
            val on = runCatching {
                context.getSharedPreferences("kasane_settings", Context.MODE_PRIVATE)
                    .getBoolean(AppSettings.DIAGNOSTICS_ENABLED, false)
            }.getOrDefault(false)
            enabled.set(on)
            if (BuildConfig.UPDATE_CHANNEL == "nightly") DiagLog.minLevel = DiagLevel.DEBUG
            CrashHandler.install(CrashStore(File(context.filesDir, "crashes")), diagnosticsInfo(), enabled::get)
        }
    }
}
