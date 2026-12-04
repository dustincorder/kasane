package cord.kasane.desktop.playback

import cord.kasane.desktop.audio.AudioEngine
import cord.kasane.desktop.library.LocalLibrary
import cord.kasane.music.model.Track
import cord.kasane.music.playback.QueuePolicy
import cord.kasane.music.provider.RadioPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

/** Radio paging for radio contexts; `SharedOnlineCatalog::radioPage` in the app, a fake in tests. */
fun interface RadioSource {
    suspend fun radioPage(videoId: String, continuation: String?): RadioPage
}

enum class RepeatMode { OFF, ALL, ONE }

data class PlayerState(
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val volume: Float = 1f,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val error: String? = null,
    /** A short, self-clearing message, e.g. that another device changed the volume. */
    val notice: String? = null,
    /** Confident leading-silence of the playing file; lyrics shift by this much (music-video intros). */
    val introOffsetMs: Long = 0,
) {
    val current: Track? get() = queue.getOrNull(index)
    val canNext: Boolean get() = index + 1 < queue.size || (repeat == RepeatMode.ALL && queue.isNotEmpty())
    val canPrevious: Boolean get() = index > 0 || positionSec > 3
}

/**
 * The desktop playback owner: Kasane's queue semantics (shared [QueuePolicy]),
 * YouTube radio for single-track starts, and one URL at a time handed to mpv.
 */
class DesktopPlayer(
    private val scope: CoroutineScope,
    private val engine: AudioEngine,
    private val streams: StreamSource,
    private val radio: RadioSource,
    private val library: LocalLibrary,
    /** Fired when a track actually begins loading, for the write-through offline cache. */
    private val onPlayed: (Track) -> Unit = {},
    /** Fired once per track when the listen crosses the shared count threshold (history + watch report). */
    private val onCountedPlay: (track: Track, stream: PlaybackStream?, positionSec: Double, durationSec: Double) -> Unit = { _, _, _, _ -> },
    /** User-chosen scrobble pump; null keeps the feature inert. */
    private val scrobbler: cord.kasane.music.scrobble.Scrobbler? = null,
    /** Raw listening facts for the intelligence layer (MI-2): PLAY when playback of a track
     *  actually starts, SKIP on a manual jump away before the end, COMPLETION on natural end.
     *  Facts only — replay detection and session grouping are the sink's job. */
    private val listenSink: (cord.kasane.music.profile.ListeningEvent) -> Unit = {},
) {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    /** Queue entries started as a radio context, and the context that may still append to it. */
    private var radioContext: String? = null
    private var radioContinuation: String? = null
    private var radioSeed: Track? = null
    private var radioJob: Job? = null
    private var loadJob: Job? = null
    private var unshuffled: List<Track>? = null
    private var refreshedFor: String? = null
    /** The stream that fed the engine for the current track; its tracking URLs report the counted play. */
    private var lastStream: PlaybackStream? = null
    /** Track ids already counted toward history this run — a repeat does not recount. */
    private val countedPlays = mutableSetOf<String>()
    /** Which path served the current track (verified, ios-hls, guest); for diagnostics. */
    val lastSource: String get() = streams.lastSource
    /** Why the verified path was skipped for the current track, if it was (no URLs or credentials in it). */
    val lastSourceNote: String get() = streams.lastSourceNote

    private companion object {
        const val VOLUME_RAMP_THRESHOLD = 0.20f
        const val VOLUME_RAMP_MS = 200L
        const val VOLUME_RAMP_STEPS = 10
    }

    init {
        scope.launch {
            engine.status.collect { s ->
                _state.update { it.copy(
                    // An idle engine reports positionSec=0: keep the player's own — it may be
                    // a restored position waiting for the user to press play. While a new track
                    // is loading, the dying stream's status is stale — keep our position too.
                    positionSec = if (s.idle || it.isLoading) it.positionSec else s.positionSec,
                    durationSec = if (s.durationSec > 0) s.durationSec else it.durationSec,
                    isPlaying = !s.paused && !s.idle, isLoading = it.isLoading && s.idle || s.buffering,
                    volume = (s.volume / 100.0).toFloat(), introOffsetMs = s.introSilenceMs)
                }
                if (crossfadeSec > 0 && !s.idle && s.durationSec > 0 && !s.paused) {
                    val remaining = s.durationSec - s.positionSec
                    val edge = minOf(s.positionSec, remaining)
                    val factor = (edge / crossfadeSec).coerceIn(0.0, 1.0)
                    // NOT `_state.value.volume` as the base: that mirrors the engine level the fade
                    // itself just scaled — feeding it back collapses the volume to zero within seconds.
                    // No `factor < 1` gate either: at factor 1 the target IS the user volume, which
                    // is what restores full level after the fade instead of sticking at ~96%.
                    val scaled = (userVolumeLevel * 100 * factor).toInt()
                    if (kotlin.math.abs(scaled - s.volume) > 2) engine.setVolume(scaled.toDouble())
                }
                if (!s.idle && !s.buffering) _state.update { it.copy(isLoading = false) }
                // Autoskip a muted MV intro: silencedetect reports the boundary as ffmpeg chews
                // through the opening seconds; jump there once instead of playing dead air.
                // Sounded intros (a scored scene) are not silence and stay untouched — see KI-63.
                if (s.introSilenceMs > 0 && !s.idle) {
                    val boundarySec = s.introSilenceMs / 1000.0
                    if (s.positionSec < boundarySec - 0.25 && s.positionSec < 10.0 && introSkipDoneFor != _state.value.current?.id) {
                        introSkipDoneFor = _state.value.current?.id
                        engine.seek(boundarySec)
                    }
                }
                if (!s.paused && !s.idle) scrobbler?.playbackProgress(s.positionSec, s.durationSec)
                // A listen counts once the position crosses the shared threshold — never on load or a skip.
                val track = _state.value.current
                if (track != null && !s.idle && track.id !in countedPlays &&
                    cord.kasane.music.playback.PlayThreshold.counts(s.positionSec, track.durationSeconds)) {
                    countedPlays += track.id
                    library.recordPlayed(track)
                    onCountedPlay(track, lastStream, s.positionSec, s.durationSec.takeIf { it > 0 } ?: track.durationSeconds)
                }
            }
        }
        scope.launch {
            engine.events.collect { event ->
                when (event) {
                    AudioEngine.Event.Ended -> onEnded()
                    is AudioEngine.Event.Failed -> onFailed(event.reason)
                }
            }
        }
    }

    /** A track from search/home: a new context of its own, followed by its radio. */
    fun playTrack(track: Track) {
        val current = _state.value.current
        if (!QueuePolicy.startsNewContext(current?.id, track.id, forcedRadio = false)) { if (!_state.value.isPlaying) toggle(); return }
        startRadio(track)
    }

    fun startRadio(track: Track) {
        val s = _state.value
        unshuffled = null
        if (QueuePolicy.anchoredRadio(s.queue, s.index, track.id) != null) {
            // Radio on the playing track: it keeps playing at its position, the feed replaces the tail.
            _state.update { it.copy(queue = it.queue.take(it.index + 1), shuffle = false, error = null) }
        } else {
            val start = QueuePolicy.newContext(track)
            setQueue(start.items, start.startIndex, shuffle = false)
        }
        val context = UUID.randomUUID().toString()
        radioContext = context
        radioSeed = track
        radioContinuation = null
        // A mix entry in history, relaunchable later like on Android.
        library.recordPlayed(track, kind = "mix")
        loadRadio(context, track.id, null)
    }

    /** A list (album, playlist, liked songs) in its own order; shuffle only picks the start. */
    fun playCollection(tracks: List<Track>, startIndex: Int = 0, shuffle: Boolean = false) {
        val start = QueuePolicy.collectionStart(tracks, shuffle) { (0 until it).random() } ?: return
        radioContext = null
        radioSeed = null
        unshuffled = null
        setQueue(start.items, if (shuffle) start.startIndex else startIndex.coerceIn(0, start.items.lastIndex), shuffle = false)
        if (shuffle) toggleShuffle()
    }

    private fun setQueue(items: List<Track>, index: Int, shuffle: Boolean) {
        _state.update { it.copy(queue = items, index = index, shuffle = shuffle, error = null) }
        loadCurrent(0.0, play = true)
    }

    private fun loadRadio(context: String, videoId: String, continuation: String?) {
        radioJob?.cancel()
        radioJob = scope.launch {
            val page = try { radio.radioPage(videoId, continuation) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
            if (!QueuePolicy.acceptRadioPage(context, setOf(radioContext))) return@launch
            radioContinuation = page.continuation
            _state.update { s ->
                val additions = QueuePolicy.radioAppend(s.queue.map { it.id }.toSet(),
                    QueuePolicy.dropSeedAliases(page.tracks, radioSeed), QueuePolicy.LIMIT - s.queue.size)
                s.copy(queue = s.queue + additions)
            }
        }
    }

    private fun maybeExtendRadio() {
        val s = _state.value
        val context = radioContext ?: return
        val seed = radioSeed ?: return
        if (s.queue.size - s.index <= 3 && radioJob?.isActive != true && radioContinuation != null) {
            loadRadio(context, seed.id, radioContinuation)
        }
    }

    private fun loadCurrent(startSec: Double, play: Boolean, forceRefresh: Boolean = false) {
        val track = _state.value.current ?: return
        loadJob?.cancel()
        _state.update { it.copy(isLoading = true, error = null, positionSec = startSec, durationSec = track.durationSeconds) }
        // Cut the outgoing stream BEFORE resolving the new one: the resolve can take seconds
        // (verified path, dead keep-alive) and the UI already names the new track — silence is
        // better than the old song playing on. Every no-op case (ended/failed/idle) is harmless.
        runCatching { engine.stop() }
        loadJob = scope.launch {
            try {
                val stream = streams.resolve(track.id, forceRefresh)
                if (_state.value.current?.id != track.id) return@launch
                lastStream = stream
                engine.load(stream.url, stream.userAgent, startSec, play)
                if (streams.lastSource != "verified" && streams.lastSource != "offline") {
                    val why = streams.lastSourceNote.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    notify("Verified playback unavailable$why — playing the ${streams.lastSource} stream instead.")
                }
                onPlayed(track)
                runCatching {
                    listenSink(cord.kasane.music.profile.ListeningEvent(
                        type = cord.kasane.music.profile.ListenEventType.PLAY,
                        trackId = track.id, artist = track.artist,
                        positionMs = 0, durationMs = (track.durationSeconds * 1000).toLong(),
                        source = cord.kasane.music.profile.ListenSource.OTHER,
                        timestampMs = System.currentTimeMillis()))
                }
                scrobbler?.trackStarted(cord.kasane.music.scrobble.ScrobbleTrack.of(track))
                maybeExtendRadio()
            } catch (e: CancellationException) { throw e
            } catch (e: IOException) {
                // The state already names the new track; without a stop, mpv keeps streaming the
                // previous one to its end (and under repeat-one the stale end-of-file then reloads
                // the new track — "the old song plays out, the pick starts only after").
                runCatching { engine.stop() }
                _state.update { it.copy(isLoading = false, isPlaying = false, error = e.message ?: "This track could not be played.") }
            }
        }
    }

    private fun onEnded() {
        scrobbler?.trackStopped()
        val endedTrack = _state.value.current
        if (endedTrack != null) {
            runCatching {
                val durMs = (endedTrack.durationSeconds * 1000).toLong()
                listenSink(cord.kasane.music.profile.ListeningEvent(
                    type = cord.kasane.music.profile.ListenEventType.COMPLETION,
                    trackId = endedTrack.id, artist = endedTrack.artist,
                    positionMs = durMs, durationMs = durMs,
                    source = cord.kasane.music.profile.ListenSource.OTHER,
                    timestampMs = System.currentTimeMillis()))
            }
        }
        val s = _state.value
        val id = s.current?.id
        if (id != null && streams.consumeCutOff(id)) {
            val why = lastSourceNote.takeIf { it.isNotBlank() }?.let { " Verified playback was unavailable ($it)." }.orEmpty()
            _state.update { it.copy(isPlaying = false, isLoading = false, error = "YouTube stopped this guest stream after its first part.$why") }
            return
        }
        when {
            s.repeat == RepeatMode.ONE -> loadCurrent(0.0, play = true)
            s.index + 1 < s.queue.size -> moveTo(s.index + 1)
            s.repeat == RepeatMode.ALL && s.queue.isNotEmpty() -> moveTo(0)
            else -> _state.update { it.copy(isPlaying = false) }
        }
    }

    /** A signed URL can expire mid-session; reload it once at the same position, then report. */
    private fun onFailed(reason: String) {
        val s = _state.value
        val id = s.current?.id ?: return
        if (refreshedFor != id) {
            refreshedFor = id
            loadCurrent(s.positionSec, play = true, forceRefresh = true)
        } else {
            _state.update { it.copy(isLoading = false, isPlaying = false, error = "Playback failed: $reason") }
        }
    }

    private fun moveTo(index: Int, play: Boolean = true) {
        _state.update { it.copy(index = index) }
        refreshedFor = null
        loadCurrent(0.0, play)
    }

    fun toggle() {
        val s = _state.value
        if (s.current == null) return
        if (s.error != null || (!s.isPlaying && engine.status.value.idle)) loadCurrent(s.positionSec, play = true)
        else engine.setPaused(s.isPlaying)
    }

    fun pause() { if (_state.value.isPlaying) engine.setPaused(true) }

    fun next() {
        val s = _state.value
        // A manual jump away before the shared fraction counts as a skip for the offline
        // recommender; letting the track end naturally never does.
        val current = s.current
        if (current != null && s.durationSec > 0 && s.positionSec < s.durationSec * 0.5 && s.isPlaying) {
            library.recordSkip(current)
        }
        if (current != null && s.durationSec > 0 && s.positionSec < s.durationSec - 1.0 && s.isPlaying) {
            // Any manual jump away before the natural end is a skip fact for the profile —
            // early vs late classification is derived inside the shared model.
            runCatching {
                listenSink(cord.kasane.music.profile.ListeningEvent(
                    type = cord.kasane.music.profile.ListenEventType.SKIP,
                    trackId = current.id, artist = current.artist,
                    positionMs = (s.positionSec * 1000).toLong(), durationMs = (s.durationSec * 1000).toLong(),
                    source = cord.kasane.music.profile.ListenSource.OTHER,
                    timestampMs = System.currentTimeMillis()))
            }
        }
        if (s.index + 1 < s.queue.size) moveTo(s.index + 1)
        else if (s.repeat == RepeatMode.ALL && s.queue.isNotEmpty()) moveTo(0)
    }

    fun previous() {
        val s = _state.value
        if (s.positionSec > 3 || s.index <= 0) seek(0.0) else moveTo(s.index - 1)
    }

    fun seek(sec: Double) {
        _state.update { it.copy(positionSec = sec) }
        engine.seek(sec)
    }

    /** Groundwork crossfade (spec §6): seconds of fade-out/fade-in around a track change, 0 = off.
     *  mpv plays one file per instance — true overlapping crossfade is impossible without a second
     *  decoder; this is the honest fade-out→fade-in minimum, opt-in via settings. */
    @Volatile var crossfadeSec: Double = 0.0
    /** The user's chosen volume, written only by user-facing entry points — never by engine
     *  feedback — so the crossfade scaler always multiplies the intended level, not its own output. */
    @Volatile private var userVolumeLevel: Float = 1f
    private var volumeJob: Job? = null
    /** The track whose muted intro was already skipped — the seek must fire once, not fight the user. */
    private var introSkipDoneFor: String? = null

    /**
     * Small steps apply at once; a jump past [VOLUME_RAMP_THRESHOLD] glides to the
     * target over [VOLUME_RAMP_MS] — a remote slider slam from near-mute to full
     * must not blast instantly. A newer call restarts the glide from the level
     * the engine last reported, so the latest target always wins mid-ramp.
     */
    fun setVolume(volume: Float) {
        val target = volume.coerceIn(0f, 1f)
        userVolumeLevel = target
        val from = _state.value.volume
        volumeJob?.cancel()
        if (kotlin.math.abs(target - from) <= VOLUME_RAMP_THRESHOLD) {
            engine.setVolume(target * 100.0)
            return
        }
        volumeJob = scope.launch {
            repeat(VOLUME_RAMP_STEPS) { i ->
                engine.setVolume((from + (target - from) * (i + 1) / VOLUME_RAMP_STEPS) * 100.0)
                if (i + 1 < VOLUME_RAMP_STEPS) kotlinx.coroutines.delay(VOLUME_RAMP_MS / VOLUME_RAMP_STEPS)
            }
        }
    }

    fun playIndex(index: Int) { if (index in _state.value.queue.indices) moveTo(index) }

    fun addToQueue(track: Track) {
        val s = _state.value
        if (s.queue.isEmpty()) return playCollection(listOf(track))
        if (s.queue.none { it.id == track.id }) _state.update { it.copy(queue = it.queue + track) }
    }

    fun playNext(track: Track) {
        val s = _state.value
        if (s.queue.isEmpty()) return playCollection(listOf(track))
        val existing = s.queue.indexOfFirst { it.id == track.id }.takeIf { it >= 0 }
        if (existing == s.index) return
        val target = QueuePolicy.nextInsertionIndex(s.index, existing, s.queue.size)
        val without = s.queue.toMutableList().apply { if (existing != null) removeAt(existing) }
        val current = s.queue[s.index]
        without.add(target.coerceIn(0, without.size), track)
        _state.update { it.copy(queue = without, index = without.indexOfFirst { t -> t.id == current.id }) }
    }

    fun removeAt(index: Int) {
        val s = _state.value
        if (index !in s.queue.indices) return
        if (index != s.index) {
            _state.update { it.copy(queue = s.queue.filterIndexed { i, _ -> i != index }, index = QueuePolicy.indexAfterRemove(s.index, index)) }
            return
        }
        // Removing the track that is playing: the item after it takes its place, like Media3 on Android.
        val queue = s.queue.filterIndexed { i, _ -> i != index }
        if (queue.isEmpty()) {
            engine.stop()
            unshuffled = null
            _state.update { it.copy(queue = emptyList(), index = -1, isPlaying = false, isLoading = false, positionSec = 0.0, durationSec = 0.0) }
            return
        }
        val nextIndex = index.coerceAtMost(queue.lastIndex)
        _state.update { it.copy(queue = queue, index = nextIndex) }
        refreshedFor = null
        loadCurrent(0.0, play = s.isPlaying || s.isLoading)
    }

    fun move(from: Int, to: Int) {
        val s = _state.value
        val (f, t) = QueuePolicy.validMove(s.queue.size, from, to) ?: return
        val list = s.queue.toMutableList().apply { add(t, removeAt(f)) }
        _state.update { it.copy(queue = list, index = QueuePolicy.indexAfterMove(s.index, f, t)) }
    }

    /** Shuffle reorders what is still to come, keeping the current track; turning it off restores the order. */
    fun toggleShuffle() {
        val s = _state.value
        val current = s.current ?: return
        if (!s.shuffle) {
            unshuffled = s.queue
            val upcoming = s.queue.drop(s.index + 1).shuffled()
            _state.update { it.copy(queue = s.queue.take(s.index + 1) + upcoming, shuffle = true) }
        } else {
            val original = unshuffled?.filter { t -> s.queue.any { it.id == t.id } }
                ?.let { base -> base + s.queue.filter { t -> base.none { it.id == t.id } } } ?: s.queue
            unshuffled = null
            _state.update { it.copy(queue = original, index = original.indexOfFirst { it.id == current.id }, shuffle = false) }
        }
    }

    fun cycleRepeat() = _state.update { it.copy(repeat = RepeatMode.entries[(it.repeat.ordinal + 1) % 3]) }

    fun clearError() = _state.update { it.copy(error = null) }

    private var noticeJob: Job? = null
    fun notify(message: String) {
        _state.update { it.copy(notice = message) }
        noticeJob?.cancel()
        noticeJob = scope.launch { kotlinx.coroutines.delay(3_000); _state.update { s -> if (s.notice == message) s.copy(notice = null) else s } }
    }

    /** Connect handoff target: start a queue at a position, resolving media locally. */
    fun startHandoff(queue: List<Track>, index: Int, positionSec: Double, play: Boolean, shuffle: Boolean, repeat: RepeatMode) {
        radioContext = null
        unshuffled = null
        _state.update { it.copy(queue = queue, index = index.coerceIn(0, queue.lastIndex), shuffle = shuffle, repeat = repeat, error = null) }
        refreshedFor = null
        loadCurrent(positionSec, play)
    }

    /**
     * Startup restore: the saved queue, position and modes land in state without resolving
     * media — offline-safe, so the restored Now Playing shows before any network is ready.
     * Playback stays paused; [toggle] then reloads the current track from [positionSec].
     */
    fun restore(queue: List<Track>, index: Int, positionSec: Double, shuffle: Boolean, repeat: RepeatMode, volume: Float) {
        radioContext = null
        unshuffled = null
        _state.update {
            it.copy(
                queue = queue,
                index = index.coerceIn(-1, queue.lastIndex),
                positionSec = positionSec.coerceAtLeast(0.0),
                durationSec = queue.getOrNull(index)?.durationSeconds ?: 0.0,
                isPlaying = false, isLoading = false,
                volume = volume.coerceIn(0f, 1f),
                shuffle = shuffle, repeat = repeat, error = null,
            )
        }
        userVolumeLevel = volume.coerceIn(0f, 1f)
        engine.setVolume(volume.coerceIn(0f, 1f) * 100.0)
    }
}
