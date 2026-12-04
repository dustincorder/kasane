package cord.kasane.music.scrobble

import okhttp3.OkHttpClient

/** Persisted scrobbling settings → the live submitter. Secrets live in the platform settings
 *  store (SharedPreferences / settings.json), never in logs or the queued payload. */
data class ScrobbleConfig(
    val service: ScrobbleService = ScrobbleService.OFF,
    val lastfmApiKey: String = "",
    val lastfmApiSecret: String = "",
    val lastfmSessionKey: String = "",
    val listenBrainzToken: String = "",
    /** Self-hosted/compatible server base URL (CUSTOM service): the API root, e.g. Maloja's
     *  `https://host/apis/listenbrainz` — or any endpoint for the generic webhook. */
    val customUrl: String = "",
    /** "listenbrainz" | "lastfm" | "webhook" — which API the custom server speaks. */
    val customType: String = "listenbrainz",
    /** Token for LB-compatible servers (Maloja API key etc.); unused by the plain webhook. */
    val customToken: String = "",
    /** Master switch for reporting, independent of the connection: credentials survive a pause. */
    val enabled: Boolean = true,
) {
    val customReady: Boolean get() = customUrl.startsWith("https://") || customUrl.startsWith("http://")
    val lastfmReady: Boolean get() =
        lastfmApiKey.isNotBlank() && lastfmApiSecret.isNotBlank() && lastfmSessionKey.isNotBlank()
    val listenBrainzReady: Boolean get() = listenBrainzToken.isNotBlank()

    fun submitter(http: OkHttpClient): ScrobbleSubmitter? = if (!enabled) null else when (service) {
        ScrobbleService.LASTFM -> if (lastfmReady)
            LastFmScrobbler(http, lastfmApiKey, lastfmApiSecret, lastfmSessionKey) else null
        ScrobbleService.LISTENBRAINZ -> if (listenBrainzReady)
            ListenBrainzScrobbler(http, listenBrainzToken) else null
        ScrobbleService.CUSTOM -> if (!customReady) null else when (customType) {
            "lastfm" -> if (lastfmReady) LastFmScrobbler(http, lastfmApiKey, lastfmApiSecret, lastfmSessionKey,
                api = customUrl.trimEnd('/') + "/2.0/") else null
            "webhook" -> WebhookScrobbler(http, customUrl, customToken)
            else -> ListenBrainzScrobbler(http, customToken, api = customUrl.trimEnd('/') + "/1/submit-listens")
        }
        ScrobbleService.OFF -> null
    }
}
