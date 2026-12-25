package cord.kasane.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import cord.kasane.music.lyrics.LyricWord
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cord.kasane.music.lyrics.LyricLine
import cord.kasane.music.lyrics.LyricsDocument
import cord.kasane.music.lyrics.LyricsSyncKind
import cord.kasane.studio.theme.StudioInput
import cord.kasane.studio.theme.StudioTheme
import cord.kasane.studio.theme.StudioThemeMode
import cord.kasane.ui.screens.QueueHeading
import cord.kasane.ui.screens.StudioLyricLine
import cord.kasane.ui.screens.UpNextHeading
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class QueueLyricsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun shuffledQueueKeepsCount() {
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                Column {
                    QueueHeading(1, true, null)
                    UpNextHeading(3)
                    UpNextHeading(0)
                }
            }
        }
        rule.onNodeWithText("1 track · Shuffle on").assertExists()
        rule.onNodeWithText("Up next").assertExists()
        rule.onNodeWithText("3").assertExists()
        rule.onNodeWithText("End of queue").assertExists()
    }

    @Test fun wrappedRtlLineSeeksWithOffsetAndShowsTranslation() {
        val line = LyricLine(1250, 5500, "سطر طويل مع كلمات كثيرة ".repeat(4).trim(), translatedText = "Translation")
        val doc = LyricsDocument(listOf(line), LyricsSyncKind.LINE, "local", offsetMs = 250)
        var sought = -1L
        val position = mutableStateOf(1300L)
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Column(Modifier.width(250.dp)) {
                        StudioLyricLine(doc, line, true, 1f, position, true, onSeek = { sought = it })
                    }
                }
            }
        }
        rule.onNodeWithText(line.text).performClick()
        rule.onNodeWithText("Translation").assertExists()
        assertEquals(1500L, sought)
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun halfSungHebrewWordHighlightsItsRightHalf() {
        val text = "שלוםשלום"
        val line = LyricLine(0, 1000, text, words = listOf(LyricWord(text, 0, 1000)))
        val doc = LyricsDocument(listOf(line), LyricsSyncKind.WORD, "local")
        val position = mutableStateOf(545L)
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                StudioLyricLine(doc, line, true, 1f, position, false, onSeek = null)
            }
        }
        val pixels = rule.onNodeWithText(text, useUnmergedTree = true).captureToImage().toPixelMap()
        val ink = mutableListOf<Int>()
        val lit = mutableListOf<Int>()
        for (x in 0 until pixels.width) for (y in 0 until pixels.height) {
            val c = pixels[x, y]
            if (c.alpha > 0.6f && c.red > 0.25f) ink.add(x)
            if (c.alpha > 0.6f && c.red - c.green > 0.25f) lit.add(x)
        }
        kotlin.test.assertTrue(lit.isNotEmpty() && lit.average() > ink.average())
    }

    @Test fun parenthesizedBackgroundVocalsRenderAsSubLine() {
        val line = LyricLine(0, 4000, "Only the best (best, best)")
        val doc = LyricsDocument(listOf(line), LyricsSyncKind.LINE, "local")
        val position = mutableStateOf(1000L)
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                StudioLyricLine(doc, line, true, 1f, position, false, onSeek = null)
            }
        }
        rule.onNodeWithText("Only the best").assertExists()
        rule.onNodeWithText("best, best").assertExists()
    }

    @Test fun wordSyncedBackgroundVocalsRenderWhenActive() {
        val line = LyricLine(
            startMs = 0,
            endMs = 4000,
            text = "Only the best",
            words = listOf(
                LyricWord("Only ", 0, 500),
                LyricWord("the ", 500, 1000),
                LyricWord("best", 1000, 1800),
            ),
            backgroundText = "best, best",
            backgroundWords = listOf(
                LyricWord("best, ", 1800, 2400, isBackground = true),
                LyricWord("best", 2400, 3200, isBackground = true),
            ),
        )
        val doc = LyricsDocument(listOf(line), LyricsSyncKind.WORD, "local")
        val position = mutableStateOf(2100L)
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                StudioLyricLine(doc, line, true, 1f, position, false, onSeek = null)
            }
        }
        rule.onNodeWithText("Only the best").assertExists()
        rule.onNodeWithText("best, best").assertExists()
    }

    @Test fun explicitBadgeRendersOnlyWhenExplicit() {
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                Column {
                    cord.kasane.studio.brand.StudioTrackRow("Track A", "Artist A", {}, explicit = true)
                    cord.kasane.studio.brand.StudioTrackRow("Track B", "Artist B", {}, explicit = false)
                }
            }
        }
        rule.onNodeWithText("E", useUnmergedTree = true).assertExists()
    }

    @Test fun lineSyncedBackgroundVocalSweepsAcrossHandoff() {
        val line = LyricLine(0, 4000, "Only the best (best, best)")
        val doc = LyricsDocument(listOf(line), LyricsSyncKind.LINE, "local")
        val position = mutableStateOf(1000L)
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                StudioLyricLine(doc, line, true, 1f, position, false, onSeek = null)
            }
        }
        rule.onNodeWithText("Only the best").assertExists()
        rule.onNodeWithText("best, best").assertExists()
        rule.runOnIdle { position.value = 3200L }
        rule.onNodeWithText("best, best").assertExists()
    }

    @Test fun standaloneBackgroundLineAlignsWithLeadLine() {
        val lead = LyricLine(0, 3000, "We good, we fine, don't even try")
        val bg = LyricLine(1500, 3500, "Don't you try", isBackground = true)
        val doc = LyricsDocument(listOf(lead, bg), LyricsSyncKind.LINE, "local")
        val position = mutableStateOf(2000L)
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                Column(Modifier.width(420.dp)) {
                    StudioLyricLine(doc, lead, true, 1f, position, false, onSeek = null, stage = true, tightBottom = true)
                    StudioLyricLine(doc, bg, true, 1f, position, false, onSeek = null, stage = true, tightBottom = false)
                }
            }
        }
        val leadBounds = rule.onNodeWithText(lead.text).fetchSemanticsNode().boundsInRoot
        val bgBounds = rule.onNodeWithText(bg.text).fetchSemanticsNode().boundsInRoot
        kotlin.test.assertTrue(
            kotlin.math.abs(leadBounds.left - bgBounds.left) < 1f,
            "Expected matching left edges: lead=${leadBounds.left}, bg=${bgBounds.left}",
        )
        kotlin.test.assertTrue(
            bgBounds.top >= leadBounds.bottom,
            "Expected background line below lead line: leadBottom=${leadBounds.bottom}, bgTop=${bgBounds.top}",
        )
    }
}
