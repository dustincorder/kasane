package cord.kasane.music.lyrics

/**
 * Separates background vocals (parenthesized segments, full-width parentheses, `[bg:...]`
 * tags, and explicit `isBackground` words) onto [LyricLine.backgroundText] /
 * [LyricLine.backgroundWords] or standalone [LyricLine.isBackground] lines.
 *
 * Inspired by background-vocal presentation in nx-d1frnt/sona; implemented cleanly for KMP.
 */
object LyricBackgroundVocals {
    private const val MIN_BG_LENGTH = 2
    private val BG_TAG = Regex("""\[bg:([^\]]+)\]""", RegexOption.IGNORE_CASE)
    private val STANDALONE_BG_TAG = Regex("""^\s*\[bg:([^\]]+)\]\s*$""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE = Regex("""\s{2,}""")
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([,.!?;:])""")

    /** Normalizes a document's lines, attaching standalone `[bg:...]` lines when possible. */
    fun normalize(lines: List<LyricLine>): List<LyricLine> {
        if (lines.isEmpty()) return lines
        val out = ArrayList<LyricLine>(lines.size)
        for (raw in lines) {
            val standaloneMatch = if (raw.words.isEmpty() && raw.backgroundText.isNullOrBlank()) {
                STANDALONE_BG_TAG.matchEntire(raw.text)
            } else null
            if (standaloneMatch != null) {
                val bgText = standaloneMatch.groupValues[1].trim()
                if (bgText.length >= MIN_BG_LENGTH) {
                    val prevIdx = out.indexOfLast { !it.isInstrumentalBreak && !it.isBackground }
                    if (prevIdx >= 0 && out[prevIdx].backgroundText.isNullOrBlank() && out[prevIdx].backgroundWords.isEmpty()) {
                        out[prevIdx] = out[prevIdx].copy(backgroundText = stripOuterParens(bgText))
                        continue
                    }
                    out += raw.copy(text = stripOuterParens(bgText), isBackground = true)
                    continue
                }
            }
            out += splitLine(raw)
        }
        return out
    }

    /** Splits background vocals out of a single [LyricLine]. Idempotent for already-split lines. */
    fun splitLine(line: LyricLine): LyricLine {
        // Case 1: explicit backgroundText or backgroundWords already present (e.g. TTML x-bg).
        if (!line.backgroundText.isNullOrBlank() || line.backgroundWords.isNotEmpty()) {
            val normBgWords = stripOuterParensFromWords(
                line.backgroundWords.map { if (it.isBackground) it else it.copy(isBackground = true) },
            )
            val normBgText = line.backgroundText?.let { stripOuterParens(it.trim()) }?.takeIf { it.isNotBlank() }
                ?: if (normBgWords.isNotEmpty()) joinedWords(normBgWords).trim().takeIf { it.isNotBlank() } else null
            return line.copy(backgroundText = normBgText, backgroundWords = normBgWords)
        }

        // Case 2: explicit isBackground words inside line.words (e.g. LyricsPlus syllabus).
        if (line.words.any { it.isBackground }) {
            val mainWords = line.words.filterNot { it.isBackground }
            val bgWords = stripOuterParensFromWords(line.words.filter { it.isBackground })
            if (mainWords.isEmpty() && bgWords.isNotEmpty()) {
                val bgText = joinedWords(bgWords).trim()
                return line.copy(text = bgText, words = bgWords, isBackground = true)
            }
            if (bgWords.isNotEmpty()) {
                val cleanedMain = trimEdgeWhitespace(mainWords)
                val mainText = cleanMainText(joinedWords(cleanedMain))
                val bgText = joinedWords(bgWords).trim()
                return line.copy(
                    text = mainText,
                    words = cleanedMain,
                    backgroundText = bgText,
                    backgroundWords = bgWords,
                )
            }
        }

        // Case 3: inline [bg:...] tags.
        if (line.words.isEmpty() && line.text.contains("[bg:", ignoreCase = true)) {
            val matches = BG_TAG.findAll(line.text).toList()
            val segments = matches.map { stripOuterParens(it.groupValues[1].trim()) }.filter { it.length >= MIN_BG_LENGTH }
            if (segments.isNotEmpty()) {
                val bgText = segments.joinToString(" ")
                val cleanedMain = cleanMainText(BG_TAG.replace(line.text, " "))
                return if (cleanedMain.isEmpty()) {
                    line.copy(text = bgText, isBackground = true)
                } else {
                    line.copy(text = cleanedMain, backgroundText = bgText)
                }
            }
        }

        // Case 4: word-synced parenthesized extraction.
        if (line.words.isNotEmpty()) {
            return splitWordSyncedParens(line)
        }

        // Case 5: line-synced / plain parenthesized extraction.
        return splitPlainParens(line)
    }

    private fun splitWordSyncedParens(line: LyricLine): LyricLine {
        val words = line.words
        if (!hasBalancedParens(words.joinToString("") { it.text })) return line
        if (!words.any { w -> w.text.any(::isParen) }) return line

        val mainWords = ArrayList<LyricWord>(words.size)
        val bgWords = ArrayList<LyricWord>()
        var depth = 0
        for (w in words) {
            val mainBuf = StringBuilder()
            val bgBuf = StringBuilder()
            for (ch in w.text) {
                when {
                    isOpenParen(ch) -> {
                        if (depth == 0) {
                            depth = 1
                        } else {
                            depth++
                            bgBuf.append(ch)
                        }
                    }
                    isCloseParen(ch) -> {
                        if (depth == 1) {
                            depth = 0
                        } else if (depth > 1) {
                            depth--
                            bgBuf.append(ch)
                        } else {
                            mainBuf.append(ch)
                        }
                    }
                    depth >= 1 -> bgBuf.append(ch)
                    else -> mainBuf.append(ch)
                }
            }
            if (mainBuf.isNotEmpty()) {
                mainWords += w.copy(text = mainBuf.toString(), isBackground = false)
            }
            if (bgBuf.isNotEmpty()) {
                bgWords += w.copy(text = bgBuf.toString(), isBackground = true)
            }
        }

        val bgText = joinedWords(bgWords).trim()
        if (bgText.length < MIN_BG_LENGTH) return line

        val cleanedBg = trimEdgeWhitespace(bgWords)
        val mainText = cleanMainText(joinedWords(mainWords))
        if (mainText.isEmpty()) {
            return line.copy(
                text = bgText,
                words = cleanedBg,
                isBackground = true,
            )
        }
        val cleanedMain = trimEdgeWhitespace(mainWords)
        return line.copy(
            text = mainText,
            words = cleanedMain,
            backgroundText = bgText,
            backgroundWords = cleanedBg,
        )
    }

    private fun splitPlainParens(line: LyricLine): LyricLine {
        val text = line.text.trim()
        if (text.isEmpty() || !text.any(::isParen)) return line
        if (line.isBackground) {
            val stripped = stripOuterParens(text)
            return if (stripped != text) line.copy(text = stripped) else line
        }
        if (!hasBalancedParens(text)) return line

        // Entire line wrapped in a single matching outer paren pair.
        if (isWrappedInSingleParens(text)) {
            val inner = text.substring(1, text.lastIndex).trim()
            if (inner.length >= MIN_BG_LENGTH) {
                return line.copy(text = inner, isBackground = true)
            }
            return line
        }

        val mainBuf = StringBuilder(text.length)
        val bgSegments = ArrayList<String>()
        var depth = 0
        var spanStart = -1
        for (i in text.indices) {
            val ch = text[i]
            when {
                isOpenParen(ch) -> {
                    if (depth == 0) spanStart = i
                    depth++
                }
                isCloseParen(ch) -> {
                    depth--
                    if (depth == 0 && spanStart >= 0) {
                        val inner = text.substring(spanStart + 1, i).trim()
                        if (inner.length >= MIN_BG_LENGTH) {
                            bgSegments += inner
                            mainBuf.append(' ')
                        } else {
                            // Keep tiny parenthesized fragments such as "(a)" inline.
                            mainBuf.append(text, spanStart, i + 1)
                        }
                        spanStart = -1
                    }
                }
                depth == 0 -> mainBuf.append(ch)
            }
        }
        if (bgSegments.isEmpty()) return line

        val bgText = bgSegments.joinToString(" ")
        val mainText = cleanMainText(mainBuf.toString())
        return if (mainText.isEmpty()) {
            line.copy(text = bgText, isBackground = true)
        } else {
            line.copy(text = mainText, backgroundText = bgText)
        }
    }

    private fun isOpenParen(ch: Char): Boolean = ch == '(' || ch == '（'
    private fun isCloseParen(ch: Char): Boolean = ch == ')' || ch == '）'
    private fun isParen(ch: Char): Boolean = isOpenParen(ch) || isCloseParen(ch)

    private fun matchesParen(open: Char, close: Char): Boolean =
        (open == '(' && close == ')') || (open == '（' && close == '）')

    private fun hasBalancedParens(text: String): Boolean {
        var depth = 0
        for (ch in text) {
            if (isOpenParen(ch)) depth++
            else if (isCloseParen(ch)) {
                depth--
                if (depth < 0) return false
            }
        }
        return depth == 0
    }

    private fun isWrappedInSingleParens(trimmed: String): Boolean {
        if (trimmed.length < 2) return false
        if (!matchesParen(trimmed.first(), trimmed.last())) return false
        var depth = 0
        for (i in trimmed.indices) {
            val ch = trimmed[i]
            if (isOpenParen(ch)) depth++
            else if (isCloseParen(ch)) depth--
            if (depth == 0 && i < trimmed.lastIndex) return false
        }
        return depth == 0
    }

    private fun stripOuterParens(raw: String): String {
        val trimmed = raw.trim()
        if (!isWrappedInSingleParens(trimmed)) return trimmed
        val inner = trimmed.substring(1, trimmed.lastIndex).trim()
        return if (inner.length >= MIN_BG_LENGTH) inner else trimmed
    }

    private fun stripOuterParensFromWords(words: List<LyricWord>): List<LyricWord> {
        if (words.isEmpty()) return words
        val joined = words.joinToString("") { it.text }.trim()
        if (!isWrappedInSingleParens(joined)) return words
        val inner = joined.substring(1, joined.lastIndex).trim()
        if (inner.length < MIN_BG_LENGTH) return words

        val out = words.toMutableList()
        // Remove the first opening paren from the first word carrying non-whitespace.
        for (i in out.indices) {
            val t = out[i].text
            val idx = t.indexOfFirst { !it.isWhitespace() }
            if (idx >= 0) {
                if (isOpenParen(t[idx])) {
                    out[i] = out[i].copy(text = t.removeRange(idx, idx + 1))
                }
                break
            }
        }
        // Remove the last closing paren from the last word carrying non-whitespace.
        for (i in out.lastIndex downTo 0) {
            val t = out[i].text
            val idx = t.indexOfLast { !it.isWhitespace() }
            if (idx >= 0) {
                if (isCloseParen(t[idx])) {
                    out[i] = out[i].copy(text = t.removeRange(idx, idx + 1))
                }
                break
            }
        }
        return trimEdgeWhitespace(out.filter { it.text.isNotEmpty() })
    }

    /** Trims leading whitespace on the first word and trailing whitespace on the last word only,
     *  preserving inter-word spaces so [wordsCarryInlineWhitespace] remains accurate. */
    private fun trimEdgeWhitespace(words: List<LyricWord>): List<LyricWord> {
        val nonEmpty = words.filter { it.text.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()
        val out = nonEmpty.toMutableList()
        val firstTrim = out.first().text.trimStart()
        if (firstTrim.isEmpty() && out.size > 1) out.removeAt(0)
        else out[0] = out.first().copy(text = firstTrim)
        if (out.isNotEmpty()) {
            val lastTrim = out.last().text.trimEnd()
            if (lastTrim.isEmpty() && out.size > 1) out.removeAt(out.lastIndex)
            else out[out.lastIndex] = out.last().copy(text = lastTrim)
        }
        return out.filter { it.text.isNotEmpty() }
    }

    private fun cleanMainText(raw: String): String =
        raw.replace(MULTI_SPACE, " ")
            .replace(SPACE_BEFORE_PUNCT, "$1")
            .trim()
}
