package cord.kasane.ui.settings

enum class SettingsPlatform { Android, Desktop }

/**
 * The topics of Settings, in display order. Both clients show the same list (a topic with nothing on a platform is hidden
 * there). There is no "Lyrics" topic: no lyrics option exists yet, and an empty page would be a placeholder.
 */
enum class SettingsTopic(val title: String, val platforms: Set<SettingsPlatform> = SettingsPlatform.entries.toSet()) {
    Account("Account"),
    Appearance("Appearance"),
    Playback("Playback"),
    Sound("Sound"),
    Personalization("Personalization"),
    Storage("Downloads & storage"),
    Devices("Devices"),
    Integrations("Integrations"),
    Privacy("Data & privacy"),
    Network("Network"),
    About("About"),
}

data class SettingsEntry(val topic: SettingsTopic, val title: String, val keywords: List<String> = emptyList(), val platforms: Set<SettingsPlatform> = SettingsPlatform.entries.toSet())

/** Every searchable setting. A line exists only for a control that exists on that platform. */
object SettingsIndex {
    private val android = setOf(SettingsPlatform.Android)
    private val desktop = setOf(SettingsPlatform.Desktop)

    val entries: List<SettingsEntry> = listOf(
        SettingsEntry(SettingsTopic.Account, "Account", listOf("sign in", "sign out", "google", "youtube music", "guest", "profile")),
        SettingsEntry(SettingsTopic.Appearance, "Theme", listOf("dark", "light", "system", "mode")),
        SettingsEntry(SettingsTopic.Appearance, "Accent colour", listOf("accent", "color", "teto red", "nightly blue", "wallpaper", "monet", "material you", "style", "vibrant", "tonal", "expressive")),
        SettingsEntry(SettingsTopic.Appearance, "Pure black", listOf("amoled", "oled", "black")),
        SettingsEntry(SettingsTopic.Appearance, "Tint surfaces", listOf("surface", "tint", "accent")),
        SettingsEntry(SettingsTopic.Appearance, "Interface scale", listOf("zoom", "size", "dpi", "ui scale"), desktop),
        SettingsEntry(SettingsTopic.Playback, "Autoplay", listOf("radio", "continue", "queue")),
        SettingsEntry(SettingsTopic.Playback, "Crossfade and Automix", listOf("blend", "transition", "gapless", "smart mix", "mix", "fade", "aggression", "vibe", "mood")),
        SettingsEntry(SettingsTopic.Playback, "Skip non-music sections", listOf("sponsorblock", "intro", "skip")),
        SettingsEntry(SettingsTopic.Sound, "Equalizer", listOf("eq", "bass", "treble", "preset", "bands", "audio")),
        SettingsEntry(SettingsTopic.Sound, "Skip silence", listOf("silent", "gap", "audio")),
        SettingsEntry(SettingsTopic.Personalization, "Save listening history", listOf("history", "plays", "recommendations", "home picks"), android),
        SettingsEntry(SettingsTopic.Personalization, "Music analysis", listOf("neural", "model", "mood", "tempo", "bpm", "key", "download model", "essentia")),
        SettingsEntry(SettingsTopic.Storage, "Saved music", listOf("downloads", "offline", "manage", "delete")),
        SettingsEntry(SettingsTopic.Storage, "Offline Only", listOf("no network", "airplane", "block network")),
        SettingsEntry(SettingsTopic.Storage, "Cache streamed songs", listOf("temporary", "cache size", "limit", "clear cache")),
        SettingsEntry(SettingsTopic.Storage, "Storage location", listOf("internal", "sd card", "external", "cache location"), android),
        SettingsEntry(SettingsTopic.Storage, "Downloads over Wi-Fi only", listOf("wifi", "mobile data", "cellular"), android),
        SettingsEntry(SettingsTopic.Devices, "Kasane Connect", listOf("pair", "remote", "cast", "device", "control", "nearby")),
        SettingsEntry(SettingsTopic.Integrations, "Scrobbling", listOf("last.fm", "lastfm", "last fm", "listenbrainz", "webhook", "scrobble")),
        SettingsEntry(SettingsTopic.Privacy, "Export local data", listOf("json", "backup", "favorites", "history", "download my data"), android),
        SettingsEntry(SettingsTopic.Privacy, "Clear listening history", listOf("delete history", "reset picks"), android),
        SettingsEntry(SettingsTopic.Privacy, "Diagnostics", listOf("crash", "logs", "report", "glitchtip", "bundle", "export diagnostics")),
        SettingsEntry(SettingsTopic.Network, "Proxy", listOf("http", "socks", "sing-box", "vpn", "tunnel", "server")),
        SettingsEntry(SettingsTopic.About, "Updates", listOf("version", "release", "check for updates", "nightly", "changelog")),
    )

    /** Settings matching every word of [query] in the title, a keyword or the topic name; prefix matches of the title first. */
    fun search(query: String, platform: SettingsPlatform): List<SettingsEntry> {
        val terms = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return emptyList()
        return entries.filter { platform in it.platforms }.mapNotNull { e ->
            val haystack = (listOf(e.title, e.topic.title) + e.keywords).map { it.lowercase() }
            if (terms.any { t -> haystack.none { it.contains(t) } }) return@mapNotNull null
            val rank = when {
                e.title.lowercase().startsWith(terms.first()) -> 0
                haystack.drop(2).any { it.startsWith(terms.first()) } -> 1
                else -> 2
            }
            rank to e
        }.sortedBy { it.first }.map { it.second }
    }
}
