package cord.kasane.music.ota

/**
 * Parser for the Markdown body that `.github/workflows/release.yml` writes into a release: `##` headings,
 * nested `- ` bullets with hard-wrapped continuation lines, `> ` notes, and commit bullets of the form
 * ``- [`abc1234`](https://github.com/<repo>/commit/<sha>) subject``. Anything else degrades to plain paragraphs;
 * parsing never throws.
 */
object ReleaseNotes {
    sealed interface Span {
        data class Text(val text: String) : Span
        data class Bold(val text: String) : Span
        data class Code(val text: String) : Span
        data class Link(val text: String, val url: String) : Span
    }

    sealed interface Block {
        data class Heading(val level: Int, val spans: List<Span>) : Block
        data class Bullet(val depth: Int, val spans: List<Span>) : Block
        data class Commit(val shortSha: String, val url: String, val subject: String) : Block
        data class Quote(val spans: List<Span>) : Block
        data class Paragraph(val spans: List<Span>) : Block
    }

    private val headingRe = Regex("""^\s{0,3}(#{1,6})\s+(.*)$""")
    private val bulletRe = Regex("""^(\s*)[-*+]\s+(.*)$""")
    private val quoteRe = Regex("""^\s*>\s?(.*)$""")
    private val commitRe = Regex("""^\[`([0-9a-fA-F]{4,40})`]\((https?://[^)\s]+)\)\s*(.*)$""")
    private val bareUrlRe = Regex("""^https?://[^\s<>()\[\]]+""")

    fun parse(markdown: String): List<Block> = try {
        parseLines(markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n'))
    } catch (_: RuntimeException) {
        markdown.trim().takeIf { it.isNotEmpty() }?.let { listOf(Block.Paragraph(listOf(Span.Text(it)))) }.orEmpty()
    }

    private enum class Kind { BULLET, QUOTE, PARAGRAPH }

    private fun parseLines(lines: List<String>): List<Block> {
        val blocks = mutableListOf<Block>()
        var kind: Kind? = null
        var depth = 0
        val text = StringBuilder()

        fun flush() {
            val raw = text.toString().trim()
            text.clear()
            val k = kind
            kind = null
            if (k == null || raw.isEmpty()) return
            val spans = parseInline(raw)
            blocks += when (k) {
                Kind.BULLET -> Block.Bullet(depth, spans)
                Kind.QUOTE -> Block.Quote(spans)
                Kind.PARAGRAPH -> Block.Paragraph(spans)
            }
        }

        fun append(piece: String) {
            if (text.isNotEmpty()) text.append(' ')
            text.append(piece.trim())
        }

        for (line in lines) {
            if (line.isBlank()) { flush(); continue }
            val heading = headingRe.matchEntire(line)
            if (heading != null) {
                flush()
                blocks += Block.Heading(heading.groupValues[1].length, parseInline(heading.groupValues[2].trim().trimEnd('#').trim()))
                continue
            }
            val bullet = bulletRe.matchEntire(line)
            if (bullet != null) {
                flush()
                val content = bullet.groupValues[2].trim()
                val commit = commitRe.matchEntire(content)
                if (commit != null) {
                    blocks += Block.Commit(commit.groupValues[1].lowercase(), commit.groupValues[2], commit.groupValues[3].trim())
                } else {
                    kind = Kind.BULLET
                    depth = indentWidth(bullet.groupValues[1]) / 2
                    append(content)
                }
                continue
            }
            val quote = quoteRe.matchEntire(line)
            if (quote != null) {
                if (kind != Kind.QUOTE) { flush(); kind = Kind.QUOTE }
                append(quote.groupValues[1])
                continue
            }
            if (kind == null) kind = Kind.PARAGRAPH
            append(line)
        }
        flush()
        return blocks
    }

    private fun indentWidth(whitespace: String): Int = whitespace.sumOf { if (it == '\t') 4 else 1 }

    fun parseInline(raw: String): List<Span> {
        val spans = mutableListOf<Span>()
        val plain = StringBuilder()
        fun flushPlain() {
            if (plain.isNotEmpty()) { spans += Span.Text(plain.toString()); plain.clear() }
        }
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '`' -> {
                    val end = raw.indexOf('`', i + 1)
                    if (end > i + 1) { flushPlain(); spans += Span.Code(raw.substring(i + 1, end)); i = end + 1 } else { plain.append(c); i++ }
                }
                raw.startsWith("**", i) -> {
                    val end = raw.indexOf("**", i + 2)
                    if (end > i + 2) { flushPlain(); spans += Span.Bold(raw.substring(i + 2, end).replace("`", "")); i = end + 2 } else { plain.append("**"); i += 2 }
                }
                c == '[' -> {
                    val close = raw.indexOf("](", i + 1)
                    val urlEnd = if (close > 0) raw.indexOf(')', close + 2) else -1
                    val url = if (urlEnd > 0) raw.substring(close + 2, urlEnd).trim() else ""
                    if (urlEnd > 0 && (url.startsWith("http://") || url.startsWith("https://"))) {
                        flushPlain()
                        spans += Span.Link(raw.substring(i + 1, close).replace("`", ""), url)
                        i = urlEnd + 1
                    } else { plain.append(c); i++ }
                }
                (c == 'h') && (i == 0 || !raw[i - 1].isLetterOrDigit()) && bareUrlRe.find(raw.substring(i)) != null -> {
                    val match = bareUrlRe.find(raw.substring(i))!!.value.trimEnd('.', ',', ';', ':', '!', '?')
                    flushPlain(); spans += Span.Link(match, match); i += match.length
                }
                else -> { plain.append(c); i++ }
            }
        }
        flushPlain()
        return spans
    }
}
