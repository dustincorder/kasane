package cord.kasane.desktop

import cord.kasane.ui.settings.AccentSource
import cord.kasane.ui.settings.MonetStyle
import cord.kasane.ui.settings.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class Preferences(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val accentSource: AccentSource = AccentSource.BRAND,
    val accent: Long = 0xFFDF2B52,
    val monetStyle: MonetStyle = MonetStyle.VIBRANT,
    val tintSurfaces: Boolean = false,
    val pureBlack: Boolean = false,
    /** Multiplier on top of the detected system scale; 1.0 = follow the system. */
    val uiScale: Float = 1f,
    val connectEnabled: Boolean = true,
    val volume: Float = 1f,
    /** Block every network request and play only music stored on this computer. */
    val offlineOnly: Boolean = false,
    /** Keep streamed audio in the temporary cache so recently played songs replay offline. */
    val cacheEnabled: Boolean = true,
    val cacheLimitMb: Int = 1024,
    /** Fetch release date, genre and official artwork from MusicBrainz for saved tracks. */
    val enrichMetadata: Boolean = true,
    /** First-run setup was completed (or skipped); the onboarding screen no longer shows. */
    val onboardingDone: Boolean = false,
    /** Signed-in / guest / undecided — persisted so "Continue as a guest" stays guest across restarts. */
    val sessionMode: cord.kasane.music.auth.SessionMode = cord.kasane.music.auth.SessionMode.UNDECIDED,
    /** Last update check (auto or manual); the daily auto-check waits until this ages out. */
    val lastUpdateCheckMs: Long = 0,
    /** P4 opt-in: local diagnostics (rotating log, crash capture, export/upload). Default off. */
    val diagnosticsEnabled: Boolean = false,
    /** P4 opt-in: upload captured crash reports automatically. Only meaningful with diagnostics on. */
    val crashReportsEnabled: Boolean = false,
    /** P4 opt-in placeholder — persisted now so the flag survives across launches. */
    val analyticsEnabled: Boolean = false,
    /** Scrobbling target: "off" / "lastfm" / "listenbrainz" (ScrobbleService.key). */
    /** Fade-out/fade-in seconds around track changes (0 = off); overlap crossfade needs a second decoder — see KI-71. */
    val crossfadeSec: Double = 0.0,
    val scrobbleService: String = "off",
    /** Last.fm user's own API account + session; secrets stay in this local file, never logged. */
    val lastfmApiKey: String = "",
    val lastfmApiSecret: String = "",
    val lastfmSessionKey: String = "",
    val listenBrainzToken: String = "",
    /** Custom scrobble server: base URL, API type (listenbrainz/lastfm/webhook), optional token. */
    val scrobbleCustomUrl: String = "",
    val scrobbleCustomType: String = "listenbrainz",
    val scrobbleCustomToken: String = "",
    /** Master reporting switch — pausing keeps the credentials, so resuming is one tap. */
    val scrobbleEnabled: Boolean = true,
)

/** The range the scale slider and Ctrl +/- allow. Values outside it — a hand-edited or corrupt
 *  settings.json — would feed the layout engine and the window manager absurd geometry
 *  (Density(NaN), minimum window size far past the screen), which crashes the app. */
const val MIN_UI_SCALE = 0.75f
const val MAX_UI_SCALE = 2.5f

fun Preferences.sanitized(): Preferences = copy(
    uiScale = if (uiScale.isFinite()) uiScale.coerceIn(MIN_UI_SCALE, MAX_UI_SCALE) else 1f,
)

class DesktopSettings(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val _prefs = MutableStateFlow(runCatching { json.decodeFromString<Preferences>(file.readText()) }.getOrDefault(Preferences()).sanitized())
    val prefs: StateFlow<Preferences> = _prefs.asStateFlow()

    @Synchronized
    fun update(change: (Preferences) -> Preferences) {
        val next = change(_prefs.value).sanitized()
        _prefs.value = next
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        val text = json.encodeToString(Preferences.serializer(), next)
        tmp.writeText(text)
        if (!tmp.renameTo(file)) file.writeText(text)
    }

    /** Scrobbling settings → shared config. Prefer [scrobbleConfigOf] with the collected
     *  `prefs` snapshot in composables — reading the flow raw subscribes nobody. */
    fun scrobbleConfig() = scrobbleConfigOf(_prefs.value)
    fun setScrobbleConfig(config: cord.kasane.music.scrobble.ScrobbleConfig) = update {
        it.copy(scrobbleService = config.service.key, lastfmApiKey = config.lastfmApiKey,
            lastfmApiSecret = config.lastfmApiSecret, lastfmSessionKey = config.lastfmSessionKey,
            listenBrainzToken = config.listenBrainzToken, scrobbleCustomUrl = config.customUrl,
            scrobbleCustomType = config.customType, scrobbleCustomToken = config.customToken,
            scrobbleEnabled = config.enabled)
    }

    companion object {
        fun scrobbleConfigOf(p: Preferences) = cord.kasane.music.scrobble.ScrobbleConfig(
            service = cord.kasane.music.scrobble.ScrobbleService.fromKey(p.scrobbleService),
            lastfmApiKey = p.lastfmApiKey,
            lastfmApiSecret = p.lastfmApiSecret,
            lastfmSessionKey = p.lastfmSessionKey,
            listenBrainzToken = p.listenBrainzToken,
            customUrl = p.scrobbleCustomUrl, customType = p.scrobbleCustomType,
            customToken = p.scrobbleCustomToken,
            enabled = p.scrobbleEnabled)
    }

    /** Shared session-mode contract — the guest choice survives restarts. */
    val sessionModeStore = object : cord.kasane.music.auth.SessionModeStore {
        override fun read() = _prefs.value.sessionMode
        override fun write(mode: cord.kasane.music.auth.SessionMode) = update { it.copy(sessionMode = mode) }
    }
}
