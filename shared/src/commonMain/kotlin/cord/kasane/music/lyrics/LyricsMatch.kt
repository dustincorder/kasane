package cord.kasane.music.lyrics

/**
 * Title/artist normalization shared by lyrics providers: feature-markers and bracketed
 * descriptors removed so a YouTube-side title can meet a provider-side one, plus token
 * sets for artist overlap checks. Matching stays conservative: a weaker title key only
 * helps when the artist overlap still confirms the same recording.
 */
object LyricsMatch {
    private val FEATURED = Regex("(?i)\\s*[(\\[](feat|ft|with|featuring)\\..*?[)\\]]|\\s+(feat|ft)\\.\\s+.*$")
    private val BRACKETED = Regex("\\s*[(\\[][^)\\]]*[)\\]]")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val JOINER_WORDS = setOf("feat", "ft", "featuring", "with", "vs", "and", "the")

    /** Full normalization: case-folded, feature-markers removed, punctuation collapsed to spaces. */
    fun normalize(value: String): String = value.lowercase()
        .replace(FEATURED, "")
        .replace(NON_WORD, " ")
        .trim()

    /**
     * A weaker key: all bracketed parts removed, so "Title (Live)", "Title [Remastered]" and
     * "Title" collide. Only meaningful together with an artist overlap check.
     */
    fun coreTitle(value: String): String = value.lowercase()
        .replace(FEATURED, "")
        .replace(BRACKETED, " ")
        .replace(NON_WORD, " ")
        .trim()

    /** Artist names as a comparable token set; joiner words and separators never decide a match. */
    fun artistTokens(value: String): Set<String> =
        normalize(value).split(' ').filter { it.isNotBlank() && it !in JOINER_WORDS }.toSet()

    fun artistsOverlap(a: String, b: String): Boolean {
        val left = artistTokens(a); val right = artistTokens(b)
        return left.isNotEmpty() && right.isNotEmpty() && left.any { it in right }
    }

    /** Same recording for lyrics purposes: same normalized or core title plus an artist overlap. */
    fun sameRecording(queryTitle: String, queryArtist: String, candidateTitle: String, candidateArtist: String?): Boolean {
        val titleHit = normalize(candidateTitle) == normalize(queryTitle) || coreTitle(candidateTitle) == coreTitle(queryTitle)
        if (!titleHit) return false
        if (queryArtist.isBlank() || candidateArtist.isNullOrBlank()) return true
        return artistsOverlap(queryArtist, candidateArtist)
    }

    /** Absolute duration difference in ms; unknown durations (null or non-positive) never disqualify. */
    fun durationClose(candidateMs: Long?, queryMs: Long?, toleranceMs: Long = 5_000): Boolean =
        candidateMs == null || queryMs == null || queryMs <= 0 ||
            kotlin.math.abs(candidateMs - queryMs) <= toleranceMs

    /** True when the candidate's pressing length is either close to the track's OR within the
     *  speed-edit band of it — uniform time-compression is exactly what [LyricsSync.scaleForRecording]
     *  undoes, so filtering such entries out would throw away perfectly usable synced lyrics
     *  (the ПРИЁМКА-2 mechanism: a duration-exact plain record otherwise evicts the synced
     *  original-length entry before ordering even runs). Wider mismatches (live cuts, extended
     *  mixes) stay filtered: their structure differs and scaling them would be a lie. */
    fun durationCompatible(candidateMs: Long?, queryMs: Long?): Boolean {
        if (durationClose(candidateMs, queryMs)) return true
        if (candidateMs == null || queryMs == null || queryMs <= 0 || candidateMs <= 0) return true
        val ratio = queryMs.toDouble() / candidateMs.toDouble()
        return ratio in 0.70..1.40
    }

    /** Words that make a release a different recording for lyrics purposes. */
    private val VERSION_MARKERS = setOf(
        "live", "remix", "mix", "acoustic", "instrumental", "karaoke", "cover", "demo",
        "remaster", "remastered", "edit", "version", "acapella", "extended", "mono",
        "dub", "vip", "reprise", "orchestral", "unplugged", "rework", "bootleg",
        "explicit", "clean",
    )
    private val VERSION_CANON = mapOf("remastered" to "remaster", "radiomix" to "remix")
    private val BRACKET = Regex("[(\\[]([^)\\]]*)[)\\]]")

    /**
     * Version markers of a title, canonicalized ("(Radio Edit)", "[Live at X]"): an empty set
     * means the canonical/studio recording. Descriptors like "(Official Video)" or "(Lyric Video)"
     * carry no marker — the underlying recording is unchanged.
     */
    fun versionTags(title: String): Set<String> =
        BRACKET.findAll(title).flatMap { m ->
            NON_WORD.split(m.groupValues[1].lowercase()).asSequence()
                .filter { it.isNotBlank() }
        }.map { VERSION_CANON[it] ?: it }.filter { it in VERSION_MARKERS }.toSet()

    /** Two titles describe the same version when their marker sets are identical. */
    fun versionsCompatible(queryTitle: String, candidateTitle: String): Boolean =
        versionTags(queryTitle) == versionTags(candidateTitle)

    /**
     * The strict picker/auto filter shared by every provider: same recording by normalized
     * title+artist, close duration when both sides report one, and the same version markers —
     * so a "(Radiomix)"/"(Live)"/"(instrumental)" hit never stands in for the studio cut.
     * When the strict pass empties the list, version and duration constraints relax (in that
     * order) so a slightly-off but same-recording hit still surfaces; foreign tracks never do.
     */
    fun relevant(query: LyricsQuery, candidates: List<LyricsCandidate>, limit: Int = 10): List<LyricsCandidate> {
        var same = candidates.filter {
            sameRecording(query.title, query.artist, it.title.orEmpty(), it.artist) }
        if (same.isEmpty() && query.relaxed) {
            // Uncertain pool: the title matches but the artist gate failed — transliterated
            // or differently-credited artists ("Егор Крид" vs "Egor Kreed"). A title alone
            // can't prove the recording, so these surface only as flagged fallbacks.
            same = candidates.filter {
                normalize(it.title.orEmpty()) == normalize(query.title) ||
                    coreTitle(it.title.orEmpty()) == coreTitle(query.title) }
        }
        if (same.isEmpty()) return emptyList()
        val strictVersion = same.filter { versionsCompatible(query.title, it.title.orEmpty()) }
        val versioned = strictVersion.ifEmpty { same }
        val strictDuration = versioned.filter { durationCompatible(it.durationMs, query.durationMs) }
        return strictDuration.ifEmpty { versioned }
            .sortedWith(
                compareByDescending<LyricsCandidate> { versionsCompatible(query.title, it.title.orEmpty()) }
                    // Richer timing outranks both title exactness and duration closeness:
                    // every candidate here already passed the same-recording filter, and a
                    // synced entry pressed against a different-length master is rescaled
                    // into place (see LyricsSync.scaleForRecording) — plain text can never
                    // highlight no matter how exact its title or duration is.
                    .thenByDescending { it.syncHint?.ordinal ?: -1 }
                    .thenByDescending { normalize(it.title.orEmpty()) == normalize(query.title) }
                    .thenBy {
                        val c = it.durationMs; val q = query.durationMs
                        if (c == null || q == null) 0L else kotlin.math.abs(c - q)
                    })
            .take(limit)
    }
}
