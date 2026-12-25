package cord.kasane.music.lyrics

/**
 * Apple/AMLL-style TTML lyrics: `<p begin end>` lines, per-word `<span begin end>` children
 * when `itunes:timing="Word"`, `ttm:role="x-bg"` background vocals, `x-translation`/`x-roman`
 * auxiliary texts. Uses a deliberately small XML reader — lyrics files are a bounded input.
 */
object TtmlParser {
    fun parse(raw: String, providerId: String, sourceRef: String? = null,
              title: String? = null, artist: String? = null, album: String? = null): LyricsDocument? {
        val root = XmlReader.parse(raw) ?: return null
        if (!root.name.endsWith("tt")) return null
        val timing = root.attrs.entries.firstOrNull { it.key.endsWith(":timing") || it.key == "timing" }?.value.orEmpty()
        val metadata = root.descendant("head")?.descendant("metadata")
        val lines = mutableListOf<LyricLine>()
        for (div in root.descendants("div")) {
            for (p in div.children("p")) {
                val begin = parseTime(p.attrs["begin"]) ?: continue
                val end = parseTime(p.attrs["end"]) ?: begin
                val agent = p.attrs.entries.firstOrNull { it.key.endsWith(":agent") }?.value
                var translation: String? = null
                var romanization: String? = null
                var backgroundText: String? = null
                val backgroundWords = mutableListOf<LyricWord>()
                val words = mutableListOf<LyricWord>()
                val directText = StringBuilder()
                for (part in p.parts) {
                    if (part is String) {
                        // Text nodes between timed word spans are the inter-word
                        // separators — attach them to the preceding word so the
                        // line doesn't render as "Yousaidyourphonewasbroken".
                        if (words.isNotEmpty()) {
                            val last = words.last()
                            words[words.lastIndex] = last.copy(text = last.text + part)
                        } else directText.append(part)
                        continue
                    }
                    val child = part as XmlNode
                    when (roleOf(child)) {
                        "x-translation" -> translation = child.allText().trim()
                        "x-roman" -> romanization = child.allText().trim()
                        "x-bg" -> {
                            val (bgDirect, bgTimed) = extractTimedParts(child, isBg = true)
                            val joined = (bgDirect + bgTimed.joinToString("") { it.text }).trim()
                                .ifEmpty { child.allText().trim() }
                            if (bgTimed.isNotEmpty()) {
                                backgroundWords += bgTimed
                            } else if (joined.isNotEmpty()) {
                                val bgBegin = parseTime(child.attrs["begin"])
                                val bgEnd = parseTime(child.attrs["end"])
                                if (bgBegin != null) {
                                    backgroundWords += LyricWord(joined, bgBegin, bgEnd ?: bgBegin, isBackground = true)
                                }
                            }
                            if (joined.isNotEmpty()) {
                                backgroundText = if (backgroundText.isNullOrEmpty()) joined else "$backgroundText $joined"
                            }
                        }
                        else -> {
                            val ws = parseTime(child.attrs["begin"]); val we = parseTime(child.attrs["end"])
                            if (ws != null) words += LyricWord(child.allText(), ws, we ?: ws)
                            else directText.append(child.allText())
                        }
                    }
                }
                val mainText = (directText.toString() + words.joinToString("") { it.text }).trim()
                val bgText = backgroundText?.takeIf { it.isNotEmpty() }
                val bgMaxEnd = backgroundWords.maxOfOrNull { maxOf(it.startMs, it.endMs) } ?: end
                val effectiveEnd = maxOf(end, bgMaxEnd)
                if (mainText.isEmpty() && bgText != null) {
                    lines += LyricLine(
                        begin, effectiveEnd, bgText, backgroundWords, agent,
                        isBackground = true,
                        translatedText = translation?.takeIf { it.isNotEmpty() },
                        romanizedText = romanization?.takeIf { it.isNotEmpty() },
                    )
                } else {
                    lines += LyricLine(
                        begin, effectiveEnd, mainText.ifEmpty { p.allText().trim() }, words, agent,
                        translatedText = translation?.takeIf { it.isNotEmpty() },
                        romanizedText = romanization?.takeIf { it.isNotEmpty() },
                        backgroundText = bgText,
                        backgroundWords = backgroundWords,
                    )
                }
            }
        }
        if (lines.isEmpty()) return null
        lines.sortBy { it.startMs }
        val normalized = LyricBackgroundVocals.normalize(LrcParser.boundLineEnds(lines))
        val kind = when {
            timing.equals("Word", ignoreCase = true) || normalized.any { it.words.isNotEmpty() || it.backgroundWords.isNotEmpty() } -> LyricsSyncKind.WORD
            timing.equals("None", ignoreCase = true) -> LyricsSyncKind.PLAIN
            else -> LyricsSyncKind.LINE
        }
        return LyricsDocument(normalized, kind, providerId, sourceRef,
            attribution = null, title = title ?: metadata?.valueOf("songName", "title"),
            artist = artist ?: metadata?.valueOf("artists", "artist"), album = album)
    }

    private fun extractTimedParts(node: XmlNode, isBg: Boolean): Pair<String, List<LyricWord>> {
        val timed = mutableListOf<LyricWord>()
        val direct = StringBuilder()
        for (part in node.parts) {
            if (part is String) {
                if (timed.isNotEmpty()) {
                    val last = timed.last()
                    timed[timed.lastIndex] = last.copy(text = last.text + part)
                } else direct.append(part)
                continue
            }
            val child = part as XmlNode
            val ws = parseTime(child.attrs["begin"])
            val we = parseTime(child.attrs["end"])
            if (ws != null) {
                timed += LyricWord(child.allText(), ws, we ?: ws, isBackground = isBg)
            } else {
                val (nestedDirect, nestedTimed) = extractTimedParts(child, isBg)
                if (nestedTimed.isNotEmpty()) timed += nestedTimed
                if (nestedDirect.isNotEmpty()) {
                    if (timed.isNotEmpty()) {
                        val last = timed.last()
                        timed[timed.lastIndex] = last.copy(text = last.text + nestedDirect)
                    } else direct.append(nestedDirect)
                }
            }
        }
        return direct.toString() to timed
    }

    internal fun parseTime(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val v = value.trim()
        Regex("""^(\d+(?:\.\d+)?)ms$""").find(v)?.let { return it.groupValues[1].toDouble().toLong() }
        Regex("""^(\d+(?:\.\d+)?)s$""").find(v)?.let { return (it.groupValues[1].toDouble() * 1000).toLong() }
        // Apple-style TTML writes bare seconds: begin="10.426".
        v.toDoubleOrNull()?.let { return (it * 1000).toLong() }
        val parts = v.split(':')
        return when (parts.size) {
            2 -> (parts[0].toLongOrNull() ?: return null) * 60_000 + ((parts[1].toDoubleOrNull() ?: return null) * 1000).toLong()
            3 -> (parts[0].toLongOrNull() ?: return null) * 3_600_000 + (parts[1].toLongOrNull() ?: return null) * 60_000 +
                    ((parts[2].toDoubleOrNull() ?: return null) * 1000).toLong()
            else -> null
        }
    }

    private fun roleOf(node: XmlNode): String? =
        node.attrs.entries.firstOrNull { it.key.endsWith(":role") || it.key == "role" }?.value

    internal class XmlNode(val name: String, val attrs: Map<String, String>) {
        /** Children and text chunks in document order — the whitespace between timed
         *  word spans is significant and must not collapse into a single buffer. */
        val parts = mutableListOf<Any>()
        val children: List<XmlNode> get() = parts.filterIsInstance<XmlNode>()
        fun appendText(chunk: String) { parts += chunk }
        fun allText(): String = parts.joinToString("") { if (it is XmlNode) it.allText() else it as String }
        fun textNodes(): List<String> = parts.filterIsInstance<String>()
        fun children(name: String) = children.filter { it.name == name || it.name.endsWith(":$name") }
        fun descendants(name: String): List<XmlNode> =
            children.flatMap { child -> (if (child.name == name || child.name.endsWith(":$name")) listOf(child) else emptyList()) + child.descendants(name) }
        fun descendant(name: String) = descendants(name).firstOrNull()
        fun valueOf(vararg keys: String): String? {
            for (n in descendants("iTunesMetadata")) for (k in keys) {
                n.descendant(k)?.let { return it.allText().trim() }
            }
            return null
        }
    }

    /** Minimal XML reader: elements, attributes, text with entity decoding; comments/PI/DTD skipped. */
    internal object XmlReader {
        fun parse(input: String): XmlNode? {
            var i = 0
            var root: XmlNode? = null
            val stack = ArrayDeque<XmlNode>()
            while (i < input.length) {
                val lt = input.indexOf('<', i)
                if (lt < 0) { stack.lastOrNull()?.appendText(decode(input.substring(i))); break }
                if (lt > i) stack.lastOrNull()?.appendText(decode(input.substring(i, lt)))
                val gt = findTagEnd(input, lt + 1) ?: break
                val tag = input.substring(lt + 1, gt)
                when {
                    tag.startsWith("!--") -> i = input.indexOf("-->", gt).takeIf { it >= 0 }?.plus(3) ?: input.length
                    tag.startsWith("?") || tag.startsWith("!") -> i = gt + 1
                    tag.startsWith("/") -> { if (stack.isNotEmpty()) stack.removeLast(); i = gt + 1 }
                    else -> {
                        val selfClosing = tag.endsWith("/")
                        val body = if (selfClosing) tag.dropLast(1) else tag
                        val name = body.takeWhile { !it.isWhitespace() }.trim()
                        val attrs = parseAttrs(body.substring(name.length))
                        val node = XmlNode(name, attrs)
                        if (stack.isEmpty()) root = node else stack.last().parts.add(node)
                        if (!selfClosing) stack.addLast(node)
                        i = gt + 1
                    }
                }
            }
            return root
        }

        private fun findTagEnd(s: String, from: Int): Int? {
            var i = from; var quote: Char? = null
            while (i < s.length) {
                val c = s[i]
                if (quote != null) { if (c == quote) quote = null }
                else when (c) { '"', '\'' -> quote = c; '>' -> return i }
                i++
            }
            return null
        }

        private fun parseAttrs(raw: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            val re = Regex("""([\w:.-]+)\s*=\s*("([^"]*)"|'([^']*)')""")
            for (m in re.findAll(raw)) out[m.groupValues[1]] = decode(m.groupValues[3].ifEmpty { m.groupValues[4] })
            return out
        }

        private fun decode(s: String): String {
            if ('&' !in s) return s
            return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&#10;", "\n").replace(Regex("""&#x?([0-9A-Fa-f]+);""")) {
                    it.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: it.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: ""
                }.replace("&amp;", "&")
        }
    }
}
