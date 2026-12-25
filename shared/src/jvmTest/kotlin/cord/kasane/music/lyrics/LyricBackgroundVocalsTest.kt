package cord.kasane.music.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricBackgroundVocalsTest {

    @Test fun lrcSplitsInlineParenthesizedBackgroundVocals() {
        val doc = LrcParser.parse("[00:05.00]Only the best (best, best)", "test")!!
        val line = doc.lines.single()
        assertEquals("Only the best", line.text)
        assertEquals("best, best", line.backgroundText)
        assertFalse(line.isBackground)
        assertTrue(line.backgroundWords.isEmpty())
    }

    @Test fun splitsFullWidthParentheses() {
        val doc = LrcParser.parse("[00:05.00]君が好き（大好き）", "test")!!
        val line = doc.lines.single()
        assertEquals("君が好き", line.text)
        assertEquals("大好き", line.backgroundText)
        assertFalse(line.isBackground)
    }

    @Test fun wholeLineParenthesesBecomeStandaloneBackgroundLine() {
        val doc = LrcParser.parse("[00:05.00](Ooh, yeah)", "test")!!
        val line = doc.lines.single()
        assertEquals("Ooh, yeah", line.text)
        assertTrue(line.isBackground)
        assertNull(line.backgroundText)
    }

    @Test fun enhancedLrcPartitionsWordSyncedBackgroundVocals() {
        val doc = LrcParser.parse(
            "[00:10.00]<00:10.00>Only <00:10.50>the <00:11.00>best <00:11.50>(best, <00:12.00>best)",
            "test",
        )!!
        val line = doc.lines.single()
        assertEquals(LyricsSyncKind.WORD, doc.syncKind)
        assertEquals("Only the best", line.text)
        assertEquals("best, best", line.backgroundText)
        assertFalse(line.isBackground)
        assertEquals(3, line.words.size)
        assertEquals(listOf("Only ", "the ", "best"), line.words.map { it.text })
        assertEquals(2, line.backgroundWords.size)
        assertEquals(listOf("best, ", "best"), line.backgroundWords.map { it.text })
        assertTrue(line.backgroundWords.all { it.isBackground })
        assertEquals(11_500L, line.backgroundWords[0].startMs)
        assertEquals(12_000L, line.backgroundWords[1].startMs)
    }

    @Test fun wordSpanningParenBoundarySplitsCleanly() {
        val line = LyricLine(
            startMs = 0,
            endMs = 2000,
            text = "best(yeah)",
            words = listOf(LyricWord("best(yeah)", 0, 2000)),
        )
        val split = LyricBackgroundVocals.splitLine(line)
        assertEquals("best", split.text)
        assertEquals("yeah", split.backgroundText)
        assertEquals(listOf("best"), split.words.map { it.text })
        assertEquals(listOf("yeah"), split.backgroundWords.map { it.text })
        assertTrue(split.backgroundWords.single().isBackground)
    }

    @Test fun ttmlExtractsTimedBackgroundWordsAndStripsOuterParens() {
        val ttml = """<?xml version="1.0"?>
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" itunes:timing="Word">
            <body><div>
              <p begin="00:01.000" end="00:04.000" ttm:agent="v1">
                <span begin="00:01.000" end="00:01.500">I </span><span begin="00:01.500" end="00:02.000">feel </span><span begin="00:02.000" end="00:03.000">good</span>
                <span ttm:role="x-bg"><span begin="00:03.000" end="00:03.500">(hey)</span></span>
              </p>
            </div></body></tt>""".trimIndent()
        val doc = TtmlParser.parse(ttml, "amll-db")!!
        val line = doc.lines.single()
        assertEquals(3, line.words.size)
        assertEquals("hey", line.backgroundText)
        assertEquals(1, line.backgroundWords.size)
        assertEquals(LyricWord("hey", 3000, 3500, isBackground = true), line.backgroundWords.single())
    }

    @Test fun ttmlStandaloneBackgroundParagraphMarksIsBackground() {
        val ttml = """<tt itunes:timing="Word"><body><div>
            <p begin="00:01.000" end="00:02.000">
                <span ttm:role="x-bg"><span begin="00:01.000" end="00:02.000">(yeah yeah)</span></span>
            </p></div></body></tt>"""
        val doc = TtmlParser.parse(ttml, "t")!!
        val line = doc.lines.single()
        assertTrue(line.isBackground)
        assertEquals("yeah yeah", line.text)
        assertEquals(1, line.words.size)
        assertEquals("yeah yeah", line.words.single().text)
    }

    @Test fun lyricsPlusSeparatesIsBackgroundSyllabusEntries() {
        val json = """{
            "type": "Word",
            "lyrics": [{
                "time": 1000,
                "duration": 2000,
                "text": "Only the best (best)",
                "syllabus": [
                    {"time": 1000, "duration": 400, "text": "Only "},
                    {"time": 1400, "duration": 400, "text": "the "},
                    {"time": 1800, "duration": 400, "text": "best "},
                    {"time": 2200, "duration": 600, "text": "(best)", "isBackground": true}
                ]
            }]
        }"""
        val doc = LyricsPlusParser.parse(json, "lyricsplus")!!
        val line = doc.lines.single()
        assertEquals("Only the best", line.text)
        assertEquals("best", line.backgroundText)
        assertEquals(3, line.words.size)
        assertEquals(1, line.backgroundWords.size)
        assertEquals("best", line.backgroundWords.single().text)
        assertTrue(line.backgroundWords.single().isBackground)
    }

    @Test fun inlineAndStandaloneBgTagsAreHandled() {
        val doc = LrcParser.parse(
            "[00:01.00]Keep going [bg:echo echo]\n[00:03.00]Second line\n[00:04.00][bg:ooh ah]",
            "test",
        )!!
        assertEquals(2, doc.lines.size)
        assertEquals("Keep going", doc.lines[0].text)
        assertEquals("echo echo", doc.lines[0].backgroundText)
        assertEquals("Second line", doc.lines[1].text)
        assertEquals("ooh ah", doc.lines[1].backgroundText)
    }

    @Test fun unbalancedAndTinyParensStayUntouched() {
        val unbalanced = LyricBackgroundVocals.splitLine(LyricLine(0, 1000, "Hello (world"))
        assertEquals("Hello (world", unbalanced.text)
        assertNull(unbalanced.backgroundText)

        val tiny = LyricBackgroundVocals.splitLine(LyricLine(0, 1000, "Plan (a) works"))
        assertEquals("Plan (a) works", tiny.text)
        assertNull(tiny.backgroundText)
    }

    @Test fun scaleForRecordingScalesBackgroundWords() {
        val doc = LyricsDocument(
            lines = listOf(
                LyricLine(
                    startMs = 1000,
                    endMs = 3000,
                    text = "Main",
                    words = listOf(LyricWord("Main", 1000, 2000)),
                    backgroundText = "echo",
                    backgroundWords = listOf(LyricWord("echo", 2000, 3000, isBackground = true)),
                ),
            ),
            syncKind = LyricsSyncKind.WORD,
            providerId = "test",
        )
        // 100s source -> 80s target = 0.8x
        val scaled = LyricsSync.scaleForRecording(doc, lyricsDurationMs = 100_000, trackDurationMs = 80_000)
        assertTrue(scaled.timeScaled)
        assertEquals(1600L, scaled.lines.single().backgroundWords.single().startMs)
        assertEquals(2400L, scaled.lines.single().backgroundWords.single().endMs)
    }

    @Test fun ttmlDirectBackgroundSpanTimingExtendsLineEnd() {
        val ttml = """<tt itunes:timing="Word"><body><div>
            <p begin="00:01.000" end="00:04.000">
                <span begin="00:01.000" end="00:03.000">Lead</span>
                <span ttm:role="x-bg" begin="00:03.000" end="00:04.500">(yeah)</span>
            </p></div></body></tt>"""
        val doc = TtmlParser.parse(ttml, "amll-db")!!
        val line = doc.lines.single()
        assertEquals("yeah", line.backgroundText)
        assertEquals(1, line.backgroundWords.size)
        assertEquals(LyricWord("yeah", 3000L, 4500L, isBackground = true), line.backgroundWords.single())
        assertEquals(4500L, line.endMs)
    }

    @Test fun backgroundTimingWindowCoversAllThreeModes() {
        val timedBg = LyricLine(
            startMs = 1000L, endMs = 4000L, text = "Only the best",
            backgroundText = "best, best",
            backgroundWords = listOf(LyricWord("best, ", 3000L, 3500L, true), LyricWord("best", 3500L, 4500L, true)),
        )
        assertEquals(3000L to 4500L, LyricsSync.backgroundTimingWindow(timedBg))

        val leadTimedUntimedBg = LyricLine(
            startMs = 1000L, endMs = 5000L, text = "La la la",
            words = listOf(LyricWord("La", 1000L, 1500L), LyricWord("la", 1500L, 2000L), LyricWord("la", 2000L, 3000L)),
            backgroundText = "laaa laaa",
        )
        assertEquals(3000L to 5000L, LyricsSync.backgroundTimingWindow(leadTimedUntimedBg))

        val lineSynced = LyricLine(startMs = 0L, endMs = 4000L, text = "Only the best", backgroundText = "best, best")
        val window = LyricsSync.backgroundTimingWindow(lineSynced)
        assertTrue(window != null && window.first in 1400L..3120L && window.second == 4000L)
    }

    @Test fun activeLinesTracksOverlappingStandaloneAndTrailingInlineBackgrounds() {
        val doc = LyricsDocument(
            lines = listOf(
                LyricLine(0L, 4000L, "Main line"),
                LyricLine(2000L, 3500L, "ooh yeah", isBackground = true),
                LyricLine(5000L, 7000L, "Next line", backgroundText = "echo",
                    backgroundWords = listOf(LyricWord("echo", 6500L, 8500L, isBackground = true))),
                LyricLine(7500L, 9500L, "Following line"),
            ),
            syncKind = LyricsSyncKind.WORD,
            providerId = "test",
        )
        // Both overlapping standalone bg line (1) and still-singing lead line (0) are active.
        assertEquals(setOf(0, 1), LyricsSync.activeLines(doc, 2500L))
        // Trailing inline bg word from line 2 stays active while line 3 begins.
        assertEquals(setOf(2, 3), LyricsSync.activeLines(doc, 8000L))
    }
}
