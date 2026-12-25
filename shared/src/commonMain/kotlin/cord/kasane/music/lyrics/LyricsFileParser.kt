package cord.kasane.music.lyrics

/**
 * LRCLIB `lyricsfile` payload: a deliberately small YAML subset —
 * `metadata:` scalars, then `lines:` of `{text,start_ms,end_ms,words:[{text,start_ms,end_ms}]}`.
 * Parsed without a YAML library: the schema is flat two-level lists, quoted scalars
 * carry simple escapes, and anything outside this shape yields null (caller falls back
 * to the record's plain `syncedLyrics` candidate — we never invent timings).
 */
object LyricsFileParser {
    fun parse(raw: String, providerId: String, sourceRef: String? = null,
              title: String? = null, artist: String? = null, album: String? = null,
              language: String? = null): LyricsDocument? {
        var metaTitle = title; var metaArtist = artist; var metaAlbum = album; var metaLang = language
        val lines = mutableListOf<LyricLine>()
        var linesIndent = -1; var wordsIndent = -1
        var lText: String? = null; var lStart: Long? = null; var lEnd: Long? = null
        var curWords: MutableList<LyricWord>? = null
        var wText: String? = null; var wStart: Long? = null; var wEnd: Long? = null

        fun flushWord() {
            val t = wText; val s = wStart
            if (t != null && s != null) curWords?.add(LyricWord(t, s, wEnd ?: s))
            wText = null; wStart = null; wEnd = null
        }
        fun flushLine() {
            flushWord()
            val s = lStart
            if (s != null) {
                val words = curWords.orEmpty()
                val text = lText?.trim().takeUnless { it.isNullOrEmpty() }
                    ?: words.joinToString("") { it.text }.trim()
                lines += LyricLine(s, lEnd ?: s, text, words)
            }
            lText = null; lStart = null; lEnd = null; curWords = null; wordsIndent = -1
        }

        for (row in raw.lineSequence()) {
            if (row.isBlank()) continue
            val indent = row.takeWhile { it == ' ' }.length
            val body = row.trim()
            if (linesIndent < 0) {
                // Before the lines block: version/metadata scalars.
                if (body == "lines:") { linesIndent = indent; continue }
                val (k, v) = kv(body) ?: continue
                when (k) {
                    "title" -> if (metaTitle == null) metaTitle = v
                    "artist" -> if (metaArtist == null) metaArtist = v
                    "album" -> if (metaAlbum == null) metaAlbum = v
                    "language" -> if (metaLang == null) metaLang = v
                }
                continue
            }
            if (indent <= linesIndent && !body.startsWith("- ")) { flushLine(); linesIndent = -1; continue }
            when {
                // A `- ` item at the lines-block indent starts a new line entry;
                // deeper `- ` items belong to the current entry's words list.
                body.startsWith("- ") && indent <= linesIndent -> {
                    flushLine()
                    val (k, v) = kv(body.removePrefix("- ")) ?: continue
                    if (k == "text") lText = v
                }
                body == "words:" && indent > linesIndent -> { flushWord(); wordsIndent = indent; curWords = mutableListOf() }
                body.startsWith("- ") && wordsIndent >= 0 && indent >= wordsIndent -> {
                    flushWord()
                    val (k, v) = kv(body.removePrefix("- ")) ?: continue
                    if (k == "text") wText = v
                }
                else -> {
                    val (k, v) = kv(body) ?: continue
                    if (wordsIndent >= 0 && indent > wordsIndent) when (k) {
                        "start_ms" -> wStart = v?.toLongOrNull()
                        "end_ms" -> wEnd = v?.toLongOrNull()
                        "text" -> wText = v
                    } else when (k) {
                        "start_ms" -> lStart = v?.toLongOrNull()
                        "end_ms" -> lEnd = v?.toLongOrNull()
                        "text" -> lText = v
                    }
                }
            }
        }
        if (linesIndent >= 0) flushLine()
        if (lines.isEmpty()) return null
        lines.sortBy { it.startMs }
        val bounded = LrcParser.boundLineEnds(lines)
        val cleaned = if (isDegenerateWordTiming(bounded)) {
            bounded.map { it.copy(words = emptyList()) }
        } else {
            bounded
        }
        val normalized = LyricBackgroundVocals.normalize(cleaned)
        return LyricsDocument(normalized,
            if (normalized.any { it.words.isNotEmpty() || it.backgroundWords.isNotEmpty() }) LyricsSyncKind.WORD else LyricsSyncKind.LINE,
            providerId, sourceRef, title = metaTitle, artist = metaArtist, album = metaAlbum,
            language = metaLang)
    }

    /**
     * Detects broken forced-alignment word timings (e.g. a 1-3 char word holding 1.2s+ while
     * the rest of the line is crammed into <45ms slivers) so we fall back to clean line sync
     * instead of hanging on a single word.
     */
    private fun isDegenerateWordTiming(lines: List<LyricLine>): Boolean {
        var totalWords = 0
        var microWords = 0
        var hoggedLines = 0
        for (line in lines) {
            if (line.words.size < 3) continue
            val lineDur = (line.endMs - line.startMs).coerceAtLeast(0L)
            var lineHogged = false
            for (i in line.words.indices) {
                val w = line.words[i]
                val nextStart = line.words.getOrNull(i + 1)?.startMs ?: line.endMs
                val span = if (w.endMs > w.startMs) w.endMs - w.startMs else nextStart - w.startMs
                totalWords++
                if (span in 0L until 45L) microWords++
                if (line.words.size >= 6 && w.text.trim().length <= 3 && span >= 1_200L && lineDur > 0L && span * 2L >= lineDur) {
                    lineHogged = true
                }
            }
            if (lineHogged) hoggedLines++
        }
        return (totalWords >= 12 && microWords * 100 >= totalWords * 25) ||
            hoggedLines >= 2 ||
            (hoggedLines >= 1 && microWords >= 3)
    }

    /** `key: value` where value may be a double/single-quoted scalar, a number, or empty. */
    private fun kv(body: String): Pair<String, String?>? {
        val colon = body.indexOf(':').takeIf { it > 0 } ?: return null
        val key = body.substring(0, colon).trim()
        var v = body.substring(colon + 1).trim()
        if (v == "~" || v.equals("null", true)) return key to null
        if (v.length >= 2 && v.first() == '"' && v.last() == '"') {
            v = v.substring(1, v.lastIndex)
                .replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\")
        } else if (v.length >= 2 && v.first() == '\'' && v.last() == '\'') {
            v = v.substring(1, v.lastIndex).replace("''", "'")
        }
        return key to v
    }
}
