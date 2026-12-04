package cord.kasane.ui.settings

enum class ThemeMode(val key: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark");
    companion object { fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: SYSTEM }
}

/**
 * Where the accent seed comes from:
 * - [BRAND]: built-in channel palette (`Teto Red` on stable, `Nightly Blue` on nightly) — default on fresh installs.
 * - [AUTO]: platform wallpaper colours (Material You on Android 12+, `matugen` on Linux), falling back to channel default.
 * - [MANUAL]: user-picked preset or custom Hue + Chroma.
 */
enum class AccentSource(val key: String) {
    BRAND("brand"), AUTO("auto"), MANUAL("manual");
    companion object { fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: BRAND }
}

/** MaterialKolor / Monet tonal palette generation style. */
enum class MonetStyle(val key: String, val label: String, val summary: String) {
    VIBRANT("vibrant", "Vibrant", "Saturated, punchy accents without pastel wash-out"),
    TONAL("tonal", "Tonal", "Calm classic Material You pastels"),
    EXPRESSIVE("expressive", "Expressive", "Playful hue-shifted containers and highlights"),
    FIDELITY("fidelity", "Fidelity", "Stays closest to the exact chosen seed color"),
    NEUTRAL("neutral", "Neutral", "Subtle low-chroma slate accents");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: VIBRANT
    }
}
