package cord.kasane.music.provider

import java.util.Locale
import java.util.TimeZone

/** Fills the parts of a [ClientProfile] that describe this device (region, time zone) from the JVM; nothing identifying. */
fun deviceClientProfile(userAgent: String, platform: String, osName: String, osVersion: String? = null,
    browserName: String = "Chrome", browserVersion: String = "131.0.0.0"): ClientProfile {
    val zone = TimeZone.getDefault()
    return ClientProfile(userAgent, platform, osName, osVersion, browserName, browserVersion,
        region = Locale.getDefault().country.takeIf { it.length == 2 } ?: "US",
        timeZone = zone.id, utcOffsetMinutes = zone.getOffset(System.currentTimeMillis()) / 60_000)
}
