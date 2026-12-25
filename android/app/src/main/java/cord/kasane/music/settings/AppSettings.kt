package cord.kasane.music.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StorageLocation(val key: String) {
    INTERNAL("internal"), EXTERNAL("external");
    companion object { fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: INTERNAL }
}

typealias ThemeMode = cord.kasane.ui.settings.ThemeMode
typealias AccentSource = cord.kasane.ui.settings.AccentSource
typealias MonetStyle = cord.kasane.ui.settings.MonetStyle

/** Device-local preferences. Nothing here is synced or exported with account data. */
class AppSettings(context: Context) : cord.kasane.music.auth.SessionModeStore {
    private val prefs = context.applicationContext.getSharedPreferences("kasane_settings", Context.MODE_PRIVATE)

    private val mode = MutableStateFlow(ThemeMode.fromKey(prefs.getString(THEME_MODE, null)))
    private val accent = MutableStateFlow(
        // Dynamic colour is the default. A user who explicitly turned it off in the earlier build keeps a manual accent.
        if (prefs.contains(DYNAMIC_COLOR) && !prefs.getBoolean(DYNAMIC_COLOR, true)) AccentSource.MANUAL
        else AccentSource.fromKey(prefs.getString(ACCENT_SOURCE, null)))
    private val accentArgb = MutableStateFlow(prefs.getInt(ACCENT_COLOR, DEFAULT_ACCENT))
    private val monet = MutableStateFlow(MonetStyle.fromKey(prefs.getString(MONET_STYLE, null)))
    private val surfaceTint = MutableStateFlow(prefs.getBoolean(TINT_SURFACES, false))
    private val amoled = MutableStateFlow(prefs.getBoolean(PURE_BLACK, false))
    private val offline = MutableStateFlow(prefs.getBoolean(OFFLINE_ONLY, false))
    private val libLayout = MutableStateFlow(cord.kasane.ui.library.LibraryLayout.fromKey(prefs.getString(LIBRARY_LAYOUT, null)))
    private val cacheOn = MutableStateFlow(prefs.getBoolean(CACHE_ENABLED, true))
    private val cacheLimit = MutableStateFlow(prefs.getInt(CACHE_LIMIT_MB, DEFAULT_CACHE_MB).coerceIn(MIN_CACHE_MB, MAX_CACHE_MB))
    private val location = MutableStateFlow(StorageLocation.fromKey(prefs.getString(CACHE_LOCATION, null)))
    private val wifiOnly = MutableStateFlow(prefs.getBoolean(WIFI_ONLY_DOWNLOADS, true))
    private val consent = MutableStateFlow(prefs.getBoolean(OFFLINE_NOTICE_ACCEPTED, false))
    private val connect = MutableStateFlow(prefs.getBoolean(CONNECT_ENABLED, true))
    private val historyOn = MutableStateFlow(prefs.getBoolean(SAVE_HISTORY, true))
    private val guestHistoryOn = MutableStateFlow(prefs.getBoolean(GUEST_SAVE_HISTORY, false))
    private val enrichMeta = MutableStateFlow(prefs.getBoolean(ENRICH_METADATA, true))
    private val autoplay = MutableStateFlow(
        if (prefs.contains(AUTOPLAY)) prefs.getBoolean(AUTOPLAY, true)
        // Legacy home of the setting — migrate the value, do not reset user preference.
        else context.applicationContext.getSharedPreferences("playback", Context.MODE_PRIVATE).getBoolean("autoplay", true))

    val themeMode: StateFlow<ThemeMode> = mode.asStateFlow()
    val accentSource: StateFlow<AccentSource> = accent.asStateFlow()
    val accentColor: StateFlow<Int> = accentArgb.asStateFlow()
    val monetStyle: StateFlow<MonetStyle> = monet.asStateFlow()
    val tintSurfaces: StateFlow<Boolean> = surfaceTint.asStateFlow()
    val pureBlack: StateFlow<Boolean> = amoled.asStateFlow()
    val offlineOnly: StateFlow<Boolean> = offline.asStateFlow()
    /** List or grid for the Library collections. */
    val libraryLayout: StateFlow<cord.kasane.ui.library.LibraryLayout> = libLayout.asStateFlow()
    val cacheEnabled: StateFlow<Boolean> = cacheOn.asStateFlow()
    val cacheLimitMb: StateFlow<Int> = cacheLimit.asStateFlow()
    val cacheLocation: StateFlow<StorageLocation> = location.asStateFlow()
    val wifiOnlyDownloads: StateFlow<Boolean> = wifiOnly.asStateFlow()
    val offlineNoticeAccepted: StateFlow<Boolean> = consent.asStateFlow()
    /** LAN remote control and playback handoff (Kasane Connect). */
    val connectEnabled: StateFlow<Boolean> = connect.asStateFlow()
    private val onboarded = MutableStateFlow(prefs.getBoolean(ONBOARDING_DONE, false))
    /** The first-run welcome flow has been completed or skipped. */
    val onboardingDone: StateFlow<Boolean> = onboarded.asStateFlow()
    /** Signed-in history recording (shown under Data & privacy). */
    val saveListeningHistory: StateFlow<Boolean> = historyOn.asStateFlow()
    /** Guest history is opt-in and never merged with the account's entries. */
    val guestSaveHistory: StateFlow<Boolean> = guestHistoryOn.asStateFlow()

    fun historyRecordingEnabled(signedIn: Boolean) = if (signedIn) historyOn.value else guestHistoryOn.value
    /** MusicBrainz/CAA enrichment for saved tracks (official cover, release date, genre). */
    val enrichMetadata: StateFlow<Boolean> = enrichMeta.asStateFlow()
    /** Radio fill for single songs and continuation after collections. */
    val autoplayFlow: StateFlow<Boolean> = autoplay.asStateFlow()

    private val eq = MutableStateFlow(runCatching {
        kotlinx.serialization.json.Json.decodeFromString<cord.kasane.music.audio.EqualizerSettings>(
            prefs.getString("equalizer", null) ?: "{}")
    }.getOrDefault(cord.kasane.music.audio.EqualizerSettings()).sanitized())
    val equalizer: StateFlow<cord.kasane.music.audio.EqualizerSettings> = eq.asStateFlow()
    fun setEqualizer(value: cord.kasane.music.audio.EqualizerSettings) {
        val safe = value.sanitized()
        prefs.edit().putString("equalizer", kotlinx.serialization.json.Json.encodeToString(
            cord.kasane.music.audio.EqualizerSettings.serializer(), safe)).apply()
        eq.value = safe
    }

    private val nonMusic = MutableStateFlow(prefs.getBoolean("skip_non_music", true))
    val skipNonMusic = nonMusic.asStateFlow()
    fun setSkipNonMusic(value: Boolean) { prefs.edit().putBoolean("skip_non_music", value).apply(); nonMusic.value = value }
    private val silenceSkip = MutableStateFlow(prefs.getBoolean("skip_silence", true))
    val skipSilence = silenceSkip.asStateFlow()
    fun setSkipSilence(value: Boolean) { prefs.edit().putBoolean("skip_silence", value).apply(); silenceSkip.value = value }

    private val eqPresets = MutableStateFlow(runCatching {
        cord.kasane.music.audio.EqualizerPresets.decode(prefs.getString("equalizer_presets", null) ?: "")
    }.getOrDefault(emptyList()))
    val equalizerPresets = eqPresets.asStateFlow()
    fun setEqualizerPresets(value: List<cord.kasane.music.audio.SavedEqualizerPreset>) {
        val safe = cord.kasane.music.audio.EqualizerPresets.validate(value)
        prefs.edit().putString("equalizer_presets", cord.kasane.music.audio.EqualizerPresets.encode(safe)).apply()
        eqPresets.value = safe
    }

    private val scrobble = MutableStateFlow(readScrobbleConfig())
    /** Scrobbling target + credentials (device-local prefs; secrets never logged or exported). */
    val scrobbleConfig: StateFlow<cord.kasane.music.scrobble.ScrobbleConfig> = scrobble.asStateFlow()

    private val proxy = MutableStateFlow(readProxyConfig())
    /** Per-app HTTP / SOCKS5 proxy (device-local prefs; credentials never exported or logged). */
    val proxyConfig: StateFlow<cord.kasane.music.network.ProxyConfig> = proxy.asStateFlow()

    private fun readProxyConfig(): cord.kasane.music.network.ProxyConfig = runCatching {
        val raw = prefs.getString(PROXY_CONFIG, null) ?: return@runCatching cord.kasane.music.network.ProxyConfig()
        kotlinx.serialization.json.Json.decodeFromString<cord.kasane.music.network.ProxyConfig>(raw).sanitized()
    }.getOrDefault(cord.kasane.music.network.ProxyConfig())

    fun setProxyConfig(config: cord.kasane.music.network.ProxyConfig) {
        val safe = config.sanitized()
        prefs.edit().putString(
            PROXY_CONFIG,
            kotlinx.serialization.json.Json.encodeToString(cord.kasane.music.network.ProxyConfig.serializer(), safe),
        ).apply()
        proxy.value = safe
    }

    private fun readScrobbleConfig() = cord.kasane.music.scrobble.ScrobbleConfig(
        service = cord.kasane.music.scrobble.ScrobbleService.fromKey(prefs.getString(SCROBBLE_SERVICE, null)),
        lastfmApiKey = prefs.getString(LASTFM_API_KEY, null).orEmpty(),
        lastfmApiSecret = prefs.getString(LASTFM_API_SECRET, null).orEmpty(),
        lastfmSessionKey = prefs.getString(LASTFM_SESSION_KEY, null).orEmpty(),
        listenBrainzToken = prefs.getString(LISTENBRAINZ_TOKEN, null).orEmpty(),
        customUrl = prefs.getString(CUSTOM_SCROBBLE_URL, null).orEmpty(),
        customType = prefs.getString(CUSTOM_SCROBBLE_TYPE, null) ?: "listenbrainz",
        customToken = prefs.getString(CUSTOM_SCROBBLE_TOKEN, null).orEmpty(),
        enabled = prefs.getBoolean(SCROBBLE_ENABLED, true))

    fun setScrobbleConfig(config: cord.kasane.music.scrobble.ScrobbleConfig) {
        prefs.edit()
            .putString(SCROBBLE_SERVICE, config.service.key)
            .putString(LASTFM_API_KEY, config.lastfmApiKey)
            .putString(LASTFM_API_SECRET, config.lastfmApiSecret)
            .putString(LASTFM_SESSION_KEY, config.lastfmSessionKey)
            .putString(LISTENBRAINZ_TOKEN, config.listenBrainzToken)
            .putString(CUSTOM_SCROBBLE_URL, config.customUrl)
            .putString(CUSTOM_SCROBBLE_TYPE, config.customType)
            .putString(CUSTOM_SCROBBLE_TOKEN, config.customToken)
            .putBoolean(SCROBBLE_ENABLED, config.enabled)
            .apply()
        scrobble.value = config
    }
    fun setScrobbleService(service: cord.kasane.music.scrobble.ScrobbleService) =
        setScrobbleConfig(scrobble.value.copy(service = service))

    private val diagnostics = MutableStateFlow(prefs.getBoolean(DIAGNOSTICS_ENABLED, false))
    private val crashReports = MutableStateFlow(prefs.getBoolean(CRASH_REPORTS_ENABLED, false))
    private val analytics = MutableStateFlow(prefs.getBoolean(ANALYTICS_ENABLED, false))
    /** Diagnostics opt-in: file logging + crash capture + uploads. Default OFF — nothing is collected until enabled. */
    val diagnosticsEnabled: StateFlow<Boolean> = diagnostics.asStateFlow()
    /** Auto-upload of captured crash reports; only meaningful when diagnostics are on. */
    val crashReportsEnabled: StateFlow<Boolean> = crashReports.asStateFlow()
    /** P4 analytics opt-in — persisted now, nothing reads it yet. */
    val analyticsEnabled: StateFlow<Boolean> = analytics.asStateFlow()
    fun setDiagnosticsEnabled(value: Boolean) { prefs.edit().putBoolean(DIAGNOSTICS_ENABLED, value).apply(); diagnostics.value = value }
    fun setCrashReportsEnabled(value: Boolean) { prefs.edit().putBoolean(CRASH_REPORTS_ENABLED, value).apply(); crashReports.value = value }
    fun setAnalyticsEnabled(value: Boolean) { prefs.edit().putBoolean(ANALYTICS_ENABLED, value).apply(); analytics.value = value }

    fun setThemeMode(value: ThemeMode) { prefs.edit().putString(THEME_MODE, value.key).apply(); mode.value = value }
    fun setAccentSource(value: AccentSource) { prefs.edit().putString(ACCENT_SOURCE, value.key).remove(DYNAMIC_COLOR).apply(); accent.value = value }
    fun setAccentColor(argb: Int) {
        prefs.edit().putInt(ACCENT_COLOR, argb).putString(ACCENT_SOURCE, AccentSource.MANUAL.key).remove(DYNAMIC_COLOR).apply()
        accentArgb.value = argb; accent.value = AccentSource.MANUAL
    }
    fun setMonetStyle(value: MonetStyle) { prefs.edit().putString(MONET_STYLE, value.key).apply(); monet.value = value }
    fun setTintSurfaces(value: Boolean) { prefs.edit().putBoolean(TINT_SURFACES, value).apply(); surfaceTint.value = value }
    fun setPureBlack(value: Boolean) { prefs.edit().putBoolean(PURE_BLACK, value).apply(); amoled.value = value }
    fun setLibraryLayout(value: cord.kasane.ui.library.LibraryLayout) { prefs.edit().putString(LIBRARY_LAYOUT, value.key).apply(); libLayout.value = value }
    fun setOfflineOnly(value: Boolean) { prefs.edit().putBoolean(OFFLINE_ONLY, value).apply(); offline.value = value }
    fun setCacheEnabled(value: Boolean) { prefs.edit().putBoolean(CACHE_ENABLED, value).apply(); cacheOn.value = value }
    fun setCacheLimitMb(value: Int) {
        val clamped = value.coerceIn(MIN_CACHE_MB, MAX_CACHE_MB)
        prefs.edit().putInt(CACHE_LIMIT_MB, clamped).apply(); cacheLimit.value = clamped
    }
    fun setWifiOnlyDownloads(value: Boolean) { prefs.edit().putBoolean(WIFI_ONLY_DOWNLOADS, value).apply(); wifiOnly.value = value }
    fun acceptOfflineNotice() { prefs.edit().putBoolean(OFFLINE_NOTICE_ACCEPTED, true).apply(); consent.value = true }
    fun setConnectEnabled(value: Boolean) { prefs.edit().putBoolean(CONNECT_ENABLED, value).apply(); connect.value = value }
    fun completeOnboarding() { prefs.edit().putBoolean(ONBOARDING_DONE, true).apply(); onboarded.value = true }
    fun setCacheLocation(value: StorageLocation) { prefs.edit().putString(CACHE_LOCATION, value.key).apply(); location.value = value }
    fun setSaveListeningHistory(value: Boolean) { prefs.edit().putBoolean(SAVE_HISTORY, value).apply(); historyOn.value = value }
    fun setGuestSaveHistory(value: Boolean) { prefs.edit().putBoolean(GUEST_SAVE_HISTORY, value).apply(); guestHistoryOn.value = value }
    fun setEnrichMetadata(value: Boolean) { prefs.edit().putBoolean(ENRICH_METADATA, value).apply(); enrichMeta.value = value }
    private val radioPreferAudioFlow = MutableStateFlow(prefs.getBoolean(RADIO_PREFER_AUDIO, false))
    val radioPreferAudioTracks: StateFlow<Boolean> = radioPreferAudioFlow.asStateFlow()
    fun setRadioPreferAudioTracks(value: Boolean) { prefs.edit().putBoolean(RADIO_PREFER_AUDIO, value).apply(); radioPreferAudioFlow.value = value }

    fun setAutoplay(value: Boolean) { prefs.edit().putBoolean(AUTOPLAY, value).apply(); autoplay.value = value }

    private val mixModeFlow = MutableStateFlow(prefs.getString(MIX_MODE, null)
        ?.let { runCatching { cord.kasane.music.automix.MixMode.valueOf(it) }.getOrNull() }
        ?: cord.kasane.music.automix.MixMode.OFF)
    private val mixCrossfadeFlow = MutableStateFlow(prefs.getFloat(MIX_CROSSFADE_SEC, 8f).toDouble())
    private val mixAggressionFlow = MutableStateFlow(prefs.getString(MIX_AGGRESSION, null)
        ?.let { runCatching { cord.kasane.music.automix.MixAggression.valueOf(it) }.getOrNull() }
        ?: cord.kasane.music.automix.MixAggression.BALANCED)
    private val mixOnlineFlow = MutableStateFlow(prefs.getBoolean(MIX_ONLINE, true))
    private val mixStrictnessFlow = MutableStateFlow(prefs.getString(MIX_STRICTNESS, null)
        ?.let { runCatching { cord.kasane.music.automix.MoodStrictness.valueOf(it) }.getOrNull() }
        ?: cord.kasane.music.automix.MoodStrictness.BALANCED)
    private val mixVibeFlow = MutableStateFlow(prefs.getString(MIX_VIBE, null)
        ?.let { runCatching { cord.kasane.music.automix.SmartMixVibe.valueOf(it) }.getOrNull() }
        ?: cord.kasane.music.automix.SmartMixVibe.AUTO)

    /** Automix modes (spec §4): Off/Gapless/Crossfade/Automix/Smart Mix. */
    val automixMode: StateFlow<cord.kasane.music.automix.MixMode> = mixModeFlow.asStateFlow()
    val automixCrossfadeSec: StateFlow<Double> = mixCrossfadeFlow.asStateFlow()
    val automixAggression: StateFlow<cord.kasane.music.automix.MixAggression> = mixAggressionFlow.asStateFlow()
    val automixOnlineCandidates: StateFlow<Boolean> = mixOnlineFlow.asStateFlow()

    fun setAutomixMode(value: cord.kasane.music.automix.MixMode) { prefs.edit().putString(MIX_MODE, value.name).apply(); mixModeFlow.value = value }
    fun setAutomixCrossfadeSec(value: Double) { prefs.edit().putFloat(MIX_CROSSFADE_SEC, value.toFloat()).apply(); mixCrossfadeFlow.value = value }
    fun setAutomixAggression(value: cord.kasane.music.automix.MixAggression) { prefs.edit().putString(MIX_AGGRESSION, value.name).apply(); mixAggressionFlow.value = value }
    fun setAutomixOnlineCandidates(value: Boolean) { prefs.edit().putBoolean(MIX_ONLINE, value).apply(); mixOnlineFlow.value = value }

    val automixMoodStrictness: StateFlow<cord.kasane.music.automix.MoodStrictness> = mixStrictnessFlow.asStateFlow()
    fun setAutomixMoodStrictness(value: cord.kasane.music.automix.MoodStrictness) { prefs.edit().putString(MIX_STRICTNESS, value.name).apply(); mixStrictnessFlow.value = value }

    val automixVibe: StateFlow<cord.kasane.music.automix.SmartMixVibe> = mixVibeFlow.asStateFlow()
    fun setAutomixVibe(value: cord.kasane.music.automix.SmartMixVibe) { prefs.edit().putString(MIX_VIBE, value.name).apply(); mixVibeFlow.value = value }

    /** The assembled engine settings snapshot — one read, consistent across all five knobs. */
    fun automixSettings() = cord.kasane.music.automix.AutomixSettings(
        mode = mixModeFlow.value, crossfadeSec = mixCrossfadeFlow.value,
        aggression = mixAggressionFlow.value, onlineCandidates = mixOnlineFlow.value,
        moodStrictness = mixStrictnessFlow.value, vibe = mixVibeFlow.value)

    fun applyAutomixSettings(cfg: cord.kasane.music.automix.AutomixSettings) {
        setAutomixMode(cfg.mode)
        setAutomixCrossfadeSec(cfg.crossfadeSec)
        setAutomixAggression(cfg.aggression)
        setAutomixOnlineCandidates(cfg.onlineCandidates)
        setAutomixMoodStrictness(cfg.moodStrictness)
        setAutomixVibe(cfg.vibe)
    }

    /** Timestamp of the last OTA check — backs the shared checker's rate limit. */
    fun readUpdateCheckMs(): Long = prefs.getLong(LAST_UPDATE_CHECK_MS, 0)
    fun writeUpdateCheckMs(ms: Long) { prefs.edit().putLong(LAST_UPDATE_CHECK_MS, ms).apply() }

    /** [SessionModeStore]: guest stays guest across restarts (shared SessionPolicy). */
    override fun read(): cord.kasane.music.auth.SessionMode =
        runCatching { cord.kasane.music.auth.SessionMode.valueOf(prefs.getString(SESSION_MODE, null).orEmpty()) }
            .getOrDefault(cord.kasane.music.auth.SessionMode.UNDECIDED)
    override fun write(mode: cord.kasane.music.auth.SessionMode) { prefs.edit().putString(SESSION_MODE, mode.name).apply() }
    fun sessionMode() = read()
    fun setSessionMode(mode: cord.kasane.music.auth.SessionMode) = write(mode)

    companion object {
        const val DEFAULT_ACCENT = 0xFFDF2B52.toInt()
        const val DEFAULT_CACHE_MB = 1024
        const val MIN_CACHE_MB = 128
        const val MAX_CACHE_MB = 65536
        private const val DYNAMIC_COLOR = "dynamicColor"
        private const val THEME_MODE = "themeMode"
        private const val ACCENT_SOURCE = "accentSource"
        private const val ACCENT_COLOR = "accentColor"
        private const val MONET_STYLE = "monetStyle"
        private const val TINT_SURFACES = "tintSurfaces"
        private const val PURE_BLACK = "pureBlack"
        private const val OFFLINE_ONLY = "offlineOnly"
        private const val LIBRARY_LAYOUT = "libraryLayout"
        private const val CACHE_ENABLED = "cacheEnabled"
        private const val CACHE_LIMIT_MB = "cacheLimitMb"
        private const val CACHE_LOCATION = "cacheLocation"
        private const val WIFI_ONLY_DOWNLOADS = "wifiOnlyDownloads"
        private const val OFFLINE_NOTICE_ACCEPTED = "offlineNoticeAccepted"
        private const val CONNECT_ENABLED = "connectEnabled"
        private const val ONBOARDING_DONE = "onboardingDone"
        private const val SAVE_HISTORY = "saveListeningHistory"
        private const val GUEST_SAVE_HISTORY = "guestSaveListeningHistory"
        private const val ENRICH_METADATA = "enrichMetadata"
        private const val AUTOPLAY = "autoplay"
        private const val RADIO_PREFER_AUDIO = "radioPreferAudioTracks"
        private const val MIX_MODE = "automixMode"
        private const val MIX_CROSSFADE_SEC = "automixCrossfadeSec"
        private const val MIX_AGGRESSION = "automixAggression"
        private const val MIX_ONLINE = "automixOnlineCandidates"
        private const val MIX_STRICTNESS = "automixMoodStrictness"
        private const val MIX_VIBE = "automixVibe"
        private const val SESSION_MODE = "sessionMode"
        private const val LAST_UPDATE_CHECK_MS = "lastUpdateCheckMs"
        /** Public: the early crash handler reads this key before AppSettings exists. */
        const val DIAGNOSTICS_ENABLED = "diagnosticsEnabled"
        private const val CRASH_REPORTS_ENABLED = "crashReportsEnabled"
        private const val ANALYTICS_ENABLED = "analyticsEnabled"
        private const val SCROBBLE_SERVICE = "scrobbleService"
        private const val CUSTOM_SCROBBLE_URL = "scrobbleCustomUrl"
        private const val CUSTOM_SCROBBLE_TYPE = "scrobbleCustomType"
        private const val CUSTOM_SCROBBLE_TOKEN = "scrobbleCustomToken"
        private const val LASTFM_API_KEY = "lastfmApiKey"
        private const val SCROBBLE_ENABLED = "scrobbleEnabled"
        private const val LASTFM_API_SECRET = "lastfmApiSecret"
        private const val LASTFM_SESSION_KEY = "lastfmSessionKey"
        private const val LISTENBRAINZ_TOKEN = "listenBrainzToken"
        private const val PROXY_CONFIG = "proxyConfig"
    }
}
