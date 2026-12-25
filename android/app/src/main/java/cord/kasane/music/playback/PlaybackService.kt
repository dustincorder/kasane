package cord.kasane.music.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import cord.kasane.music.KasaneApplication
import cord.kasane.music.MainActivity
import cord.kasane.music.model.HistoryEntity
import cord.kasane.music.model.Track
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.drop
import java.io.IOException

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var persistence: AndroidPlaybackPersistence
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var historyRecordedForWindow = false
    private val autoSkip = cord.kasane.music.playback.AutoSkipGuard()
    private var autoSkipSeeking = false
    @Volatile private var silenceEpoch = 0L
    private var radioJob: Job? = null
    private var radioSeed: String? = null
    private var radioForced = false
    private var radioCollectionId: String? = null
    private var radioContext: String? = null
    private var radioContinuation: String? = null
    private var radioGeneration = 0
    private val requestedRadioPages = mutableSetOf<String>()
    private val radioFailures = mutableMapOf<String, Int>()
    private fun observeAutoplay(app: KasaneApplication) = scope.launch {
        app.settings.autoplayFlow.drop(1).collect { enabled ->
            if (!::player.isInitialized) return@collect
            if (!enabled && !radioForced) {
                radioJob?.cancel(); radioGeneration++
                requestedRadioPages.remove(radioContinuation ?: "initial:$radioSeed")
                radioFailures.remove(radioContinuation ?: "initial:$radioSeed")
            } else fillRadio()
        }
    }

    private fun nearQueueEnd(): Boolean {
        var index = player.currentMediaItemIndex
        var remaining = 0
        val timeline = player.currentTimeline
        while (!timeline.isEmpty && index != C.INDEX_UNSET && remaining <= 4) {
            remaining++
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        }
        return remaining <= 4
    }
    private fun configureRadio(item: MediaItem?) {
        if (item == null || item.mediaMetadata.extras?.getBoolean("isLocal") == true) {
            radioJob?.cancel(); radioGeneration++; radioSeed = null; radioCollectionId = null
            radioContinuation = null; requestedRadioPages.clear(); radioFailures.clear()
            (application as KasaneApplication).radioChips.value = emptyList()
            return
        }
        val extras = item.mediaMetadata.extras
        val mode = extras?.getString("radioMode")
        if (mode in setOf("single", "forced")) {
            val forced = mode == "forced"
            val context = extras?.getString("playContext")
            if (radioSeed == item.mediaId && radioCollectionId == null && radioForced == forced && radioContext == context) return
            radioJob?.cancel(); radioGeneration++
            radioContext = context
            radioSeed = item.mediaId; radioForced = forced; radioCollectionId = null
            radioContinuation = null; requestedRadioPages.clear(); radioFailures.clear()
            // Drop only the previous radio's future entries. Explicit manual/collection items stay.
            val future = mutableSetOf<Int>()
            val timeline = player.currentTimeline
            var index = player.currentMediaItemIndex
            while (!timeline.isEmpty && index != C.INDEX_UNSET) {
                index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
                if (index == C.INDEX_UNSET || !future.add(index)) break
            }
            future.sortedDescending().forEach { i ->
                if (player.getMediaItemAt(i).mediaMetadata.extras?.getString("radioMode") == "radio") player.removeMediaItem(i)
            }
        } else if (mode == "collection") {
            val contextId = extras.getString("collectionContext") ?: item.mediaId
            if (contextId == radioCollectionId) return
            radioJob?.cancel(); radioGeneration++; radioForced = false; radioCollectionId = contextId; radioContext = null
            radioSeed = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
                .lastOrNull { it.mediaMetadata.extras?.getString("collectionContext") == contextId }?.mediaId ?: item.mediaId
            radioContinuation = null; requestedRadioPages.clear(); radioFailures.clear()
            (application as KasaneApplication).radioChips.value = emptyList()
        }
    }
    private fun fillRadio() {
        val seed = radioSeed ?: return
        // Automatic prefetch never touches a dead or forbidden network: local playback must not
        // stall on timeouts or surface failure notices. An explicit Start radio still tries, so
        // its failure message explains why nothing was added.
        val app = application as KasaneApplication
        if (!radioForced) {
            if (app.settings.offlineOnly.value) return
            if (runCatching { getSystemService(ConnectivityManager::class.java)?.activeNetwork }.getOrNull() == null) return
        }
        if (radioJob?.isActive == true || player.mediaItemCount >= QueuePolicy.LIMIT ||
            !QueuePolicy.shouldPrefetchRadio(nearQueueEnd(), requestedRadioPages.isEmpty(), radioCollectionId != null,
                player.repeatMode != Player.REPEAT_MODE_OFF,
                app.settings.autoplayFlow.value, radioForced)) return
        val token = radioContinuation
        val key = token ?: "initial:$seed"
        if ((radioFailures[key] ?: 0) >= 2 || !requestedRadioPages.add(key)) return
        val generation = radioGeneration
        val launchedContext = radioContext ?: radioCollectionId
        radioJob = scope.launch {
            try {
                val app = application as KasaneApplication
                val page = app.ytProvider.catalog.radioPage(seed, token, useSeedEndpoint = !radioForced)
                if (generation != radioGeneration || radioSeed != seed) return@launch
                val contexts = (0 until player.mediaItemCount).map { contextOf(player.getMediaItemAt(it)) }.toSet()
                if (!QueuePolicy.acceptRadioPage(launchedContext, contexts)) return@launch
                if (player.repeatMode != Player.REPEAT_MODE_OFF || (!radioForced && !app.settings.autoplayFlow.value)) {
                    requestedRadioPages.remove(key); return@launch
                }
                val resolvedTracks = if (app.settings.radioPreferAudioTracks.value) {
                    app.radioAudioResolver.resolve(page.tracks, seed)
                } else page.tracks
                if (generation != radioGeneration || radioSeed != seed) return@launch
                radioFailures.remove(key)
                radioContinuation = page.continuation
                if (token == null && page.chips.isNotEmpty()) app.radioChips.value = page.chips
                val existing = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
                val seedTrack = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }.firstOrNull { it.mediaId == seed }?.let(::mediaItemToTrack)
                val next = QueuePolicy.radioAppend(existing, QueuePolicy.dropSeedAliases(resolvedTracks, seedTrack), QueuePolicy.LIMIT - player.mediaItemCount)
                if (page.tracks.isEmpty() && token == null) cord.kasane.music.provider.PlaybackNotices.shared.post(seed, "YouTube Music returned no radio for this track. Nothing was added to the queue.")
                player.addMediaItems(next.map { trackToMediaItem(it, radioMode = "radio", playContext = radioContext) })
                android.util.Log.i("KasanePlayback", "videoId=$seed event=radio_page added=${next.size} continuation=${page.continuation != null}")
                if (player.playbackState == Player.STATE_ENDED && player.hasNextMediaItem() && player.playWhenReady) {
                    player.seekToNextMediaItem(); player.prepare(); player.play()
                }
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                if (generation != radioGeneration) return@launch
                val attempts = (radioFailures[key] ?: 0) + 1
                radioFailures[key] = attempts; requestedRadioPages.remove(key)
                if (attempts >= 2) cord.kasane.music.provider.PlaybackNotices.shared.post(seed, "Couldn't load radio for this track. Check your connection and use Start radio to retry.")
                android.util.Log.w("KasanePlayback", "videoId=$seed event=radio_failed attempt=$attempts")
                if (attempts < 2) scope.launch {
                    delay(1500)
                    if (generation == radioGeneration && radioSeed == seed) fillRadio()
                }
            }
        }
    }
    override fun onCreate() {
        super.onCreate()
        val app = application as KasaneApplication
        // Media3 resolves the next item on its loader thread, including hardware/session skips.
        // The timeline retains stable media IDs; expiring CDN URLs never become the queue identity.
        val network = OkHttpMediaDataSource.Factory(app.httpClient)
        val factory = buildMediaSourceFactory(app, network)
        // SilenceTap sees decoded PCM: a music video's muted intro becomes a lyrics offset.
        val silenceTap = SilenceTap { epoch, introMs ->
            if (epoch == silenceEpoch) app.introSilenceMs.value = introMs ?: 0
        }
        // AnalysisTap: online tracks are analyzed from the playback PCM itself — never re-downloaded.
        val tapExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "kasane-tap").apply { priority = Thread.MIN_PRIORITY; isDaemon = true }
        }
        val analysisTap = cord.kasane.music.analysis.AnalysisTap(onDone = { id, analysis ->
            app.analysisController.onAnalysis(id, analysis)
            app.profileManager.onAnalysisReady(id, analysis)
        }, capture = app.neural::needs, cachedAnalysis = app.analysisController::analysis,
            onClip = app.analysisController::submitPlaybackClip, executor = tapExecutor)
        // ListeningRecorder: same player hooks as history, but events feed the listener profile
        // (documented dedup decision — history schema can't grow without destructive migration).
        val recorder = cord.kasane.music.profile.ListeningRecorder(emit = { app.profileManager.record(it) })
        // onMediaItemTransition fires after the position reset — the ending item's skip position
        // only survives in the discontinuity's oldPosition; capture it there, use within a second
        var preJumpPositionMs = -1L
        var preJumpAtMs = 0L
        // Automix DSP stage: beat-synced echo + smoothed loudness gain, inert unless a
        // transition engages it — bit-transparent passthrough otherwise.
        val automixDsp = AutomixEchoProcessor()
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder()
                    .setAudioProcessorChain(MusicAudioProcessorChain(
                        arrayOf(androidx.media3.exoplayer.audio.TeeAudioProcessor(silenceTap),
                            androidx.media3.exoplayer.audio.TeeAudioProcessor(analysisTap)),
                        arrayOf(EqualizerProcessor { app.settings.equalizer.value }, automixDsp)))
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams).build()
        }
        player = ExoPlayer.Builder(this).setMediaSourceFactory(factory).setRenderersFactory(renderers)
            .setAudioAttributes(AudioAttributes.Builder().setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .setUsage(C.USAGE_MEDIA).build(), true)
            .setHandleAudioBecomingNoisy(true).build()
        scope.launch {
            app.settings.skipSilence.collect { player.skipSilenceEnabled = it }
        }
        scope.launch {
            app.radioChipRequests.collect { chip -> applyRadioChip(app, chip) }
        }
        val analysisDownload = cord.kasane.music.analysis.AnalysisDownload(app.httpClient, java.io.File(cacheDir, "analysis-input"))
        // Queue-ahead analysis prioritization (KI-93): the playing window and the two upcoming
        // entries are decoded before any library-scan job, so transition planning and Smart Mix
        // scoring work on measured data instead of neutral fallbacks. Re-armed on queue revision
        // changes only — the inner calls are idempotent but not free.
        var analysisQueueKey = ""
        scope.launch {
            while (isActive) {
                delay(150)
                val current = player.currentMediaItem ?: continue
                val index = player.currentMediaItemIndex
                val key = "$index:${player.mediaItemCount}:${current.mediaId}"
                if (key != analysisQueueKey) {
                    analysisQueueKey = key
                    val ahead = (index..minOf(player.mediaItemCount - 1, index + 4))
                        .mapNotNull { runCatching { player.getMediaItemAt(it) }.getOrNull() }
                    android.util.Log.i("KasaneAnalysis", "ahead-arm idx=$index window=${ahead.map { it.mediaId }}")
                    val mixActive = app.settings.automixSettings().mode in setOf(
                        cord.kasane.music.automix.MixMode.AUTOMIX, cord.kasane.music.automix.MixMode.SMART_MIX)
                    for (item in ahead) {
                        val trackId = item.mediaId
                        if (trackId.startsWith("local:")) continue
                        runCatching {
                            app.analysisController.analyzeAhead(trackId, analysisDownload,
                                allowed = { mixActive || item.mediaId == player.currentMediaItem?.mediaId },
                                expectedDurationSec = item.mediaMetadata.extras?.getDouble("durationSeconds") ?: 0.0,
                                displayTitle = item.mediaMetadata.title?.toString(),
                                displayArtist = item.mediaMetadata.artist?.toString(),
                                resolve = {
                                    val resolved = app.ytProvider.hlsResolver.resolveForSave(trackId)
                                    (resolved as? cord.kasane.music.provider.ProgressiveStream)
                                        ?.let { cord.kasane.music.analysis.AnalysisDownload.Source(it.audio.url) }
                                })
                        }
                    }
                }
                val id = current.mediaId
                val duration = player.duration / 1000.0
                if (app.settings.skipNonMusic.value) {
                    app.musicSegments.request(id)
                    player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let {
                        app.musicSegments.request(player.getMediaItemAt(it).mediaId)
                    }
                }
                val intervals = (if (app.settings.skipNonMusic.value) app.musicSegments.intervals(id, duration) else emptyList()) +
                    (if (app.settings.skipSilence.value) app.analysisController.analysis(id)?.silence.orEmpty() else emptyList())
                val target = autoSkip.target(id, player.currentPosition / 1000.0, duration, intervals)
                if (target != null && player.isPlaying && AutomixLiveBadgeBus.transition?.progress?.let { it > 0 } != true) {
                    autoSkipSeeking = true
                    try {
                        player.seekTo((minOf(target, (duration - 0.01).coerceAtLeast(0.0)) * 1000).toLong())
                    } finally {
                        autoSkipSeeking = false
                    }
                }
            }
        }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        observeAutoplay(app)
        player.addListener(object : Player.Listener {
            private fun recordHistory() = maybeRecordHistory(app)
            override fun onTracksChanged(tracks: Tracks) {
                tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.forEach { group ->
                    for (index in 0 until group.length) if (group.isTrackSelected(index)) {
                        val format = group.getTrackFormat(index)
                        android.util.Log.i("KasanePlayback", "videoId=${player.currentMediaItem?.mediaId} event=audio_format mime=${format.sampleMimeType} codecs=${format.codecs} positionMs=${player.currentPosition}")
                    }
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                val http = generateSequence<Throwable>(error) { it.cause }.take(12).firstNotNullOfOrNull {
                    when (it) {
                        is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException -> it.responseCode
                        is cord.kasane.music.provider.AudioHttpException -> it.code
                        is cord.kasane.music.provider.PlayerHttpException -> it.code
                        else -> null
                    }
                } ?: -1
                val cause = when (generateSequence<Throwable>(error) { it.cause }.take(12).last()) {
                    is java.net.UnknownHostException -> "dns"
                    is java.net.SocketTimeoutException -> "timeout"
                    is javax.net.ssl.SSLException -> "tls"
                    is java.net.SocketException -> "socket"
                    is java.io.FileNotFoundException -> "missing_file"
                    is java.io.EOFException -> "early_eof"
                    is java.io.IOException -> "io"
                    is IllegalStateException -> "state"
                    is IllegalArgumentException -> "argument"
                    else -> "other"
                }
                val source = when (player.currentMediaItem?.localConfiguration?.uri?.scheme) {
                    "file", "content" -> "local"
                    "https", "http" -> "http"
                    else -> "other"
                }
                cord.kasane.music.diagnostics.PlaybackErrorReporter.report(
                    cord.kasane.music.diagnostics.PlaybackErrorReporter.Stage.STREAM,
                    player.currentMediaItem?.mediaId ?: "unknown",
                    "media3 code=${error.errorCode} http=$http cause=$cause source=$source posMs=${player.currentPosition}")
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { recordHistory() }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK && !autoSkipSeeking) {
                    autoSkip.onUserSeek(newPosition.positionMs / 1000.0)
                }
                preJumpPositionMs = oldPosition.positionMs
                preJumpAtMs = System.currentTimeMillis()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                autoSkip.reset(mediaItem?.mediaId)
                val awayPosition = if (System.currentTimeMillis() - preJumpAtMs < 1000 && preJumpPositionMs >= 0)
                    preJumpPositionMs else player.duration.coerceAtLeast(0) // AUTO — ended at duration
                recorder.transitionAway(awayPosition, reason, mediaItem?.mediaId,
                    automaticMix = automixController?.isInternalHandoff == true)
                preJumpPositionMs = -1
                silenceEpoch = silenceTap.beginNewTrack()
                val item = player.currentMediaItem
                if (item == null) analysisTap.finish()
                else analysisTap.beginTrack(item.mediaId, item.mediaMetadata.extras?.getDouble("durationSeconds") ?: 0.0)
                mediaItem?.let {
                    val t = mediaItemToTrack(it)
                    recorder.trackStarted(t.id, t.artist, player.duration.coerceAtLeast(0))
                }
                app.introSilenceMs.value = 0
                mediaItem?.let { app.scrobbler.trackStarted(
                    cord.kasane.music.scrobble.ScrobbleTrack.of(mediaItemToTrack(it))) }
                configureRadio(mediaItem)
                historyRecordedForWindow = false
                recordHistory()
                fillRadio()
            }
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                configureRadio(player.currentMediaItem); fillRadio()
            }
            override fun onRepeatModeChanged(repeatMode: Int) { if (repeatMode == Player.REPEAT_MODE_OFF) fillRadio() }
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { fillRadio() }
            private var bufferingSince = 0L
            override fun onPlaybackStateChanged(state: Int) {
                val now = android.os.SystemClock.elapsedRealtime()
                val waited = if (bufferingSince == 0L) 0L else now - bufferingSince
                bufferingSince = if (state == Player.STATE_BUFFERING) now else 0L
                cord.kasane.music.diagnostics.NightlyTrace.record(
                    "media3 state=$state playWhenReady=${player.playWhenReady} bufferingMs=$waited bufferedMs=${player.totalBufferedDuration}")
                if (state == Player.STATE_ENDED) analysisTap.finish()
                if (state == Player.STATE_READY) recorder.updateDuration(player.duration.coerceAtLeast(0))
                if (state == Player.STATE_READY || state == Player.STATE_ENDED) fillRadio()
                if (state == Player.STATE_ENDED || state == Player.STATE_IDLE) app.scrobbler.trackStopped()
            }
        })
        // Restore the last session's queue/index/position/modes before the session exposes the
        // player: setMediaItems without prepare() renders instantly and stays offline-safe —
        // kasane:// items resolve on play (AndroidPlaybackPersistence).
        persistence = AndroidPlaybackPersistence(
            player, JsonPlaybackStateStore(java.io.File(filesDir, "playback.json")), scope,
            volumeOverride = { automixController?.userVolumeDuringOverlap() })
        persistence.restore()
        persistence.start()

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()

        // Automix stage 2: the standby player factory mirrors the main player's media source
        // factory (same resolution, same cache) minus the analysis/silence taps and WITHOUT
        // audio-focus handling — overlapping two focus-holding players would fight.
        val androidAutomix = AndroidAutomix(app.analysisController, app.offline, app.localLibrary,
            app.profileManager, app.database.trackDao(), app.ytProvider,
            requestAnalysis = { tracks -> tracks.filter { !it.isLocal && it.durationSeconds in 1.0..900.0 }.forEach { track ->
                app.analysisController.requestOnline(track.id, analysisDownload,
                    allowed = { !app.settings.offlineOnly.value && app.settings.automixSettings().onlineCandidates &&
                        app.settings.automixSettings().mode in setOf(cord.kasane.music.automix.MixMode.AUTOMIX, cord.kasane.music.automix.MixMode.SMART_MIX) }) {
                    val resolved = app.ytProvider.hlsResolver.resolveForSave(track.id)
                    val direct = resolved as? cord.kasane.music.provider.ProgressiveStream
                    direct?.let { cord.kasane.music.analysis.AnalysisDownload.Source(it.audio.url) }
                }
            } })
        automixController = AutomixController(app, player, scope, androidAutomix, automixDsp) {
            val sbNetwork = OkHttpMediaDataSource.Factory(app.httpClient)
            var sbPlayer: ExoPlayer? = null
            val sbFactory = buildMediaSourceFactory(app, sbNetwork) {
                sbPlayer?.let { (it.currentMediaItem?.mediaId to it.currentPosition) } ?: (null to 0L)
            }
            val sbDsp = AutomixEchoProcessor().also { automixController?.standbyDsp = it }
            val sbRenderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
                override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
                    androidx.media3.exoplayer.audio.DefaultAudioSink.Builder()
                        .setAudioProcessorChain(MusicAudioProcessorChain(emptyArray(),
                            arrayOf(EqualizerProcessor { app.settings.equalizer.value }, sbDsp)))
                        .setEnableFloatOutput(false)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams).build()
            }
            ExoPlayer.Builder(this).setMediaSourceFactory(sbFactory).setRenderersFactory(sbRenderers)
                .setAudioAttributes(AudioAttributes.Builder().setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA).build(), false)
                .build().also {
                    it.skipSilenceEnabled = app.settings.skipSilence.value
                    it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
                    sbPlayer = it
                }
        }
        automixController?.start()
        // The history threshold is position-based: poll while playing until the play counts.
        scope.launch {
            while (true) {
                delay(5000)
                if (::player.isInitialized && player.isPlaying && !historyRecordedForWindow) maybeRecordHistory(app)
                if (::player.isInitialized && player.isPlaying) app.scrobbler.playbackProgress(
                    player.currentPosition / 1000.0,
                    player.duration.let { if (it > 0) it / 1000.0 else 0.0 })
            }
        }
    }

    private fun applyRadioChip(app: KasaneApplication, chip: cord.kasane.music.provider.RadioChip) {
        val seed = radioSeed ?: return
        val generation = ++radioGeneration
        val launchedContext = radioContext ?: radioCollectionId
        radioJob?.cancel()
        requestedRadioPages.clear()
        radioFailures.clear()
        app.radioChips.value = app.radioChips.value.map { c ->
            c.copy(selected = c.playlistId == chip.playlistId && c.params == chip.params)
        }
        radioJob = scope.launch {
            try {
                val page = app.ytProvider.catalog.radioPage(seed, null, playlistId = chip.playlistId, params = chip.params)
                if (generation != radioGeneration || radioSeed != seed) return@launch
                val contexts = (0 until player.mediaItemCount).map { contextOf(player.getMediaItemAt(it)) }.toSet()
                if (!QueuePolicy.acceptRadioPage(launchedContext, contexts)) return@launch
                val resolvedTracks = if (app.settings.radioPreferAudioTracks.value) {
                    app.radioAudioResolver.resolve(page.tracks, seed)
                } else page.tracks
                if (generation != radioGeneration || radioSeed != seed) return@launch
                radioContinuation = page.continuation
                if (page.chips.isNotEmpty()) {
                    val hasSelected = page.chips.any { it.selected }
                    app.radioChips.value = if (hasSelected) page.chips else page.chips.map { c ->
                        c.copy(selected = c.playlistId == chip.playlistId && c.params == chip.params)
                    }
                }
                val future = mutableSetOf<Int>()
                val timeline = player.currentTimeline
                var idx = player.currentMediaItemIndex
                while (!timeline.isEmpty && idx != C.INDEX_UNSET) {
                    idx = timeline.getNextWindowIndex(idx, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
                    if (idx == C.INDEX_UNSET || !future.add(idx)) break
                }
                future.sortedDescending().forEach { i ->
                    if (player.getMediaItemAt(i).mediaMetadata.extras?.getString("radioMode") == "radio") {
                        player.removeMediaItem(i)
                    }
                }
                val existing = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
                val seedTrack = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
                    .firstOrNull { it.mediaId == seed }?.let(::mediaItemToTrack)
                val next = QueuePolicy.radioAppend(existing, QueuePolicy.dropSeedAliases(resolvedTracks, seedTrack), QueuePolicy.LIMIT - player.mediaItemCount)
                player.addMediaItems(next.map { trackToMediaItem(it, radioMode = "radio", playContext = radioContext) })
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                if (generation == radioGeneration) {
                    cord.kasane.music.provider.PlaybackNotices.shared.post(seed, "Couldn't switch radio filter. Check your connection and try again.")
                }
            }
        }
    }

    /** A listen counts only past [PlayThreshold] (30 s, or half of a <1 min track) — loads/skips never count. */
    private fun maybeRecordHistory(app: KasaneApplication) {
        if (!player.isPlaying || historyRecordedForWindow) return
        val signedIn = app.accountRepository.session() != null
        if (!app.settings.historyRecordingEnabled(signedIn)) return
        val item = player.currentMediaItem ?: return
        val positionSec = player.currentPosition.coerceAtLeast(0) / 1000.0
        val durationSec = player.duration.coerceAtLeast(0) / 1000.0
        if (!cord.kasane.music.playback.PlayThreshold.counts(positionSec, durationSec)) return
        historyRecordedForWindow = true
        val track = mediaItemToTrack(item)
        app.diagnostics.recordTrackPlay(track)
        scope.launch {
            try {
                app.database.trackDao().insertTrack(track)
                app.database.trackDao().insertHistory(HistoryEntity(trackId = track.id, title = track.title,
                    artist = track.artist, album = track.album, thumbnailUri = track.thumbnailUri,
                    owner = if (signedIn) "account" else "guest"))
            } catch (_: Exception) { /* A storage error must never stop playback. */ }
            if (signedIn && !track.isLocal) reportWatch(app, track.id, positionSec, durationSec)
        }
    }

    /** Ping YouTube's own watch endpoint so the counted play lands in the account history feed. */
    private fun reportWatch(app: KasaneApplication, videoId: String, positionSec: Double, durationSec: Double) {
        val reporter = cord.kasane.music.playback.WatchReporter(app.httpClient,
            { app.accountRepository.session()?.let { cord.kasane.music.provider.signedInHeaders(it) } },
            app.ytProvider.catalog::playbackTracking, app.ytProvider.clientProfile.userAgent,
            { android.util.Log.i("KasaneWatch", it) })
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { reporter.report(videoId, positionSec, durationSec) }
    }
    /**
     * The media source factory shared by the main player and automix standby players:
     * kasane:// items resolve through TransportMediaSource (offline-cache-first, SABR/HLS),
     * everything else (local files, direct urls) through the default progressive path.
     * The playback-position provider differs per player — SABR position updates must never
     * read the wrong clock.
     */
    private fun buildMediaSourceFactory(app: KasaneApplication,
        network: androidx.media3.datasource.DataSource.Factory,
        positionOf: () -> Pair<String?, Long> = {
            if (::player.isInitialized) (player.currentMediaItem?.mediaId to player.currentPosition) else (null to 0L)
        }): androidx.media3.exoplayer.source.MediaSource.Factory =
        object : androidx.media3.exoplayer.source.MediaSource.Factory {
            override fun setDrmSessionManagerProvider(provider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider) = this
            override fun setLoadErrorHandlingPolicy(policy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy) = this
            override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_HLS, C.CONTENT_TYPE_OTHER)
            override fun createMediaSource(item: MediaItem): androidx.media3.exoplayer.source.MediaSource =
                if (item.localConfiguration?.uri?.scheme == "kasane")
                    TransportMediaSource(item, app.ytProvider.hlsResolver::resolve, network,
                        playbackPositionMs = {
                            val (id, pos) = positionOf()
                            if (id == item.mediaId) pos else 0L
                        },
                        offline = app.offline)
                else DefaultMediaSourceFactory(DefaultDataSource.Factory(this@PlaybackService))
                    .setLoadErrorHandlingPolicy(BoundedStreamLoadPolicy()).createMediaSource(item)
        }

    private var automixController: AutomixController? = null

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession
    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping Kasane out of recents stops playback and drops the notification, like YTM.
        // stopSelf() alone is not enough: a surviving MediaController binding keeps the service
        // and its player alive, so the player must be stopped first (state IDLE drops the
        // foreground notification). Queue and position still persist via onDestroy. Pressing
        // Home is not a task removal — the service keeps playing in the background.
        android.util.Log.i("KasanePlayback", "event=task_removed")
        mediaSession?.player?.let { player ->
            // playWhenReady must go first: stop() alone leaves it true, and the persistence
            // listener re-prepares any IDLE player with playWhenReady set (its headset/system
            // resumption path) — playback would restart within milliseconds of the stop.
            player.playWhenReady = false
            player.stop()
        }
        stopSelf()
    }
    override fun onDestroy() {
        // Final synchronous write before the player and scope go away — a task-removal or a
        // clean stop loses nothing; a killed process loses at most the periodic window.
        (application as? KasaneApplication)?.let { runCatching { it.scrobbler.trackStopped() } }
        if (::persistence.isInitialized) { persistence.flush(); persistence.close() }
        automixController?.stop()
        scope.cancel()
        mediaSession?.let { it.player.release(); it.release() }
        mediaSession = null
        super.onDestroy()
    }
    companion object {
        /** The context an entry belongs to: a collection's id, or the id of the radio session that produced it. */
        fun contextOf(item: MediaItem): String? =
            item.mediaMetadata.extras?.let { it.getString("playContext") ?: it.getString("collectionContext") }

        fun trackToMediaItem(track: Track, streamUrl: String? = track.streamUri, radioMode: String? = null, collectionContext: String? = null, playContext: String? = null): MediaItem {
            val extras = Bundle().apply { putDouble("durationSeconds", track.durationSeconds); putBoolean("isLocal", track.isLocal); putBoolean("isExplicit", track.isExplicit); track.videoType?.let { putString("videoType", it) }; radioMode?.let { putString("radioMode", it) }; collectionContext?.let { putString("collectionContext", it) }; playContext?.let { putString("playContext", it) } }
            return MediaItem.Builder().setMediaId(track.id)
                .setUri(if (!track.isLocal && track.sourceProvider == "youtube") "kasane://track/${Uri.encode(track.id)}"
                    else streamUrl ?: "kasane://track/${Uri.encode(track.id)}")
                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist)
                    .setAlbumTitle(track.album).setArtworkUri(track.thumbnailUri?.let { Uri.parse(cord.kasane.music.provider.ArtworkSizing.sized(it, 544)) })
                    .setExtras(extras).build()).build()
        }
        fun mediaItemToTrack(item: MediaItem): Track {
            val data = item.mediaMetadata
            return Track(item.mediaId, data.title?.toString().orEmpty(), data.artist?.toString().orEmpty(),
                album = data.albumTitle?.toString(), durationSeconds = data.extras?.getDouble("durationSeconds") ?: 0.0,
                thumbnailUri = data.artworkUri?.toString(),
                streamUri = item.localConfiguration?.uri?.takeIf { it.scheme != "kasane" }?.toString(),
                isLocal = data.extras?.getBoolean("isLocal") ?: false,
                videoType = data.extras?.getString("videoType"),
                isExplicit = data.extras?.getBoolean("isExplicit") ?: false)
        }
    }
}
