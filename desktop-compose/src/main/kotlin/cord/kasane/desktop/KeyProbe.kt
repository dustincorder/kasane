package cord.kasane.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempDirectory

/**
 * `--key-probe` — reference calibration of the key detector on real-world tracks with
 * established keys. Plays each reference headless (mpv null audio, scratch dir), waits for
 * the analysis cache, prints measured key/bpm/confidence next to the ground truth.
 * Judgement is left to the reader: octave-folded BPM ambiguities are musically honest;
 * the key/tonic/mode is what Temperley must get right.
 */
data class KeyRef(val query: String, val expectKey: String)

fun runKeyProbe(): Int = runBlocking {
    val refs = listOf(
        KeyRef("Michael Jackson Billie Jean", "F# minor"),
        KeyRef("Beatles Let It Be", "C major"),
        KeyRef("Eagles Hotel California", "B minor"),
        KeyRef("Nirvana Smells Like Teen Spirit", "F minor"),
    )
    val root = createTempDirectory("kasane-keyprobe").toFile()
    DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
        for (ref in refs) {
            val results = runCatching {
                app.catalog.search(ref.query, cord.kasane.music.model.CatalogKind.SONG, null).tracks
            }.getOrDefault(emptyList())
            val track = results.firstOrNull { it.durationSeconds in 120.0..420.0 } ?: results.firstOrNull()
            if (track == null) { println("probe: ${ref.query} — SEARCH EMPTY"); continue }
            app.player.playTrack(track)
            val deadline = System.currentTimeMillis() + 100_000
            var found: cord.kasane.music.analysis.TrackAnalysis? = null
            while (System.currentTimeMillis() < deadline) {
                val a = app.analysis.cache.get(track.id)
                if (a != null) { found = a; break }
                delay(1_500)
            }
            if (found != null) {
                println("probe: \"${track.title}\" — expected ${ref.expectKey} | measured ${found.keyName} " +
                    "conf=${"%.2f".format(found.keyConfidence)} bpm=${found.bpm} tuning=${found.tuningCents}c")
            } else {
                println("probe: \"${track.title}\" — ANALYSIS TIMEOUT (expected ${ref.expectKey})")
            }
        }
    }
    0
}
