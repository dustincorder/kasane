package cord.kasane.desktop.ui

import cord.kasane.music.profile.Mood
import cord.kasane.music.profile.MoodMode
import cord.kasane.music.profile.MoodVector
import cord.kasane.music.profile.SessionMood
import cord.kasane.ui.components.MoodPresentation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MoodPresentationTest {
    @Test
    fun uniformZeroConfidenceAutoDoesNotFabricateCategory() {
        val summary = MoodPresentation.summarize(SessionMood())
        assertEquals(MoodMode.AUTO, summary.mode)
        assertFalse(summary.hasSignal)
        assertTrue(summary.components.isEmpty())
        assertEquals("Mood · Auto", summary.chipLabel)
    }

    @Test
    fun mixedSessionSurfacesMultipleCategoriesAndNormalizedPercents() {
        val vec = MoodVector.of(
            Mood.RELAXED to 0.50f,
            Mood.ATMOSPHERIC to 0.35f,
            Mood.MELANCHOLIC to 0.15f,
            confidence = 0.65f,
        )
        val summary = MoodPresentation.summarize(SessionMood(mode = MoodMode.AUTO, vector = vec))
        assertTrue(summary.hasSignal)
        assertTrue(summary.isMixed)
        assertEquals(listOf(Mood.RELAXED, Mood.ATMOSPHERIC), summary.components.map { it.mood })
        assertEquals(100, summary.components.sumOf { it.percent })
        assertEquals("Auto · Relaxed + Atmospheric", summary.chipLabel)
    }

    @Test
    fun manualOverrideIsDistinctFromAutoAndSupportsThreeWayBlend() {
        val manualVec = MoodVector.of(
            Mood.ENERGETIC to 0.45f,
            Mood.EUPHORIC to 0.35f,
            Mood.FOCUSED to 0.20f,
            confidence = 1f,
        )
        val session = SessionMood().overrideWith(manualVec, nowMs = 1_000L)
        val summary = MoodPresentation.summarize(session)
        assertEquals(MoodMode.MANUAL, summary.mode)
        assertEquals(3, summary.components.size)
        assertEquals(100, summary.components.sumOf { it.percent })
        assertEquals("Manual · Energetic + Euphoric +1", summary.chipLabel)
    }

    @Test
    fun trackMoodRespectsConfidenceAndDetectsCloseMixes() {
        assertNull(MoodPresentation.trackLabel(null))
        assertNull(MoodPresentation.trackLabel(MoodVector.uniform(confidence = 0.10f)))

        val single = MoodVector.of(Mood.FOCUSED to 0.80f, Mood.RELAXED to 0.20f, confidence = 0.70f)
        assertEquals("Focused", MoodPresentation.trackLabel(single))

        val mixed = MoodVector.of(Mood.ENERGETIC to 0.46f, Mood.EUPHORIC to 0.38f, Mood.AGGRESSIVE to 0.16f, confidence = 0.75f)
        assertEquals("Energetic · Euphoric", MoodPresentation.trackLabel(mixed))
    }
}
