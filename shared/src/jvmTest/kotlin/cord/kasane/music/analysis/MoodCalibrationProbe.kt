package cord.kasane.music.analysis

import cord.kasane.music.profile.Mood
import cord.kasane.music.profile.TrackMoodClassifier
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test

/**
 * Calibration harness for KI-79 — NOT a regression test: skips unless KASANE_MOODREF points at
 * a directory of decoded f32le mono 44100Hz fixtures + labels.json. Prints the measured feature
 * and mood vectors per reference track; the baked assertions live in MoodReferenceTest.
 */
class MoodCalibrationProbe {

    @Test fun probe() {
        val dir = System.getenv("KASANE_MOODREF") ?: return
        val labels = File(dir, "labels.json").readText()
        val entries = Regex(""""id":"([^"]+)","mood":"([^"]+)","title":"([^"]+)","note":"([^"]*)"""")
            .findAll(labels).map { it.destructured }.toList()
        val report = StringBuilder("=== MOOD CALIBRATION PROBE — ${entries.size} reference tracks\n")
        for ((id, expected, title, note) in entries) {
            val raw = File(dir, "$id.f32").readBytes()
            val pcm = FloatArray(raw.size / 4)
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(pcm)
            val analyzer = StreamingAnalyzer(44100)
            analyzer.feed(pcm)
            val a = analyzer.result()
            val mv = TrackMoodClassifier.classify(a)
            val dbg = " fluxNorm=%.3f centroid=%.0f".format(analyzer.debugFluxNormMean(), analyzer.debugCentroidHz())
            val top3 = Mood.entries.sortedByDescending { mv[it] }.take(3)
                .joinToString(" ") { "${it.name}=%.2f".format(mv[it]) }
            report.append("| $id | $expected | bpm=${a.bpm?.let { "%.0f".format(it) } ?: "-"} | " +
                "energyDb=%.1f | lufs=%.1f | lra=%.1f | dance=%.2f | val=%.2f | aro=%.2f | ${a.keyName} | %s | got=${mv.dominant} conf=%.2f |$dbg| $title\n"
                    .format(a.energyDb, a.lufsI, a.loudnessRange, a.danceability, a.valence, a.arousal, top3, mv.confidence))
        }
        java.io.File("$dir/report.txt").writeText(report.toString())
        println(report)
    }
}
