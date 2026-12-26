package cord.kasane.desktop

import cord.kasane.desktop.audio.OverlapEngine
import cord.kasane.desktop.audio.StreamProxy
import cord.kasane.desktop.library.LocalLibrary
import cord.kasane.desktop.playback.DesktopPlayer
import cord.kasane.music.provider.GuestPlayerResolver
import cord.kasane.music.provider.InnerTubeClient
import cord.kasane.music.provider.JvmCatalogCrypto
import cord.kasane.music.provider.OkHttpCatalogTransport
import cord.kasane.music.provider.SharedOnlineCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Where this client keeps its own data; separate from the Tauri client's `cord.kasane.desktop`.
 *  The nightly variant gets its own XDG dir via `BuildInfo.dataDirName` — parallel installs
 *  never share settings, library or sessions. */
val dataDir: File = File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
    ?: (System.getProperty("user.home") + "/.local/share"), BuildInfo.dataDirName)

/** Process-wide services, mirroring what KasaneApplication wires up on Android. */
class DesktopApp(
    audioOutput: String? = null,
    private val root: File = dataDir,
    private val autoStartConnect: Boolean = true,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    preloadedSettings: DesktopSettings? = null,
) : AutoCloseable {
    val scope = scope
    /** Offline Only gate: every OkHttp request is refused while the setting is on (Android parity). */
    val settings = preloadedSettings ?: DesktopSettings(File(root, "settings.json"))
    init {
        cord.kasane.music.network.installSocksAuthenticator { settings.prefs.value.proxy }
    }
    // Kick off slow independent I/O & subprocesses in parallel so they overlap with OkHttp/TLS init.
    private val engineFuture = java.util.concurrent.CompletableFuture.supplyAsync { OverlapEngine(audioOutput) }
    private val sessionStoreFuture = java.util.concurrent.CompletableFuture.supplyAsync {
        runCatching {
            cord.kasane.desktop.auth.SecretServiceStore(BuildInfo.secretSchema).takeIf {
                val probe = it.probe()
                cord.kasane.music.diagnostics.DiagLog.i("SessionStore", "Secret Service probe: $probe (schema ${BuildInfo.secretSchema})")
                probe != cord.kasane.desktop.auth.SecretServiceStore.Availability.UNAVAILABLE
            }
        }.getOrNull()
    }
    private val libraryFuture = java.util.concurrent.CompletableFuture.supplyAsync { LocalLibrary(File(root, "library.json")) }
    lateinit var singBox: cord.kasane.music.network.SingBoxProcessRunner
        private set
    val artworkCacheDir: File = File(root, "artwork-cache")
    val sidebarPlaylistsFile: File = File(root, "sidebar-playlists.json")
    val http: OkHttpClient = with(
        cord.kasane.music.network.DynamicProxySelector(
            config = { settings.prefs.value.proxy },
            singBoxPort = { if (::singBox.isInitialized) singBox.state.value.activePort else null },
        )
    ) {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .proxySelector(this)
            .proxyAuthenticator(cord.kasane.music.network.dynamicProxyAuthenticator { settings.prefs.value.proxy })
            .addInterceptor { chain ->
                if (settings.prefs.value.offlineOnly) throw cord.kasane.desktop.offline.OfflineModeException() else chain.proceed(chain.request())
            }.build()
    }
    private val singBoxDownloadHttp: OkHttpClient = http.newBuilder()
        .proxySelector(java.net.ProxySelector.getDefault())
        .proxyAuthenticator(okhttp3.Authenticator.NONE)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    /** Dedicated artwork client: shares connection pool/proxy/offline gate, adds bounded 64 MiB disk cache and higher concurrency. */
    val artworkHttp: OkHttpClient = http.newBuilder()
        .cache(okhttp3.Cache(artworkCacheDir, 64L * 1024 * 1024))
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        })
        .build()
    init {
        singBox = cord.kasane.music.network.SingBoxProcessRunner(
            rootDir = root,
            scope = scope,
            downloadClient = singBoxDownloadHttp,
            offline = { settings.prefs.value.offlineOnly },
            canDownload = true,
            onReady = { http.connectionPool.evictAll() },
        )
    }
    /** One client identity for everything that carries the account's cookies: catalog, player, watch pings. */
    private val clientProfile = cord.kasane.music.provider.deviceClientProfile(
        cord.kasane.music.provider.ClientProfile.DESKTOP_LINUX.userAgent, platform = "DESKTOP", osName = "X11")
    private val innerTube = InnerTubeClient(OkHttpCatalogTransport(http),
        nowSeconds = { System.currentTimeMillis() / 1000 }, sha1Hex = JvmCatalogCrypto::sha1Hex, profile = clientProfile)
    /** Secret Service when reachable, else a memory-only session the UI marks as such. */
    private val sessionStore = sessionStoreFuture.join().also {
        if (it == null) cord.kasane.music.diagnostics.DiagLog.w("SessionStore",
            "Secret Service unavailable — the session lives in memory only and will NOT survive a restart")
    }
    /** Diagnostics opt-in wiring: file log, crash store, bundle export, Sentry upload. */
    val diagnostics = cord.kasane.desktop.diagnostics.DesktopDiagnostics(root, settings, http, scope)
    val account = cord.kasane.desktop.auth.DesktopAccount(scope, sessionStore,
        validate = { session -> catalog.identity(session) },
        modeStore = settings.sessionModeStore)
    val catalog: SharedOnlineCatalog = SharedOnlineCatalog(innerTube) { account.session() }
    val resolver = GuestPlayerResolver(http)
    val library = libraryFuture.join()
    private val watchReporter = cord.kasane.music.playback.WatchReporter(http, { account.signedInHeaders() }, catalog::playbackTracking, clientProfile.userAgent,
        { cord.kasane.music.diagnostics.DiagLog.i("WatchReport", it) })
    val likes = cord.kasane.desktop.library.DesktopLikes(scope, { account.session() },
        read = catalog::likeState, write = catalog::setLikedFor, writeDislike = catalog::setDislikedFor)
    /** Dual-mpv overlap facade: externally a single AudioEngine, internally two instances —
     *  true crossfade overlap is impossible in one mpv (KI-71), so the pair ping-pongs. */
    val engine = engineFuture.join()
    val mpvVersion: String by lazy {
        runCatching {
            ProcessBuilder("mpv", "--version").start().inputStream.bufferedReader().readLine()?.split(' ')?.getOrNull(1)
        }.getOrNull() ?: "unknown version"
    }
    val proxy = StreamProxy(http, resolver)
    /** System WebKitGTK in a helper process, started on the first verified track and stopped when idle. */
    val verifier = cord.kasane.desktop.verify.VerifierProcess(scope,
        System.getenv("KASANE_VERIFIER_IDLE_MS")?.toLongOrNull() ?: 180_000)
    private val selector = cord.kasane.desktop.playback.StreamSelector(proxy, resolver, cord.kasane.music.provider.IosHlsResolver(http),
        cord.kasane.music.provider.verification.VerifiedPlayerResolver(http, verifier,
            accountHeaders = { account.signedInHeaders() }, profile = clientProfile))
    /** Shared lyrics resolver over JSON-file storage; AMLL TTML → LRCLIB → YouTube Music. */
    val lyrics = cord.kasane.desktop.lyrics.DesktopLyrics(http, catalog, { account.session() },
        cord.kasane.desktop.lyrics.FileLyricsStore(File(root, "lyrics.json")),
        onResolved = { track, res -> diagnostics.recordLyricsResolution(track, res) })
    /** Shared MusicBrainz/CAA resolver over JSON-file storage; gated by the enrich setting. */
    val metadata = cord.kasane.desktop.metadata.DesktopMetadata(http,
        cord.kasane.desktop.metadata.FileMetadataStore(File(root, "metadata.json")),
        enabled = { settings.prefs.value.enrichMetadata })
    /** Saved music, the stream cache and the download queue; playback consults it before the network. */
    /** Audio-analysis adapter (MI-1): ffmpeg streaming decode, single low-priority worker,
     *  versioned cache; saved/cached files only — online streams are analyzed from the
     *  write-through cache once complete, never re-downloaded (KNOWN_ISSUES limitation). */
    val neural = cord.kasane.music.neural.NeuralLibrary(File(root, "neural"), http, scope, initDelayMs = 2_000L, offline = { settings.prefs.value.offlineOnly })
    val analysis = cord.kasane.desktop.analysis.DesktopAnalysis(root, neural = neural)
    /** Intelligence integration (MI-2): listening events → persisted profile, mood tags from
     *  the analysis cache, session mood with manual override. Local file only. */
    val intelligence = cord.kasane.desktop.intelligence.DesktopIntelligence(root, scope, analysis.cache, neural = neural)
    val musicSegments = cord.kasane.music.playback.MusicSegments(root, http, scope,
        allowed = { !settings.prefs.value.offlineOnly && settings.prefs.value.skipNonMusic })
    val offline: cord.kasane.desktop.offline.DesktopOffline = cord.kasane.desktop.offline.DesktopOffline(root, http, scope, settings, selector::resolveForSave,
        onSaved = { track ->
            if (settings.prefs.value.skipNonMusic) musicSegments.request(track.id)
            // Android's OfflineManager order: metadata → lyrics prefetch → official cover repoints art.
            val meta = if (settings.prefs.value.enrichMetadata)
                runCatching { metadata.metadataFor(track) }.getOrNull() else null
            runCatching { lyrics.lyricsFor(track) }
            meta?.coverArtUrl?.let { offline.saveArtworkFrom(track.id, it) }
            offline.localFile(track.id)?.let {
                analysis.submit(track.id, it, cord.kasane.music.analysis.AnalysisPriority.FOREGROUND, track.title, track.artist) }
        }, recoverArtworkUrl = { track ->
            catalog.radioPage(track.id).tracks.firstOrNull { it.id == track.id }?.thumbnailUri
        })
    /** Background-work observability feed (analysis + downloads) for the player-bar chip. */
    val backgroundWork = cord.kasane.desktop.backgroundwork.DesktopBackgroundWork(analysis, offline, scope,
        resolveTrackMeta = { id ->
            localLibrary.tracks.value.firstOrNull { it.id == id }?.let { it.title to it.artist }
                ?: player.state.value.queue.firstOrNull { it.id == id }?.let { it.title to it.artist }
                ?: library.history.value.firstOrNull { it.track.id == id }?.let { it.track.title to it.track.artist }
        })

    /** GitHub Releases update checker (channel from the build variant) + download/install. */
    val updates = cord.kasane.desktop.update.DesktopUpdates(scope, http, settings, File(root, "updates"))
    /** Imported local music: managed copies in the data dir, ffprobe tags, mpv playback. */
    val localLibrary = cord.kasane.desktop.locallibrary.DesktopLocalLibrary(root)
    val streams: cord.kasane.desktop.playback.StreamSource = cord.kasane.desktop.playback.OfflineStreamSource(selector, offline,
        localLibrary = { id -> localLibrary.fileFor(id) })

    init {
        analysis.workEvents = backgroundWork
        analysis.streamCache = object : cord.kasane.desktop.analysis.DesktopAnalysis.StreamCacheAccess {
            override fun contentLength(videoId: String) = offline.record(videoId)?.contentLength ?: 0L
            override fun contiguousPrefix(videoId: String) = offline.contiguousPrefix(videoId)
            override fun streamFile(videoId: String) = offline.streamFile(videoId)
        }
        backgroundWork.start()
        scope.launch {
            settings.prefs.map { it.proxy }.distinctUntilChanged().collect { proxy ->
                singBox.apply(proxy)
                http.connectionPool.evictAll()
            }
        }
        // Analyze the local library in the background — the versioned cache makes repeat passes
        // nearly free. Covers pinned saves and replayable stream-cache entries alike; the
        // periodic pass picks up tracks whose cache completed after the previous scan.
        scope.launch {
            kotlinx.coroutines.delay(2_500L)
            // Reactive, not polled: the records flow emits once the index loads and again whenever
            // a stream-cache entry completes — both are exactly when new analysis input appears.
            // Duplicate submissions are cheap: the orchestrator drops cached/queued tracks.
            offline.records.combine(
                neural.state.combine(neural.setoState) { a, b -> a.enabled || b.enabled }.distinctUntilChanged()
            ) { rows, _ -> rows }.collect { rows ->
                rows.filter { (it.pinned && it.state == "saved") || (!it.pinned && it.state == "cached") }
                    .forEach { row -> offline.localFile(row.videoId)?.let { analysis.submit(row.videoId, it, displayTitle = row.track?.title, displayArtist = row.track?.artist) } }
            }
        }
        // Imported local music analyzes straight from disk — the managed file IS the decode
        // source, no stream follow, no network. Reactive: imports land mid-session.
        scope.launch {
            kotlinx.coroutines.delay(2_500L)
            localLibrary.tracks.combine(
                neural.state.combine(neural.setoState) { a, b -> a.enabled || b.enabled }.distinctUntilChanged()
            ) { list, _ -> list }.collect { list ->
                list.forEach { t -> t.streamUri?.let { path ->
                    val f = java.io.File(path)
                    if (f.exists()) analysis.submit(t.id, f, displayTitle = t.title, displayArtist = t.artist)
                } }
            }
        }
    }
    /** User-chosen scrobbling (Last.fm / ListenBrainz); queue survives restarts in scrobbles.json. */
    val scrobbler = cord.kasane.music.scrobble.Scrobbler(scope,
        cord.kasane.music.scrobble.JsonScrobbleQueueStore(File(root, "scrobbles.json")))
    // Own-DSP silence is unconditional here: this assembly feeds Automix cue placement only
    // (linear playback is mpv and does not skip), and a mix never belongs in digital silence.
    private fun skippedIntervals(id: String, duration: Double): List<cord.kasane.music.playback.SkipInterval> =
        (if (settings.prefs.value.skipNonMusic) musicSegments.intervals(id, duration) else emptyList()) +
        analysis.analysisFor(id)?.silence.orEmpty()
    /** Smart Mix glue: offline-library + radio candidates, explainable scoring, transition points. */
    private val analysisDownload = cord.kasane.music.analysis.AnalysisDownload(http, File(root, "analysis-input"))
    private val automix = cord.kasane.desktop.playback.DesktopAutomix(analysis, offline, intelligence,
        cord.kasane.desktop.playback.RadioSource(catalog::radioPage),
        localTracks = { localLibrary.tracks.value },
        skippedIntervals = ::skippedIntervals,
        requestSegments = { id -> if (settings.prefs.value.skipNonMusic) musicSegments.request(id) },
        requestAnalysis = { tracks ->
            tracks.forEach { track ->
                val file = localLibrary.fileFor(track.id) ?: offline.localFile(track.id)
                if (file != null) analysis.submit(track.id, file, cord.kasane.music.analysis.AnalysisPriority.FOREGROUND, track.title, track.artist)
                else if (track.durationSeconds in 1.0..900.0) analysis.requestOnline(track.id, analysisDownload,
                    allowed = { !settings.prefs.value.offlineOnly && settings.prefs.value.mixOnlineCandidates &&
                        settings.prefs.value.mixMode in setOf("AUTOMIX", "SMART_MIX") },
                    displayTitle = track.title, displayArtist = track.artist) {
                    val stream = streams.resolve(track.id, false)
                    cord.kasane.music.analysis.AnalysisDownload.Source(stream.url, stream.userAgent)
                }
            }
        })
    val historyRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val radioAudioResolver = cord.kasane.music.provider.RadioAudioResolver(
        searchSongs = { query -> catalog.search(query, cord.kasane.music.model.CatalogKind.SONG).shelves.flatMap { it.items } },
    )
    val player = DesktopPlayer(scope, engine, streams, cord.kasane.desktop.playback.RadioSource(catalog::radioPage), library,
        skippedIntervals = ::skippedIntervals,
        requestSegments = { id -> if (settings.prefs.value.skipNonMusic) musicSegments.request(id) },
        explicitRadio = { videoId -> catalog.radioPage(videoId, useSeedEndpoint = false) },
        radioTuner = { videoId, playlistId, params -> catalog.radioPage(videoId, playlistId = playlistId, params = params) },
        preferAudioTracks = { settings.prefs.value.radioPreferAudioTracks },
        resolveRadioAudio = radioAudioResolver::resolve,
        resolveTrackAudio = radioAudioResolver::resolveTrack,
        onPlayed = { track ->
            if (settings.prefs.value.skipNonMusic) musicSegments.request(track.id)
            offline.played(track)
            // The playing track outranks background scans. Already-local files decode straight away;
            // online streams are analyzed WHILE playing from the write-through cache as it fills —
            // zero extra network bytes, the earliest completion the spec allows (KI-74).
            val local = offline.localFile(track.id)
            if (local != null) analysis.submit(track.id, local, cord.kasane.music.analysis.AnalysisPriority.PLAYBACK, track.title, track.artist)
            else analysis.submitStreamFollow(track.id, displayTitle = track.title, displayArtist = track.artist)
        },
        scrobbler = scrobbler,
        listenSink = intelligence::recordEvent,
        overlap = engine,
        automix = automix,
        onCountedPlay = { track, stream, positionSec, durationSec ->
            // Counted plays report back to YouTube's watch endpoints so the signed-in history feed
            // picks them up — the same ping the web client sends, fire-and-forget.
            diagnostics.recordTrackPlay(track)
            if (!track.isLocal) scope.launch(Dispatchers.IO) {
                if (watchReporter.report(track.id, positionSec, durationSec, stream?.itag ?: 0))
                    historyRevision.value = System.nanoTime()
            }
        })
    /** Saved queue/position/modes survive restarts; restores into `player` at construction. */
    val playbackPersistence = cord.kasane.desktop.playback.PlaybackPersistence(
        player, cord.kasane.music.playback.JsonPlaybackStateStore(File(root, "playback.json")), scope)

    init {
        scope.launch {
            offline.records.collect { rows ->
                player.refreshArtwork(rows.mapNotNull { row -> row.track?.thumbnailUri?.takeIf { it.startsWith("file:") }?.let { row.videoId to it } }.toMap())
            }
        }
        // Crossfade opt-in follows settings — must launch after `player` exists: the flow emits
        // the current value immediately, and in the first init block the field is still null.
        scope.launch { settings.prefs.collect { p ->
            engine.setEqualizer(p.equalizer)
            player.crossfadeSec = p.crossfadeSec
            player.mixSettings = DesktopSettings.automixSettingsOf(p)
        } }
        scope.launch { intelligence.sessionMood.collect { player.onMoodChanged() } }
    }
    init {
        // Now that the player exists the analyzer can yield to active playback.
    }
    /** MPRIS2 endpoint (media keys, KDE applet); started by the UI process, inert elsewhere. */
    val mpris = cord.kasane.desktop.mpris.MprisServer(player, scope)
    /** Optional opt-in loopback bridge for the owner's local Stanza lyrics editor. */
    private val stanzaBridge = cord.kasane.desktop.playback.StanzaPlaybackBridge.configuredPortFromEnv()?.let { port ->
        runCatching {
            cord.kasane.desktop.playback.StanzaPlaybackBridge.fromPlayer(player, port).also { it.start() }
        }.onFailure {
            cord.kasane.music.diagnostics.DiagLog.w("StanzaBridge", "could not start on 127.0.0.1:$port (${it.javaClass.simpleName})")
        }.getOrNull()
    }
    /** Same Connect core as Android; null when it could not start (reported in Settings). */
    @Volatile private var closed = false
    private val _connectState = kotlinx.coroutines.flow.MutableStateFlow<cord.kasane.desktop.connect.DesktopConnect?>(null)
    val connectState: kotlinx.coroutines.flow.StateFlow<cord.kasane.desktop.connect.DesktopConnect?> = _connectState
    private val _connectErrorState = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val connectErrorState: kotlinx.coroutines.flow.StateFlow<String?> = _connectErrorState
    private val connectLock = Any()
    private var connectFuture: java.util.concurrent.CompletableFuture<Result<cord.kasane.desktop.connect.DesktopConnect>>? = null

    fun ensureConnectAsync(): java.util.concurrent.CompletableFuture<Result<cord.kasane.desktop.connect.DesktopConnect>> =
        synchronized(connectLock) {
            connectFuture ?: java.util.concurrent.CompletableFuture<Result<cord.kasane.desktop.connect.DesktopConnect>>().also { future ->
                connectFuture = future
                scope.launch(Dispatchers.IO) {
                    val created = if (closed) {
                        Result.failure(IllegalStateException("App closed"))
                    } else {
                        runCatching {
                            cord.kasane.desktop.connect.DesktopConnect(
                                player, scope, File(root, "connect"),
                                "${BuildInfo.version}-compose", prefetch = resolver::prefetch,
                            )
                        }
                    }
                    if (!closed) {
                        _connectState.value = created.getOrNull()
                        _connectErrorState.value = created.exceptionOrNull()?.message
                        if (autoStartConnect && settings.prefs.value.connectEnabled) {
                            created.getOrNull()?.start()
                        }
                    }
                    future.complete(created)
                }
            }
        }

    /** Synchronous accessor for CLI/tests/toggles; UI observes [connectState] without blocking. */
    val connect: cord.kasane.desktop.connect.DesktopConnect? get() = ensureConnectAsync().join().getOrNull()
    val connectError: String? get() = ensureConnectAsync().join().exceptionOrNull()?.message

    /** SIGTERM/session-kill never reaches [close] — the hook still takes mpv and the spawned
     *  helper processes (verifier, login window) down instead of leaving the sound playing. */
    private val shutdownHook = Thread({
        runCatching { engine.close() }
        runCatching { analysis.close() }
        runCatching { singBox.close() }
        runCatching { ProcessHandle.current().descendants().forEach { it.destroyForcibly() } }
    }, "kasane-shutdown")

    init {
        scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(500L)
            if (!closed) ensureConnectAsync()
        }
        proxy.streamSink = offline::onStreamBytes
        scope.launch {
            settings.prefs.collect {
                scrobbler.submitter = settings.scrobbleConfig().submitter(http)
                scrobbler.scheduleFlush()
            }
        }
        // History is scoped per account; likes live only while a session exists.
        scope.launch {
            account.state.collect { state ->
                when (state) {
                    is cord.kasane.music.auth.AccountState.SignedIn ->
                        library.setAccount(state.identity.channelId ?: state.identity.name)
                    is cord.kasane.music.auth.AccountState.Guest,
                    is cord.kasane.music.auth.AccountState.Expired -> {
                        library.setAccount(null)
                        likes.clear()
                        runCatching { sidebarPlaylistsFile.delete() }
                    }
                    else -> Unit
                }
            }
        }
        scope.launch {
            settings.prefs.map { it.offlineOnly }.distinctUntilChanged().collect { offline ->
                if (!offline && account.session() == null &&
                    (account.state.value is cord.kasane.music.auth.AccountState.Guest ||
                        account.state.value is cord.kasane.music.auth.AccountState.Unavailable)) account.restore()
            }
        }
        Runtime.getRuntime().addShutdownHook(shutdownHook)
    }

    fun setConnectEnabled(enabled: Boolean) {
        settings.update { it.copy(connectEnabled = enabled) }
        if (enabled) connect?.start() else connect?.stop()
    }

    override fun close() {
        closed = true
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        // The engine goes first and every step is isolated: a failed earlier teardown must
        // never leave mpv playing after the window is gone.
        runCatching { engine.close() }
        runCatching { playbackPersistence.flush() }
        runCatching { intelligence.close() }
        runCatching { synchronized(connectLock) { connectFuture }?.getNow(null)?.getOrNull()?.stop() }
        runCatching { mpris.close() }
        runCatching { stanzaBridge?.close() }
        runCatching { verifier.close() }
        runCatching { likes.close() }
        runCatching { proxy.close() }
        runCatching { singBox.close() }
        runCatching { scope.cancel() }
        runCatching { artworkHttp.cache?.close() }
        runCatching { artworkHttp.dispatcher.executorService.shutdown() }
        runCatching { http.dispatcher.executorService.shutdown() }
        runCatching { singBoxDownloadHttp.dispatcher.executorService.shutdown() }
    }
}
