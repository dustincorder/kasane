package cord.kasane.music.neural

import cord.kasane.music.analysis.Segment
import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.analysis.VocalSection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MusicExcerptsTest {
    @Test fun spansTheBodyWithoutSilenceOrVoiceHeavyIntro() {
        val stream = MusicExcerpts(100)
        repeat(80) { n -> stream.feed(FloatArray(300) { if (n == 40) 0f else (n + 1) / 100f }) }
        val dsp = TrackAnalysis(1, durationSec = 240f, structure = listOf(
            Segment(0f, 65f, Segment.MID, Segment.LBL_INTRO),
            Segment(65f, 205f, Segment.MID, Segment.LBL_BODY),
            Segment(205f, 240f, Segment.LOW, Segment.LBL_OUTRO),
        ), vocalSections = listOf(VocalSection(0f, 65f, .95f)))
        val selected = stream.select(dsp)!!
        assertEquals(900, selected.size)
        val ids = selected.asList().chunked(300).map { it.distinct().single() }
        assertTrue(ids.all { it in .23f.. .69f })
        assertTrue(ids.last() - ids.first() >= .3f)
    }

    @Test fun noResultForSilenceOrIsolatedTransient() {
        val stream = MusicExcerpts(100)
        stream.feed(FloatArray(6000) { if (it % 300 == 0) 1f else 0f })
        assertNull(stream.select(TrackAnalysis(1)))
    }
}
