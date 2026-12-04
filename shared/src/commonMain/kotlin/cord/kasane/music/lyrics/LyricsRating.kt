package cord.kasane.music.lyrics

/**
 * Evidence-only classification of a lyrics record's release variant.
 * Censored and original versions of the same recording are different candidates and
 * must never be deduplicated into each other — but only a verifiable signal may
 * decide the label; everything unproven stays [LyricsContentRating.UNKNOWN].
 *
 * Accepted evidence, strongest first:
 * 1. Explicit release markers in the provider-side title: "(Clean Version)",
 *    "(Censored)", "(Sanitized)", "(Explicit)".
 * 2. Masked profanity in the text (`f**k`, `b*tch`, `n***a`, …): ≥2 masked tokens ⇒ CLEAN.
 * 3. Unmasked high-precision profanity (small EN/RU list): ≥2 occurrences ⇒ EXPLICIT.
 *    One hit is not enough — stray words like "ass" collide with legit usage.
 */
object LyricsRating {
    private val BRACKET = Regex("[(\\[]([^)\\]]*)[)\\]]")
    private val CLEAN_MARKERS = Regex("(?i)\\b(clean|censored|sanitized|edited version)\\b")
    private val EXPLICIT_MARKERS = Regex("(?i)\\bexplicit\\b")

    /** Asterisk/grawlix masks inside a word: "f**k", "sh*t", "b***h", "n***a". */
    private val MASKED = Regex("""\p{L}\p{M}*[*＊✱✳]{1,4}[\p{L}\p{M}*＊✱✳]*""")

    /** High-precision profanity tokens; each hit is one occurrence, count via findAll. */
    private val PROFANITY = Regex(
        """(?i)\b(fuck(?:ing|er|ed|s)?|motherfuck\w*|shit(?:ty|ting)?|bitch(?:es)?|cunt|cocks?|""" +
        """nigg[ae]rs?|pussy|whore|slut|бляд\w*|ебат\w*|ебуч\w*|пизд\w*|хуй\w*|нахуй|сук[аи]\b)""")

    fun classifyText(text: String): LyricsContentRating {
        val masked = MASKED.findAll(text).count()
        if (masked >= 2) return LyricsContentRating.CLEAN
        val profane = PROFANITY.findAll(text).count()
        if (profane >= 2) return LyricsContentRating.EXPLICIT
        return LyricsContentRating.UNKNOWN
    }

    /** Title-level markers: "(Clean Version)", "[Censored]", "(Explicit)" — the provider's own label. */
    fun classifyTitle(title: String?): LyricsContentRating {
        if (title.isNullOrBlank()) return LyricsContentRating.UNKNOWN
        val markers = BRACKET.findAll(title).joinToString(" ") { it.groupValues[1] }
        return when {
            CLEAN_MARKERS.containsMatchIn(markers) -> LyricsContentRating.CLEAN
            EXPLICIT_MARKERS.containsMatchIn(markers) -> LyricsContentRating.EXPLICIT
            else -> LyricsContentRating.UNKNOWN
        }
    }

    /** Title marker wins (it is the release label); text evidence fills the gap. */
    fun classify(candidateTitle: String?, bodyText: String): LyricsContentRating =
        classifyTitle(candidateTitle).takeIf { it != LyricsContentRating.UNKNOWN }
            ?: classifyText(bodyText)
}
