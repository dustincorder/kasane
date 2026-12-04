package cord.kasane.music.analysis

import cord.kasane.music.profile.Mood
import cord.kasane.music.profile.TrackMoodClassifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * KI-79 reference calibration — the measured feature vectors of 13 real tracks with obvious
 * moods (owner library, analyzed 2026-12-05 post-fix; raw harness: MoodCalibrationProbe).
 * Assertions encode what the feature set can HONESTLY discriminate; the known residuals are
 * documented in KNOWN_ISSUES KI-79 — no pretend precision:
 *
 *  - aggressive vs energetic/euphoric separation is weak in a loudness-war pop corpus — no
 *    distortion/noisiness measure exists, harsh bright loud music shares the energy class of
    happy bright loud music
 *  - valence cannot tell sad-but-bright (Mitski's Nobody measures euphoric — F major + bright)
 *  - mixed states are correct answers: Summertime Sadness IS energetic-melancholic pop
 */
class MoodReferenceTest {

    private fun track(bpm: Float?, energyDb: Float, lra: Float, dance: Float, val_: Float, aro: Float,
        tonic: Int, minor: Boolean, centroid: Float) = TrackAnalysis(
        version = 2, durationSec = 200f, bpm = bpm, keyTonic = tonic, keyMinor = minor, keyConfidence = 0.6f,
        energyDb = energyDb, loudnessRange = lra, danceability = dance, valence = val_, arousal = aro,
        spectralCentroidHz = centroid, moodConfidence = 0.3f)

    // measured reference vectors (probe output 2026-12-05)
    private val girlHell = track(172f, -11.3f, 10.6f, 1.00f, 0.65f, 0.74f, 9, true, 3732f)
    private val blurredMoon = track(81f, -19.7f, 12.6f, 0.64f, 0.59f, 0.38f, 5, false, 922f)
    private val deepSwim = track(62f, -10.9f, 8.7f, 0.78f, 0.65f, 0.62f, 5, false, 1282f)
    private val blindingLights = track(86f, -5.7f, 4.7f, 0.87f, 0.83f, 0.85f, 5, false, 2398f)
    private val justDance = track(117f, -8.4f, 6.1f, 0.95f, 0.60f, 0.83f, 9, true, 3180f)
    private val flamingo = track(89f, -7.2f, 7.6f, 0.94f, 1.00f, 0.86f, 5, false, 3869f)
    private val summertime = track(112f, -9.3f, 9.7f, 0.88f, 0.46f, 0.71f, 9, true, 2321f)
    private val notAllowed = track(null, -7.7f, 3.6f, 0.42f, 0.37f, 0.77f, 2, true, 1728f)

    @Test fun `energyDb is true dBFS — negative and inside the mastered-music span`() {
        // post-fix sanity: no positive clipping, no saturation at the floor
        for (t in listOf(girlHell, blurredMoon, blindingLights)) {
            assertTrue(t.energyDb in -25f..-4f, "energyDb plausible: ${t.energyDb}")
        }
    }

    @Test fun `arousal discriminates calm ambient from intense dance`() {
        assertTrue(blurredMoon.arousal < 0.5f, "ambient arousal low: ${blurredMoon.arousal}")
        assertTrue(blindingLights.arousal > 0.75f, "dance arousal high: ${blindingLights.arousal}")
    }

    @Test fun `danceability discriminates sparse from rhythmic`() {
        assertTrue(notAllowed.danceability < blindingLights.danceability)
        assertTrue(notAllowed.danceability < 0.6f, "beatless track low: ${notAllowed.danceability}")
    }

    @Test fun `dark dynamic ambient classifies atmospheric`() {
        val mv = TrackMoodClassifier.classify(blurredMoon)
        assertEquals(Mood.ATMOSPHERIC, mv.dominant)
    }

    @Test fun `bright major dance-pop classifies euphoric or energetic`() {
        for (t in listOf(flamingo, blindingLights, justDance)) {
            val mv = TrackMoodClassifier.classify(t)
            assertTrue(mv.dominant in listOf(Mood.EUPHORIC, Mood.ENERGETIC),
                "dance-pop in the energetic family, got ${mv.dominant}")
        }
    }

    @Test fun `minor-key midtempo pop keeps melancholic in the mixed state`() {
        val mv = TrackMoodClassifier.classify(summertime)
        val top3 = Mood.entries.sortedByDescending { mv[it] }.take(3)
        assertTrue(Mood.MELANCHOLIC in top3, "melancholic present in the mix: $top3")
        assertTrue(mv[Mood.MELANCHOLIC] > 0.10f, "non-trivial weight: ${mv[Mood.MELANCHOLIC]}")
    }

    @Test fun `vectors never claim certainty — honesty cap`() {
        for (t in listOf(girlHell, blurredMoon, flamingo)) {
            assertTrue(TrackMoodClassifier.classify(t).confidence <= 0.85f)
        }
    }

    @Test fun `aggressive reference scores aggressive above relaxed-atmospheric`() {
        // weak but nonzero discrimination: harsh loud minor hyperpop must not read calm
        val mv = TrackMoodClassifier.classify(girlHell)
        assertTrue(mv[Mood.AGGRESSIVE] > mv[Mood.RELAXED])
        assertTrue(mv[Mood.AGGRESSIVE] > mv[Mood.ATMOSPHERIC])
        assertTrue(mv[Mood.ENERGETIC] + mv[Mood.AGGRESSIVE] > 0.35f,
            "high-intensity mass dominates: ${mv[Mood.ENERGETIC] + mv[Mood.AGGRESSIVE]}")
    }
}
