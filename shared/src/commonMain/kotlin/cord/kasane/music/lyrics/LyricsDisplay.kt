package cord.kasane.music.lyrics

/** Shared display helpers for lyrics surfaces (Android sheet, desktop panel). */

/**
 * Word/syllable segments carry separators inconsistently across sources: LyricsPlus
 * `syllabus` embeds whitespace inside segments ("с ", "й "), lyricsfile gives bare words.
 * Rule: if any segment already carries whitespace, join verbatim (spacing is in the data);
 * if none does, segments are whole words — join with spaces. Never insert a space per
 * segment blindly: letter-grained syllables would render "Н а с с то бой".
 */
fun joinedWords(words: List<LyricWord>): String =
    if (words.any { w -> w.text.any(Char::isWhitespace) }) words.joinToString("") { it.text }
    else words.joinToString(" ") { it.text }

/** Spacer to append after segment [index] in a styled per-word row — same rule as [joinedWords]. */
fun wordsCarryInlineWhitespace(words: List<LyricWord>): Boolean =
    words.any { w -> w.text.any(Char::isWhitespace) }

fun syncLabel(kind: LyricsSyncKind): String = when (kind) {
    LyricsSyncKind.WORD -> "Word sync"
    LyricsSyncKind.SYLLABLE -> "Syllable sync"
    LyricsSyncKind.LINE -> "Line sync"
    LyricsSyncKind.PLAIN -> "Plain text"
}

fun durationLabel(ms: Long): String = "${ms / 60_000}:${(ms / 1000 % 60).toString().padStart(2, '0')}"
