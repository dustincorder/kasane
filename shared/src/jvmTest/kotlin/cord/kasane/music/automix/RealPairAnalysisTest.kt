package cord.kasane.music.automix

import cord.kasane.music.analysis.TrackAnalysis
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test

/** Analyses of two REAL songs (Daft Punk - Around the World, Gorillaz - Feel Good Inc.) as the desktop analyzer produced them live. */
class RealPairAnalysisTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun load(id: String): TrackAnalysis {
        val root = json.parseToJsonElement(checkNotNull(javaClass.getResourceAsStream("/analysis/real_pair_2026-12-09.json")).readBytes().decodeToString()) as JsonObject
        return json.decodeFromJsonElement(TrackAnalysis.serializer(), root.getValue(id))
    }
    @Test fun theRealPairHasAMeasuredMatchAndAnUnanalyzedIncomingIsReportedHonestly() {
        val a = load("Jb6gcoR266U"); val b = load("NxxjLD2pmlk")
        val settings = AutomixSettings(mode = MixMode.AUTOMIX, crossfadeSec = 8.0)
        val sc = AutomixEngine.score(MixTrack("a", "Daft Punk", a), MixTrack("b", "Gorillaz", b), settings)
        kotlin.test.assertNotNull(AutomixTools.measuredMatchPercent(a, b, sc.score), "both analyses exist, so the match is measured")
        val pts = AutomixEngine.transitionPoints(a, b, 8.0)
        val half = AutomixTools.planExecution(a, null, pts)
        kotlin.test.assertTrue("not analyzed" in half.reason, half.reason)
        kotlin.test.assertEquals(null, AutomixTools.measuredMatchPercent(a, null, 0.5))
    }
}
