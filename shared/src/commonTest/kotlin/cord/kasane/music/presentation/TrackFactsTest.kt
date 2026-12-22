package cord.kasane.music.presentation

import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.metadata.TrackMetadata
import cord.kasane.music.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrackFactsTest {
    private val track = Track("abcdefghijk", "Title", "Artist", album = "Album", durationSeconds = 221.0)
    private fun analysis(bpm: Float? = 128.4f, tonic: Int = 8, minor: Boolean = true, confidence: Float = 0.8f) =
        TrackAnalysis(version = 1, durationSec = 220f, bpm = bpm, keyTonic = tonic, keyMinor = minor, keyConfidence = confidence)

    @Test fun showsTempoAndKeyOnlyWhenAnalysedConfidently() {
        val f = TrackFacts.of(track, analysis())
        assertEquals(128, f.tempoBpm); assertEquals("Ab minor", f.key)
    }

    @Test fun neverGuessesWithoutAnAnalysisOrWithoutConfidence() {
        assertNull(TrackFacts.of(track, null).tempoBpm); assertNull(TrackFacts.of(track, null).key)
        assertNull(TrackFacts.of(track, analysis(bpm = null)).tempoBpm)
        assertNull(TrackFacts.of(track, analysis(confidence = 0.2f)).key)
        assertNull(TrackFacts.of(track, analysis(tonic = -1)).key)
    }

    @Test fun lengthPrefersTheTrackThenTheAnalysis() {
        assertEquals(221, TrackFacts.of(track, analysis()).lengthSeconds)
        assertEquals(220, TrackFacts.of(track.copy(durationSeconds = 0.0), analysis()).lengthSeconds)
        assertNull(TrackFacts.of(track.copy(durationSeconds = 0.0), null).lengthSeconds)
    }

    @Test fun availabilityFollowsTheSaveStateAndLocalFiles() {
        assertEquals(Availability.Online, TrackFacts.of(track, null).availability)
        assertEquals(Availability.SavedOnDevice, TrackFacts.of(track, null, OfflineState.SAVED).availability)
        assertEquals(Availability.Saving, TrackFacts.of(track, null, OfflineState.DOWNLOADING).availability)
        assertEquals(Availability.Saving, TrackFacts.of(track, null, OfflineState.QUEUED).availability)
        assertEquals(Availability.SaveFailed, TrackFacts.of(track, null, OfflineState.FAILED).availability)
        assertEquals(Availability.LocalFile, TrackFacts.of(track.copy(isLocal = true), null).availability)
    }

    @Test fun releaseFactsUseOnlyMetadataStoredForThisTrack() {
        val metadata = TrackMetadata(track.id, "Release", "2024-06", null, emptyList(), null, null)
        val facts = TrackFacts.of(track.copy(album = null), null, metadata = metadata)
        assertEquals("Release", facts.album)
        assertEquals("2024", facts.releaseYear)
        assertNull(TrackFacts.of(track, null, metadata = metadata.copy(trackId = "other")).releaseYear)
        assertNull(TrackFacts.of(track, null, metadata = metadata.copy(releaseDate = "unknown")).releaseYear)
    }

    @Test fun albumIsPassedThroughAndBlankMeansUnknown() {
        assertEquals("Album", TrackFacts.of(track, null).album)
        assertNull(TrackFacts.of(track.copy(album = " "), null).album)
    }
}
