package cord.kasane.desktop.playback

import cord.kasane.desktop.audio.AudioEngine
import cord.kasane.desktop.library.LocalLibrary
import cord.kasane.music.model.Track
import cord.kasane.music.provider.RadioPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Queue semantics against a fake engine and a fake stream source — no mpv, network or YouTube.
 * Covers the contract Android's Media3 timeline gives the phone: removing the playing track,
 * EOF advance, repeat/shuffle, radio append.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopPlayerTest {
    private fun track(id: String, title: String = "Title $id", artist: String = "Artist") =
        Track(id, title, artist, durationSeconds = 200.0)

    private class FakeEngine : AudioEngine {
        data class Load(val url: String, val userAgent: String?, val startSec: Double, val play: Boolean)
        val loads = mutableListOf<Load>()
        val volumes = mutableListOf<Double>()
        var stopped = false
        private val _status = MutableStateFlow(AudioEngine.Status())
        override val status: StateFlow<AudioEngine.Status> = _status
        private val _events = MutableSharedFlow<AudioEngine.Event>(extraBufferCapacity = 16)
        override val events: SharedFlow<AudioEngine.Event> = _events.asSharedFlow()

        override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {
            loads += Load(url, userAgent, startSec, play)
            _status.value = _status.value.copy(idle = false, paused = !play, buffering = false, positionSec = startSec, durationSec = 200.0)
        }
        override fun setPaused(paused: Boolean) { _status.value = _status.value.copy(paused = paused, idle = false) }
        override fun seek(sec: Double) { _status.value = _status.value.copy(positionSec = sec) }
        override fun setVolume(percent: Double) { volumes += percent; _status.value = _status.value.copy(volume = percent) }
        override fun stop() { stopped = true; _status.value = _status.value.copy(idle = true, paused = true) }
        override fun close() {}
        suspend fun emitEnded() = _events.emit(AudioEngine.Event.Ended)
        suspend fun emitFailed(reason: String) = _events.emit(AudioEngine.Event.Failed(reason))
    }

    private class FakeStreams : StreamSource {
        var source = "verified"
        var note = ""
        var failure: java.io.IOException? = null
        var resolveBlock: CompletableDeferred<Unit>? = null
        val resolves = mutableListOf<Pair<String, Boolean>>()
        val cutOff = mutableSetOf<String>()
        override val lastSource get() = source
        override val lastSourceNote get() = note
        override suspend fun resolve(videoId: String, forceRefresh: Boolean): PlaybackStream {
            resolves += videoId to forceRefresh
            resolveBlock?.await()
            failure?.let { throw it }
            return PlaybackStream("fake://$videoId", "ua")
        }
        override fun consumeCutOff(videoId: String) = cutOff.remove(videoId)
    }

    private class Rig(scheduler: kotlinx.coroutines.CoroutineDispatcher) {
        val scope = TestScope(scheduler + SupervisorJob())
        val engine = FakeEngine()
        val streams = FakeStreams()
        var radioPages = ArrayDeque<RadioPage>()
        val radioCalls = mutableListOf<Pair<String, String?>>()
        var radioBlock: CompletableDeferred<RadioPage>? = null
        val radio = RadioSource { id, cont ->
            radioCalls += id to cont
            radioBlock?.await() ?: radioPages.removeFirstOrNull() ?: RadioPage(emptyList(), null)
        }
        val library = LocalLibrary(createTempDirectory("kasane-test").resolve("library.json").toFile())
        val player = DesktopPlayer(scope, engine, streams, radio, library)
        fun done() = scope.cancel()
    }

    private fun rig() = Rig(UnconfinedTestDispatcher())

    private fun tracks(prefix: String, n: Int) = (1..n).map { track("$prefix$it") }

    @Test fun radioCarriesLengthForLookAhead() {
        val row = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"playlistPanelVideoRenderer":{"videoId":"abcdefghijk","lengthText":{"simpleText":"3:41"}}}"""
        ) as kotlinx.serialization.json.JsonObject
        assertEquals(221.0, cord.kasane.music.provider.CatalogJsonParser.radio(row).tracks.single().durationSeconds)
    }

    @Test fun shuffledCollectionHasNoAlreadyPlayedPrefix() = runTest {
        val r = rig()
        val items = tracks("local", 30)
        repeat(5) {
            r.player.playCollection(items, shuffle = true)
            assertEquals(0, r.player.state.value.index)
            assertEquals(items.toSet(), r.player.state.value.queue.toSet())
            r.player.toggleShuffle()
            assertEquals(items, r.player.state.value.queue)
        }
        r.done()
    }

    @Test fun replayCountsAgainButPositionTicksDoNot() = runTest {
        val r = rig()
        repeat(2) {
            r.player.playCollection(listOf(track("song")))
            r.engine.seek(100.0)
            r.engine.seek(101.0)
        }
        assertEquals(2, r.library.history.value.single().plays)
        r.done()
    }

    @Test fun singleTrackStartsRadioContext() = runTest {
        val r = rig(); r.radioPages += RadioPage(tracks("r", 5), "cont1")
        val t = track("seed")
        r.player.playTrack(t)
        assertEquals(listOf("seed") + (1..5).map { "r$it" }, r.player.state.value.queue.map { it.id })
        assertEquals(0, r.player.state.value.index)
        assertEquals("fake://seed", r.engine.loads.single().url)
        assertTrue(r.player.state.value.isPlaying)
        assertEquals("seed" to null, r.radioCalls.single())
        r.done()
    }

    @Test fun aStaleRadioPageCannotAppendToTheNextContext() = runTest {
        val r = rig()
        val slow = CompletableDeferred<RadioPage>()
        r.radioBlock = slow
        r.player.playTrack(track("a"))              // radio fetch for "a" suspends on `slow`
        r.radioBlock = null
        r.radioPages += RadioPage(tracks("b", 3), null)
        r.player.playTrack(track("x"))              // cancels the pending fetch, starts a new context
        slow.complete(RadioPage(tracks("stale", 3), null)) // the late page arrives but is dropped
        assertEquals(listOf("x", "b1", "b2", "b3"), r.player.state.value.queue.map { it.id })
        r.done()
    }

    @Test fun collectionKeepsItsOrderAndStartIndex() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 5), startIndex = 2)
        assertEquals((1..5).map { "t$it" }, r.player.state.value.queue.map { it.id })
        assertEquals(2, r.player.state.value.index)
        assertEquals("fake://t3", r.engine.loads.single().url)
        r.done()
    }

    @Test fun aSlowResolveCannotKeepTheOutgoingTrackAudible() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 3), startIndex = 0)
        assertEquals("fake://t1", r.engine.loads.single().url)
        // The new track's resolve suspends — without an immediate stop the old stream
        // would keep sounding while the UI already names the new track.
        val gate = CompletableDeferred<Unit>()
        r.streams.resolveBlock = gate
        r.player.next()
        assertEquals("t2", r.player.state.value.current?.id)
        assertTrue(r.player.state.value.isLoading)
        assertTrue(r.engine.stopped)
        assertFalse(r.player.state.value.isPlaying)
        assertEquals(1, r.engine.loads.size)
        gate.complete(Unit)
        assertEquals("fake://t2", r.engine.loads.last().url)
        r.done()
    }

    @Test fun removingThePlayingTrackPlaysTheNextOneLikeMedia3() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 3), startIndex = 0)
        r.player.removeAt(0)
        assertEquals(listOf("t2", "t3"), r.player.state.value.queue.map { it.id })
        assertEquals(0, r.player.state.value.index)
        assertEquals("fake://t2", r.engine.loads.last().url)
        assertTrue(r.engine.loads.last().play)
        r.done()
    }

    @Test fun removingThePlayingLastTrackFallsBackToThePrevious() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 2), startIndex = 1)
        r.player.removeAt(1)
        assertEquals(listOf("t1"), r.player.state.value.queue.map { it.id })
        assertEquals(0, r.player.state.value.index)
        assertEquals("fake://t1", r.engine.loads.last().url)
        r.done()
    }

    @Test fun removingTheOnlyTrackStopsTheEngine() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 1))
        r.player.removeAt(0)
        assertTrue(r.player.state.value.queue.isEmpty())
        assertEquals(-1, r.player.state.value.index)
        assertTrue(r.engine.stopped)
        assertTrue(!r.player.state.value.isPlaying)
        r.done()
    }

    @Test fun removingAroundTheCurrentTrackKeepsIt() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 4), startIndex = 2)
        r.player.removeAt(0)
        assertEquals(1, r.player.state.value.index)
        assertEquals("t3", r.player.state.value.current?.id)
        r.player.removeAt(2)
        assertEquals(1, r.player.state.value.index)
        assertEquals("t3", r.player.state.value.current?.id)
        assertEquals(1, r.engine.loads.size) // nothing reloaded for edits away from the current item
        r.done()
    }

    @Test fun endOfFileAdvancesToTheNextTrack() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 3))
        r.engine.emitEnded()
        assertEquals(1, r.player.state.value.index)
        assertEquals("fake://t2", r.engine.loads.last().url)
        r.engine.emitEnded()
        assertEquals(2, r.player.state.value.index)
        r.engine.emitEnded()
        assertTrue(!r.player.state.value.isPlaying)
        r.done()
    }

    @Test fun repeatAllWrapsAround() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 2), startIndex = 1)
        r.player.cycleRepeat() // ALL
        r.engine.emitEnded()
        assertEquals(0, r.player.state.value.index)
        assertEquals("fake://t1", r.engine.loads.last().url)
        r.done()
    }

    @Test fun moveReordersUpcomingAndPromotesAutoAddedTrackToManual() = runTest {
        val r = rig()
        val list = tracks("t", 4)
        r.player.restore(list, index = 0, positionSec = 10.0, shuffle = false, repeat = RepeatMode.OFF, volume = 1.0f, autoAddedIds = setOf("t3", "t4"))
        r.player.move(3, 1)
        assertEquals(listOf("t1", "t4", "t2", "t3"), r.player.state.value.queue.map { it.id })
        assertEquals(0, r.player.state.value.index)
        assertEquals(setOf("t3"), r.player.state.value.autoAddedIds)
        r.done()
    }

    @Test fun removeTrackSkipsPlayingTrackAndRemovesDuplicates() = runTest {
        val r = rig()
        val t1 = Track("t1", "Track 1", "A", durationSeconds = 100.0)
        val t2 = Track("t2", "Track 2", "A", durationSeconds = 100.0)
        val t3 = Track("t3", "Track 3", "A", durationSeconds = 100.0)
        r.player.playCollection(listOf(t1, t2, t1, t3), startIndex = 0)
        r.player.removeTrack("t1")
        assertEquals(listOf("t2", "t3"), r.player.state.value.queue.map { it.id })
        assertEquals(0, r.player.state.value.index)
        assertEquals("fake://t2", r.engine.loads.last().url)
        r.done()
    }

    @Test fun repeatOneReloadsTheSameTrack() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 2))
        r.player.cycleRepeat(); r.player.cycleRepeat() // ONE
        r.engine.emitEnded()
        assertEquals(0, r.player.state.value.index)
        assertEquals(2, r.engine.loads.count { it.url == "fake://t1" })
        r.done()
    }

    @Test fun aCutOffGuestStreamEndsWithAnHonestError() = runTest {
        val r = rig(); r.streams.source = "guest"; r.streams.note = "bot check"
        r.player.playCollection(tracks("t", 2))
        r.streams.cutOff += "t1"
        r.engine.emitEnded()
        assertNotEquals(null, r.player.state.value.error)
        assertTrue(r.player.state.value.error!!.contains("first part"))
        assertEquals(0, r.player.state.value.index) // did not silently skip to the next track
        r.done()
    }

    @Test fun anEngineFailureRefreshesOnceThenReports() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 1))
        r.engine.emitFailed("gone")
        assertEquals(listOf("t1" to false, "t1" to true), r.streams.resolves)
        assertNull(r.player.state.value.error)
        r.engine.emitFailed("gone again")
        assertNotEquals(null, r.player.state.value.error)
        r.done()
    }

    @Test fun aNonVerifiedSourceTellsTheUser() = runTest {
        val r = rig(); r.streams.source = "ios-hls"; r.streams.note = "webkit missing"
        r.player.playCollection(tracks("t", 1))
        assertTrue(r.player.state.value.notice!!.contains("ios-hls"))
        assertTrue(r.player.state.value.notice!!.contains("webkit missing"))
        r.done()
    }

    @Test fun nextAndPreviousStayInBounds() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 2))
        r.player.previous() // position 0 at index 0: restart, not move
        assertEquals(0, r.player.state.value.index)
        r.player.next()
        assertEquals(1, r.player.state.value.index)
        r.player.next() // at the end, repeat off: nothing happens
        assertEquals(1, r.player.state.value.index)
        r.player.seek(30.0)
        r.player.previous() // past 3 s: restart the track
        assertEquals(1, r.player.state.value.index)
        assertEquals(0.0, r.player.state.value.positionSec)
        r.player.previous() // now at 0: previous track
        assertEquals(0, r.player.state.value.index)
        r.done()
    }

    @Test fun seekPausesAndResumesThroughTheEngine() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 1))
        r.player.seek(42.0)
        assertEquals(42.0, r.engine.status.value.positionSec)
        r.player.toggle()
        assertTrue(r.engine.status.value.paused)
        r.player.toggle()
        assertTrue(!r.engine.status.value.paused)
        r.done()
    }

    @Test fun shuffleKeepsTheAnchorAndRoundTrips() = runTest {
        val r = rig()
        val items = tracks("t", 10)
        r.player.playCollection(items, startIndex = 0)
        r.player.toggleShuffle()
        val s = r.player.state.value
        assertTrue(s.shuffle)
        assertEquals("t1", s.current?.id)
        assertEquals(items.map { it.id }.toSet(), s.queue.map { it.id }.toSet())
        r.player.toggleShuffle()
        assertEquals(items.map { it.id }, r.player.state.value.queue.map { it.id })
        assertTrue(!r.player.state.value.shuffle)
        r.done()
    }

    @Test fun moveAndPlayNextEditTheQueueLikeMedia3() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 4))
        r.player.move(3, 1)
        assertEquals(listOf("t1", "t4", "t2", "t3"), r.player.state.value.queue.map { it.id })
        assertEquals(0, r.player.state.value.index)
        r.player.playNext(track("x"))
        assertEquals(listOf("t1", "x", "t4", "t2", "t3"), r.player.state.value.queue.map { it.id })
        r.player.playNext(track("t3")) // existing entry moves to index+1 instead of duplicating
        assertEquals(listOf("t1", "t3", "x", "t4", "t2"), r.player.state.value.queue.map { it.id })
        r.player.addToQueue(track("y"))
        r.player.addToQueue(track("y"))
        assertEquals(listOf("t1", "t3", "x", "t4", "t2", "y"), r.player.state.value.queue.map { it.id })
        r.done()
    }

    @Test fun radioExtendsNearTheEnd() = runTest {
        val r = rig()
        r.radioPages += RadioPage(tracks("r", 3), "cont")
        r.radioPages += RadioPage(tracks("n", 3), null)
        r.player.playTrack(track("seed"))
        // Move close to the end: loading the third-from-last track triggers the next page.
        r.player.playIndex(3)
        assertEquals(listOf("seed", "r1", "r2", "r3", "n1", "n2", "n3"), r.player.state.value.queue.map { it.id })
        assertEquals(listOf("seed" to null, "seed" to "cont"), r.radioCalls)
        r.done()
    }

    @Test fun aBlankArtistSeedGetsItsArtistFromTheRadioPage() = runTest {
        val r = rig()
        r.radioPages += RadioPage(listOf(track("seed", artist = "Real Artist")) + tracks("r", 3), null)
        r.player.playTrack(Track("seed", "Title seed", ""))
        val queue = r.player.state.value.queue
        assertEquals("Real Artist", r.player.state.value.current?.artist)
        assertEquals(200.0, r.player.state.value.current?.durationSeconds)
        assertEquals(listOf("seed", "r1", "r2", "r3"), queue.map { it.id })
        r.done()
    }

    // "Start radio" on the track that is already playing anchors there: no reload, position kept.
    @Test fun radioOnThePlayingTrackKeepsItPlaying() = runTest {
        val r = rig()
        r.radioPages += RadioPage(tracks("r", 3), null)
        r.radioPages += RadioPage(tracks("n", 3), null)
        r.player.playTrack(track("seed"))
        val loadsBefore = r.engine.loads.size
        r.player.startRadio(track("seed"))
        assertEquals(loadsBefore, r.engine.loads.size)
        assertEquals(listOf("seed") + (1..3).map { "n$it" }, r.player.state.value.queue.map { it.id })
        r.done()
    }

    @Test fun radioOnAnotherTrackStartsFromTheBeginning() = runTest {
        val r = rig()
        r.radioPages += RadioPage(tracks("r", 3), null)
        r.player.playTrack(track("a"))
        r.player.startRadio(track("b"))
        assertEquals("fake://b", r.engine.loads.last().url)
        assertEquals(0.0, r.engine.loads.last().startSec)
        r.done()
    }

    @Test fun handoffInstallsTheRemoteQueue() = runTest {
        val r = rig()
        r.player.startHandoff(tracks("h", 3), index = 1, positionSec = 12.0, play = true, shuffle = false, repeat = RepeatMode.ALL)
        val s = r.player.state.value
        assertEquals((1..3).map { "h$it" }, s.queue.map { it.id })
        assertEquals(1, s.index)
        assertEquals(RepeatMode.ALL, s.repeat)
        assertEquals(12.0, r.engine.loads.single().startSec)
        r.done()
    }

    @Test fun historyRecordsThePlayedTrack() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 2))
        // Merely loading a track is not a listen — the count waits for the shared threshold.
        assertTrue(r.library.history.value.none { it.kind == "track" })
        r.engine.seek(35.0) // crosses the 30 s threshold on the fake engine
        assertEquals(listOf("t1"), r.library.history.value.filter { it.kind == "track" }.map { it.track.id })
        r.done()
    }

    @Test fun selectingAnotherTrackUnderRepeatOneLoadsItRightAway() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 2))
        r.player.cycleRepeat(); r.player.cycleRepeat() // ONE
        r.player.playIndex(1)
        assertEquals("fake://t2", r.engine.loads.last().url)
        r.done()
    }

    /**
     * The reported defect: with repeat-one on, picking another track left mpv streaming the old
     * one to its end when the new track's stream failed to resolve — the state had already moved,
     * so the stale `end-file` then reloaded the *new* track ("starts after the old one ends").
     * A failed switch must stop the engine instead of playing the previous track behind the UI.
     */
    @Test fun aFailedSwitchStopsTheOldTrackInsteadOfPlayingItToTheEnd() = runTest {
        val r = rig()
        r.player.playCollection(tracks("t", 2))
        r.player.cycleRepeat(); r.player.cycleRepeat() // ONE
        r.streams.failure = java.io.IOException("offline")
        r.player.playIndex(1)
        val s = r.player.state.value
        assertEquals("t2", s.current?.id)
        assertNotEquals(null, s.error)
        assertTrue(r.engine.stopped)
        // Nothing plays, so no stale end-of-file arrives; the user retries explicitly.
        r.streams.failure = null
        r.player.toggle()
        assertEquals("fake://t2", r.engine.loads.last().url)
        r.done()
    }

    @Test fun toggleAfterAnErrorRetriesTheLoad() = runTest {
        val r = rig()
        r.streams.failure = java.io.IOException("offline")
        r.player.playCollection(tracks("t", 1))
        assertNotEquals(null, r.player.state.value.error)
        r.streams.failure = null
        r.player.toggle()
        assertEquals(2, r.streams.resolves.size)
        assertNull(r.player.state.value.error)
        r.done()
    }

    /** Startup restore: the saved queue lands paused at its position without a resolve; play reloads from there. */
    @Test fun restoreKeepsSavedPositionWhileIdle() = runTest {
        val r = rig()
        r.player.restore(tracks("t", 3), 1, 42.5, shuffle = true, repeat = RepeatMode.ONE, volume = 0.6f)
        val s = r.player.state.value
        assertEquals(listOf("t1", "t2", "t3"), s.queue.map { it.id })
        assertEquals(1, s.index)
        assertEquals(42.5, s.positionSec)
        assertEquals(true, s.shuffle)
        assertEquals(RepeatMode.ONE, s.repeat)
        assertEquals(0.6f, s.volume)
        assertEquals(false, s.isPlaying)
        assertEquals(emptyList(), r.engine.loads)
        // An idle engine status tick (here from setVolume) must not clobber the restored position.
        r.engine.setVolume(50.0)
        assertEquals(42.5, r.player.state.value.positionSec)
        r.player.toggle()
        assertEquals("fake://t2", r.engine.loads.single().url)
        assertEquals(42.5, r.engine.loads.single().startSec)
        r.done()
    }

    /** End to end: a stored snapshot restores into the player, and flush() writes the live state back. */
    @Test fun persistenceRestoresAndFlushes() = runTest {
        val store = cord.kasane.music.playback.JsonPlaybackStateStore(
            java.io.File(createTempDirectory("pb").toFile(), "playback.json"))
        store.write(cord.kasane.music.playback.PersistedPlaybackState(
            queue = tracks("t", 3), index = 1, positionMs = 42_100,
            volume = 0.4f, shuffle = true, repeat = "all"))
        val r = rig()
        val p = PlaybackPersistence(r.player, store, r.scope)
        assertEquals("t2", r.player.state.value.current?.id)
        assertEquals(42.1, r.player.state.value.positionSec, 0.001)
        assertEquals(RepeatMode.ALL, r.player.state.value.repeat)
        r.player.playIndex(2)
        p.flush()
        val back = store.read()!!
        assertEquals(2, back.index)
        assertEquals(listOf("t1", "t2", "t3"), back.queue.map { it.id })
        assertTrue(back.wasPlaying)
        r.done()
    }

    /** A slider slam past the threshold glides to the target — never an instant blast. */
    @Test fun aBigVolumeJumpRampsInsteadOfSnapping() = runTest {
        val r = rig()
        r.player.setVolume(0.05f)
        r.scope.advanceUntilIdle()
        assertTrue(r.engine.volumes.size > 1, "ramp must apply several steps, got ${r.engine.volumes}")
        assertEquals(5.0, r.engine.volumes.last(), 0.001)
        assertTrue(r.engine.volumes.first() > 5.0)
        r.done()
    }

    /** Steps under the threshold apply immediately — slider drags stay responsive. */
    @Test fun aSmallVolumeStepAppliesImmediately() = runTest {
        val r = rig()
        r.player.setVolume(0.95f)
        assertEquals(1, r.engine.volumes.size)
        assertEquals(95.0, r.engine.volumes.single(), 0.001)
        r.done()
    }

    /** Retargeting mid-ramp cancels the old glide and lands on the newest value. */
    @Test fun aNewerVolumeTargetWinsMidRamp() = runTest {
        val r = rig()
        r.player.setVolume(0.2f)
        r.scope.testScheduler.advanceTimeBy(80)
        r.player.setVolume(0.9f)
        r.scope.advanceUntilIdle()
        assertEquals(90.0, r.engine.volumes.last(), 0.001)
        assertTrue(r.player.state.value.volume > 0.85f)
        r.done()
    }

    @Test fun smartMixReranksWhenAnalysesArriveWithoutRefetchingRadio() = runTest {
        val root = createTempDirectory("kasane-smart-rerank").toFile()
        val dispatcher = UnconfinedTestDispatcher()
        val scope = TestScope(dispatcher + SupervisorJob())
        val fakeEngine = FakeEngine()
        val streams = FakeStreams()
        val radioCalls = mutableListOf<Pair<String, String?>>()
        val candidateTracks = listOf(
            track("t_bad", artist = "Artist A"),
            track("t_mid", artist = "Artist B"),
            track("t_best", artist = "Artist C"),
        )
        val radio = RadioSource { id, cont ->
            radioCalls += id to cont
            RadioPage(candidateTracks, null)
        }
        val library = LocalLibrary(root.resolve("library.json"))
        val analysis = cord.kasane.desktop.analysis.DesktopAnalysis(root.resolve("analysis"))
        val settings = cord.kasane.desktop.DesktopSettings(root.resolve("settings.json"))
        val offline = cord.kasane.desktop.offline.DesktopOffline(root.resolve("offline"), okhttp3.OkHttpClient(), scope, settings, { null })
        val intelligence = cord.kasane.desktop.intelligence.DesktopIntelligence(root.resolve("intel"), scope, analysis.cache)
        val automix = DesktopAutomix(analysis, offline, intelligence, radio)
        val overlap = cord.kasane.desktop.audio.OverlapEngine(scope = scope) { fakeEngine }
        val player = DesktopPlayer(scope, overlap, streams, radio, library, overlap = overlap, automix = automix)
        player.mixSettings = cord.kasane.music.automix.AutomixSettings(
            mode = cord.kasane.music.automix.MixMode.SMART_MIX,
            onlineCandidates = true,
        )
        try {
            player.playTrack(track("t_cur", artist = "Seed"))
            scope.advanceUntilIdle()
            val radioCallsBefore = radioCalls.size
            assertTrue(radioCallsBefore >= 1, "initial radio fetch happened")
            assertEquals(4, player.state.value.queue.size)

            // Analyses arrive AFTER initial ranking: t_best matches 120 BPM / C major / -10 dB; t_bad clashes.
            val curA = cord.kasane.music.analysis.TrackAnalysis(
                version = cord.kasane.music.analysis.TrackAnalysis.ALGO_VERSION,
                durationSec = 200f, bpm = 120f, keyTonic = 0, keyMinor = false, keyConfidence = 0.8f, energyDb = -10f,
                beatSections = listOf(cord.kasane.music.analysis.BeatSection(0f, 200f, 120f, 0f, 0.9f)),
            )
            val bestA = curA.copy(keyTonic = 7) // perfect fifth
            val badA = curA.copy(bpm = 90f, keyTonic = 6, keyMinor = true, energyDb = -28f)
            analysis.cache.put("t_cur", curA, 512)
            analysis.cache.put("t_best", bestA, 512)
            analysis.cache.put("t_bad", badA, 512)
            analysis.cache.put("t_mid", badA, 512)

            // Trigger a status tick on the playing track — Smart Mix must re-rank with the new analyses
            // without hitting radio again.
            fakeEngine.seek(10.0)
            scope.advanceUntilIdle()

            assertEquals("t_best", player.state.value.queue.getOrNull(1)?.id, "best outro->intro match promoted to next slot")
            assertEquals(radioCallsBefore, radioCalls.size, "re-rank must reuse bounded anchor radio cache")
        } finally {
            analysis.close()
            overlap.close()
            scope.cancel()
            root.deleteRecursively()
        }
    }

    @Test fun smartMixDoesNotPrefetchFarRadioTracksWhenUserPlaylistIsAhead() = runTest {
        val root = createTempDirectory("kasane-smart-prefetch-gate").toFile()
        val dispatcher = UnconfinedTestDispatcher()
        val scope = TestScope(dispatcher + SupervisorJob())
        val fakeEngine = FakeEngine()
        val streams = FakeStreams()
        val requestedIds = mutableListOf<String>()
        val radio = RadioSource { _, _ ->
            RadioPage(listOf(track("r_far_1"), track("r_far_2"), track("r_far_3")), null)
        }
        val library = LocalLibrary(root.resolve("library.json"))
        val analysis = cord.kasane.desktop.analysis.DesktopAnalysis(root.resolve("analysis"))
        val settings = cord.kasane.desktop.DesktopSettings(root.resolve("settings.json"))
        val offline = cord.kasane.desktop.offline.DesktopOffline(root.resolve("offline"), okhttp3.OkHttpClient(), scope, settings, { null })
        val intelligence = cord.kasane.desktop.intelligence.DesktopIntelligence(root.resolve("intel"), scope, analysis.cache)
        val automix = DesktopAutomix(analysis, offline, intelligence, radio, requestAnalysis = { list ->
            requestedIds += list.map { it.id }
        })
        val overlap = cord.kasane.desktop.audio.OverlapEngine(scope = scope) { fakeEngine }
        val player = DesktopPlayer(scope, overlap, streams, radio, library, overlap = overlap, automix = automix)
        player.mixSettings = cord.kasane.music.automix.AutomixSettings(
            mode = cord.kasane.music.automix.MixMode.SMART_MIX,
            onlineCandidates = true,
        )
        try {
            player.playCollection(tracks("u", 10))
            scope.advanceUntilIdle()
            assertTrue(requestedIds.none { it.startsWith("r_far_") }, "must not analyze far radio candidates while user tracks are ahead: $requestedIds")
        } finally {
            analysis.close()
            overlap.close()
            scope.cancel()
            root.deleteRecursively()
        }
    }

    @Test fun selectRadioChipReplacesFutureRadioTailAndPreservesUserTracks() = runTest {
        val dispatcher = UnconfinedTestDispatcher()
        val scope = TestScope(dispatcher + SupervisorJob())
        val engine = FakeEngine()
        val streams = FakeStreams()
        val allChip = cord.kasane.music.provider.RadioChip("All", "RDAMVMseed", "pAll", selected = true)
        val familiarChip = cord.kasane.music.provider.RadioChip("Familiar", "RDATfam", "pFam", selected = false)
        val library = LocalLibrary(createTempDirectory("kasane-chip").resolve("library.json").toFile())
        val player = DesktopPlayer(
            scope = scope,
            engine = engine,
            streams = streams,
            radio = RadioSource { _, _ ->
                RadioPage(listOf(track("seed"), track("r1"), track("r2")), "tok1", listOf(allChip, familiarChip))
            },
            library = library,
            radioTuner = { _, pl, pr ->
                assertEquals("RDATfam", pl)
                assertEquals("pFam", pr)
                RadioPage(listOf(track("seed"), track("f1"), track("f2")), "tok2", listOf(allChip.copy(selected = false), familiarChip.copy(selected = true)))
            },
        )
        try {
            player.playTrack(track("seed"))
            scope.advanceUntilIdle()
            assertEquals(listOf("seed", "r1", "r2"), player.state.value.queue.map { it.id })
            player.playNext(track("user_pick"))
            assertEquals(listOf("seed", "user_pick", "r1", "r2"), player.state.value.queue.map { it.id })

            player.selectRadioChip(familiarChip)
            scope.advanceUntilIdle()

            assertEquals(listOf("seed", "user_pick", "f1", "f2"), player.state.value.queue.map { it.id })
            assertEquals(false, player.state.value.radioChips.first().selected)
            assertEquals(true, player.state.value.radioChips.last().selected)
        } finally {
            scope.cancel()
        }
    }

    @Test fun preferAudioTracksRunsResolverOnRadioPages() = runTest {
        val dispatcher = UnconfinedTestDispatcher()
        val scope = TestScope(dispatcher + SupervisorJob())
        val engine = FakeEngine()
        val streams = FakeStreams()
        var resolverCalls = 0
        val library = LocalLibrary(createTempDirectory("kasane-audio-filter").resolve("library.json").toFile())
        val player = DesktopPlayer(
            scope = scope,
            engine = engine,
            streams = streams,
            radio = RadioSource { _, _ ->
                RadioPage(listOf(track("seed"), track("ugc_vid")), null)
            },
            library = library,
            preferAudioTracks = { true },
            resolveRadioAudio = { list, seedId ->
                resolverCalls++
                assertEquals("seed", seedId)
                list.map { if (it.id == "ugc_vid") track("atv_song") else it }
            },
        )
        try {
            player.playTrack(track("seed"))
            scope.advanceUntilIdle()
            assertEquals(1, resolverCalls)
            assertEquals(listOf("seed", "atv_song"), player.state.value.queue.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test fun desktopAutomixRankTailSkipsFreshRadioWhenQueueHasEnoughSystemTracks() = runTest {
        val root = createTempDirectory("kasane-drift-guard").toFile()
        val scope = TestScope(UnconfinedTestDispatcher() + SupervisorJob())
        var radioCalls = 0
        val radio = RadioSource { _, _ ->
            radioCalls++
            RadioPage(tracks("fresh", 5), null)
        }
        val analysis = cord.kasane.desktop.analysis.DesktopAnalysis(root.resolve("analysis"))
        val settings = cord.kasane.desktop.DesktopSettings(root.resolve("settings.json"))
        val offline = cord.kasane.desktop.offline.DesktopOffline(root.resolve("offline"), okhttp3.OkHttpClient(), scope, settings, { null })
        val intelligence = cord.kasane.desktop.intelligence.DesktopIntelligence(root.resolve("intel"), scope, analysis.cache)
        val automix = DesktopAutomix(analysis, offline, intelligence, radio)
        try {
            val queued = tracks("sys", 12)
            val picks = automix.rankTail(
                anchor = track("current"),
                settings = cord.kasane.music.automix.AutomixSettings(mode = cord.kasane.music.automix.MixMode.SMART_MIX, onlineCandidates = true),
                recent = emptyList(),
                exclude = emptySet(),
                count = 5,
                queuedSystem = queued,
            )
            assertEquals(0, radioCalls, "must reuse queued system tail without drifting into a new radio()")
            assertEquals(5, picks.size)
        } finally {
            analysis.close()
            scope.cancel()
            root.deleteRecursively()
        }
    }

    @Test fun autoSkipDoesNotLoopWhenEngineSeekUndershootsIntoShortInterval() = runTest {
        val root = createTempDirectory("kasane-autoskip-loop").toFile()
        val scope = TestScope(UnconfinedTestDispatcher() + SupervisorJob())
        var seekCount = 0
        val statusFlow = MutableStateFlow(AudioEngine.Status())
        val eventsFlow = MutableSharedFlow<AudioEngine.Event>(extraBufferCapacity = 16)
        val engine = object : AudioEngine {
            override val status: StateFlow<AudioEngine.Status> = statusFlow
            override val events: SharedFlow<AudioEngine.Event> = eventsFlow.asSharedFlow()
            override fun load(url: String, userAgent: String?, startSec: Double, play: Boolean) {
                statusFlow.value = AudioEngine.Status(positionSec = startSec, durationSec = 213.0, paused = !play, idle = false, buffering = false)
            }
            override fun setPaused(paused: Boolean) { statusFlow.value = statusFlow.value.copy(paused = paused, idle = false) }
            override fun seek(sec: Double) {
                seekCount++
                // Simulate Bluetooth A2DP latency undershooting below endSec (44.03) but within the 0.35s ack window.
                statusFlow.value = statusFlow.value.copy(positionSec = 43.78)
            }
            override fun setVolume(percent: Double) { statusFlow.value = statusFlow.value.copy(volume = percent) }
            override fun stop() { statusFlow.value = statusFlow.value.copy(idle = true, paused = true) }
            override fun close() {}
        }
        val library = LocalLibrary(root.resolve("library.json"))
        val player = DesktopPlayer(
            scope = scope,
            engine = engine,
            streams = FakeStreams(),
            radio = RadioSource { _, _ -> RadioPage(emptyList(), null) },
            library = library,
            skippedIntervals = { id, _ ->
                if (id == "HfpR4tAmI7E") listOf(cord.kasane.music.playback.SkipInterval(43.598, 44.03)) else emptyList()
            },
        )
        try {
            player.playTrack(Track("HfpR4tAmI7E", "Love Me Not", "Ravyn Lenae", durationSeconds = 213.0))
            scope.advanceUntilIdle()
            statusFlow.value = statusFlow.value.copy(positionSec = 43.65)
            scope.advanceUntilIdle()
            assertEquals(1, seekCount, "auto-skip should fire once when entering [43.598, 44.03]")
            // Further ticks inside the skipped interval after undershoot must never re-trigger seek.
            statusFlow.value = statusFlow.value.copy(positionSec = 43.84)
            scope.advanceUntilIdle()
            statusFlow.value = statusFlow.value.copy(positionSec = 43.90)
            scope.advanceUntilIdle()
            assertEquals(1, seekCount, "auto-skip must not loop on undershot post-seek ticks")
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }

    @Test fun playTrackAutoSwitchesVideoToOfficialAudioAndReseedsRadio() = runTest {
        val root = createTempDirectory("kasane-swap-video").toFile()
        val scope = TestScope(UnconfinedTestDispatcher() + SupervisorJob())
        val engine = FakeEngine()
        val streams = FakeStreams()
        val radioSeeds = mutableListOf<String>()
        val official = Track("atv-1", "Lovers Rock", "TV Girl", durationSeconds = 213.0, videoType = "MUSIC_VIDEO_TYPE_ATV")
        val player = DesktopPlayer(
            scope = scope,
            engine = engine,
            streams = streams,
            radio = RadioSource { id, _ -> radioSeeds += id; RadioPage(emptyList(), null) },
            library = LocalLibrary(root.resolve("library.json")),
            preferAudioTracks = { true },
            resolveTrackAudio = { if (it.id == "omv-1") official else it },
        )
        try {
            val video = Track("omv-1", "TV Girl - Lovers Rock (Official Music Video)", "TV Girl", durationSeconds = 214.0, videoType = "MUSIC_VIDEO_TYPE_OMV")
            player.playTrack(video)
            scope.advanceUntilIdle()
            assertEquals("atv-1", player.state.value.current?.id)
            assertEquals(listOf("atv-1" to false), streams.resolves)
            assertTrue(radioSeeds.lastOrNull() == "atv-1", "radio should re-seed on official song, got $radioSeeds")
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }
}
