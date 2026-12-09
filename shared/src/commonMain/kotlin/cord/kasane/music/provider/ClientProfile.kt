package cord.kasane.music.provider

/**
 * The one identity Kasane presents to YouTube Music for every request that carries the account's cookies: catalog,
 * player, watch pings. The signed-in session was created by a browser engine, so the requests are those of the web client
 * (`WEB_REMIX`) on the same platform; mobile client profiles (ANDROID_MUSIC, IOS_MUSIC) are never mixed into an account
 * session. Values describe the real device and OS; no hardware identifiers are sent.
 */
data class ClientProfile(
    val userAgent: String,
    /** InnerTube `platform`: DESKTOP, MOBILE or TABLET. */
    val platform: String,
    val osName: String,
    val osVersion: String? = null,
    val browserName: String = "Chrome",
    val browserVersion: String = "131.0.0.0",
    /** Content region (`gl`) of the device, e.g. "UA"; "US" when unknown. */
    val region: String = "US",
    val timeZone: String? = null,
    val utcOffsetMinutes: Int? = null,
    val clientVersion: String = WEB_REMIX_VERSION,
) {
    companion object {
        /** The version music.youtube.com itself reports (`INNERTUBE_CONTEXT_CLIENT_VERSION`), read 2026-12-09. Refresh with it. */
        const val WEB_REMIX_VERSION = "1.20261206.14.00"
        const val WEB_REMIX_CLIENT_ID = "67"
        val DESKTOP_LINUX = ClientProfile(
            userAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            platform = "DESKTOP", osName = "X11")
    }
}
