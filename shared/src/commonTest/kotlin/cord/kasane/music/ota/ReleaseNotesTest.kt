package cord.kasane.music.ota

import cord.kasane.music.ota.ReleaseNotes.Block
import cord.kasane.music.ota.ReleaseNotes.Span
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReleaseNotesTest {
    private val nightly19 = """
## Overview

- Diagnostics (Android & Desktop):
  - Added opt-in `"Send logs to GlitchTip"` action in Settings (`SentryClient.sendLogs`, redacted
    48 KB tail) protected by persistent client-side rate limits (10-minute cooldown, 5 uploads/24h,
    60s failure backoff) and hourly/deduplicated rate limiting on automatic `PlaybackError` events.
- Design System & Icons (`Kasane Studio`):
  - Fixed `KasaneIcons.SettingsFilled` center hole (`PathFillType.EvenOdd` combined outer gear +
    inner ring), weighted active `SearchFilled`/`LibraryFilled` strokes, and split
    `ThumbDownFilled` wrist cuff.
  - Replaced remaining stock Material 3 controls with **Kasane Studio** primitives: compact
- Installers: added one-line desktop installers for Linux (`scripts/install.sh`, POSIX `sh`) and
  Windows (`scripts/install.ps1`, PowerShell) with `SHA256SUMS` verification.

### Added

- **Automix (experimental)** — on-device analysis (BPM, key, energy, structure) and
  beat/loudness-aware transitions between tracks; transition explanation in the queue.
- **Listener profile and mood engine** — long-term preferences plus session mood derived from
  skips/completions, manual mood selection, offline recommendations from saved music.
- **Local music import** (files, folders, zip) with background audio analysis.
- **Channel themes / Monet-style accents**, Material 3 Expressive redesign, OLED palette.
- **Lyrics** — timing scaling for sped-up/slowed versions; offline lyric storage.
- **Opt-in diagnostics** (self-hosted GlitchTip) with redaction of cookies, tokens and paths.
- Context menus for tracks, albums and playlists; playlist picker; playback reporting.

### Changed

- Toolchain upgrade: Gradle 9.5, AGP 9.3.1.
- Infinite Home feed, offline artwork sweep, analysis preemption during playback.

### Fixed

- Layout degradation on tiling-window resize; crossfade continuity; scoring rotation;
  offline-gate closure; seek-window handling.

### Repository

- Internal agent reports, benchmark results and agent tooling are no longer tracked.
- Added the Google Sans Flex OFL license text.

**Build:** `Kasane 0.2.1-alpha (nightly)` ([`b17c98c`](https://github.com/dustincorder/kasane/commit/b17c98ca41d9a003bfeb5fe0b9a3d3a4480d8857))

See `docs/MANUAL_ACCEPTANCE.md` for the acceptance checklist.

## Changelog since [nightly-18](https://github.com/dustincorder/kasane/releases/tag/nightly-18)

- [`b17c98c`](https://github.com/dustincorder/kasane/commit/b17c98ca41d9a003bfeb5fe0b9a3d3a4480d8857) Fix SettingsFilled icon hole and expand Kasane Studio redesign across shells and controls

**Full Changelog**: https://github.com/dustincorder/kasane/compare/nightly-18...nightly-19
""".trimIndent()

    @Test fun parsesTheRealNightlyBody() {
        val blocks = ReleaseNotes.parse(nightly19)
        assertEquals(Block.Heading(2, listOf(Span.Text("Overview"))), blocks.first())
        val headings = blocks.filterIsInstance<Block.Heading>().map { it.level to it.spans.joinToString("") { s -> (s as? Span.Text)?.text ?: (s as? Span.Link)?.text.orEmpty() } }
        assertTrue(2 to "Changelog since nightly-18" in headings, headings.toString())
        assertTrue(3 to "Added" in headings)
        val commit = blocks.filterIsInstance<Block.Commit>().single()
        assertEquals("b17c98c", commit.shortSha)
        assertEquals("https://github.com/dustincorder/kasane/commit/b17c98ca41d9a003bfeb5fe0b9a3d3a4480d8857", commit.url)
        assertTrue(commit.subject.startsWith("Fix SettingsFilled icon hole"))
    }

    @Test fun nestedBulletsKeepDepthAndJoinWrappedLines() {
        val bullets = ReleaseNotes.parse(nightly19).filterIsInstance<Block.Bullet>()
        assertEquals(0, bullets[0].depth)
        val child = bullets[1]
        assertEquals(1, child.depth)
        val text = child.spans.joinToString("") { s -> when (s) { is Span.Text -> s.text; is Span.Code -> s.text; is Span.Bold -> s.text; is Span.Link -> s.text } }
        assertTrue(text.contains("48 KB tail) protected by"), text)
        assertTrue(child.spans.contains(Span.Code("SentryClient.sendLogs")))
    }

    @Test fun boldAndCodeSpans() {
        val spans = ReleaseNotes.parseInline("Replaced **Kasane Studio** with `KasaneSwitch` now")
        assertEquals(
            listOf(Span.Text("Replaced "), Span.Bold("Kasane Studio"), Span.Text(" with "), Span.Code("KasaneSwitch"), Span.Text(" now")),
            spans,
        )
    }

    @Test fun buildLineKeepsLinkedShortSha() {
        val paragraph = ReleaseNotes.parse(nightly19).filterIsInstance<Block.Paragraph>().first { p -> p.spans.any { it is Span.Bold } }
        assertEquals(Span.Bold("Build:"), paragraph.spans.first())
        assertTrue(paragraph.spans.any { it is Span.Link && it.text == "b17c98c" && it.url.endsWith("b17c98ca41d9a003bfeb5fe0b9a3d3a4480d8857") })
    }

    @Test fun fullChangelogUrlBecomesALink() {
        val spans = ReleaseNotes.parseInline("**Full Changelog**: https://github.com/dustincorder/kasane/compare/nightly-18...nightly-19")
        assertEquals(Span.Link("https://github.com/dustincorder/kasane/compare/nightly-18...nightly-19", "https://github.com/dustincorder/kasane/compare/nightly-18...nightly-19"), spans.last())
    }

    @Test fun bareUrlDropsTrailingPunctuation() {
        val spans = ReleaseNotes.parseInline("See https://example.com/x.")
        assertEquals(listOf(Span.Text("See "), Span.Link("https://example.com/x", "https://example.com/x"), Span.Text(".")), spans)
    }

    @Test fun quoteLinesMergeIntoOneBlock() {
        val blocks = ReleaseNotes.parse("> **Note:** the APK is signed\n> with an ephemeral key.\n\nAfter")
        assertEquals(2, blocks.size)
        val quote = blocks[0] as Block.Quote
        assertEquals(Span.Bold("Note:"), quote.spans.first())
        assertTrue((quote.spans.last() as Span.Text).text.endsWith("signed with an ephemeral key."))
        assertEquals(Block.Paragraph(listOf(Span.Text("After"))), blocks[1])
    }

    @Test fun rebuildLineIsABulletWithLinkedSha() {
        val body = "## Changelog since [nightly-18](https://github.com/o/r/releases/tag/nightly-18)\n\n" +
            "- Rebuild of [`abc1234`](https://github.com/o/r/commit/abc1234ff) (no new commits since `nightly-18`).\n"
        val blocks = ReleaseNotes.parse(body)
        assertEquals(2, blocks.size)
        val bullet = blocks[1] as Block.Bullet
        assertTrue(bullet.spans.contains(Span.Link("abc1234", "https://github.com/o/r/commit/abc1234ff")))
        assertTrue(bullet.spans.contains(Span.Code("nightly-18")))
    }

    @Test fun noChangelogSectionStillParses() {
        val blocks = ReleaseNotes.parse("## Overview\n\n- One\n- Two")
        assertEquals(listOf<Block>(
            Block.Heading(2, listOf(Span.Text("Overview"))),
            Block.Bullet(0, listOf(Span.Text("One"))),
            Block.Bullet(0, listOf(Span.Text("Two"))),
        ), blocks)
    }

    @Test fun crlfMatchesLf() {
        val lf = "## A\n\n- one\n  - two\n"
        assertEquals(ReleaseNotes.parse(lf), ReleaseNotes.parse(lf.replace("\n", "\r\n")))
    }

    @Test fun emptyAndBlankInputsGiveNoBlocks() {
        assertEquals(emptyList(), ReleaseNotes.parse(""))
        assertEquals(emptyList(), ReleaseNotes.parse("  \n\r\n  "))
    }

    @Test fun unknownSyntaxDegradesToParagraphText() {
        val blocks = ReleaseNotes.parse("| a | b |\n|---|---|\n[broken](nope) **unclosed `tick")
        assertEquals(1, blocks.size)
        assertTrue(blocks[0] is Block.Paragraph)
    }

    @Test fun uppercaseShaIsNormalisedInCommitRows() {
        val commit = ReleaseNotes.parse("- [`ABCDEF1`](https://x/y) Subject here").single() as Block.Commit
        assertEquals("abcdef1", commit.shortSha)
        assertEquals("Subject here", commit.subject)
    }
}
