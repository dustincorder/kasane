package cord.kasane.music

import android.app.Application
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import cord.kasane.music.network.applyDynamicProxy
import androidx.room.Room
import cord.kasane.music.data.KasaneDatabase
import cord.kasane.music.data.CatalogCache
import cord.kasane.music.data.RoomCatalogCacheStore
import cord.kasane.music.data.CachedCatalogRepository
import cord.kasane.music.playback.PlaybackManager
import cord.kasane.music.provider.YouTubeMusicProvider

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class KasaneApplication : Application() {
    val neural by lazy {
        cord.kasane.music.neural.NeuralLibrary(
            java.io.File(noBackupFilesDir, "neural"),
            httpClient,
            applicationScope,
            initDelayMs = 2_000L,
        ) {
            settings.offlineOnly.value
        }
    }

    lateinit var database: KasaneDatabase
        private set

    lateinit var settings: cord.kasane.music.settings.AppSettings
        private set

    lateinit var offline: cord.kasane.music.offline.OfflineManager
        private set

    lateinit var searchHistory: cord.kasane.music.settings.SearchHistory
        private set

    private val applicationScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    lateinit var playbackManager: PlaybackManager
        private set

    @Volatile
    var connect: cord.kasane.music.connect.ConnectService? = null
        private set

    val remote = kotlinx.coroutines.flow.MutableStateFlow<cord.kasane.music.connect.RemoteController?>(null)

    /** Leading-silence of the playing file detected by PlaybackService's SilenceTap — the lyrics
     *  timeline shifts by this much (music-video intros); 0 on a normal track. */
    val introSilenceMs = kotlinx.coroutines.flow.MutableStateFlow(0L)

    /** Active radio tuner chips (`All`, `Familiar`, `Discover`, ...) and chip-selection commands. */
    val radioChips = kotlinx.coroutines.flow.MutableStateFlow<List<cord.kasane.music.provider.RadioChip>>(emptyList())
    val radioChipRequests = kotlinx.coroutines.flow.MutableSharedFlow<cord.kasane.music.provider.RadioChip>(extraBufferCapacity = 4)
    val radioAudioResolver by lazy {
        cord.kasane.music.provider.RadioAudioResolver(
            searchSongs = { query -> ytProvider.catalog.search(query, cord.kasane.music.model.CatalogKind.SONG).shelves.flatMap { it.items } },
        )
    }

    /** Scrobble pump fed by PlaybackService; the submitter follows the settings pick. */
    lateinit var scrobbler: cord.kasane.music.scrobble.Scrobbler
        private set

    /** Shared audio-cache stores — hoisted so the analysis controller reads the saved cache. */
    lateinit var audioStores: cord.kasane.music.offline.AudioStores
        private set

    /** Android adapter of the shared audio-analysis engine (background decode + playback tap). */
    lateinit var analysisController: cord.kasane.music.analysis.AndroidAnalysisController
    lateinit var backgroundWork: cord.kasane.music.backgroundwork.AndroidBackgroundWork
        private set

    /** Listener profile + mood engine state — single binding point for UI and future recs. */
    lateinit var profileManager: cord.kasane.music.profile.ProfileManager
        private set

    lateinit var ytProvider: YouTubeMusicProvider

    /** Shared client with the offline gate; also used for watch-report pings. */
    lateinit var httpClient: okhttp3.OkHttpClient
        private set

    /** Built-in sing-box core supervisor (active on +singbox builds). */
    lateinit var singBox: cord.kasane.music.network.SingBoxProcessRunner
        private set

    lateinit var accountRepository: cord.kasane.music.auth.AccountRepository
        private set

    lateinit var accountLibraryProvider: cord.kasane.music.provider.AccountLibraryProvider
        private set

    lateinit var catalogCache: CatalogCache
        private set

    lateinit var cachedCatalog: CachedCatalogRepository
        private set

    lateinit var lyrics: cord.kasane.music.lyrics.LyricsRepository
        private set

    lateinit var metadata: cord.kasane.music.metadata.MetadataRepository
        private set

    lateinit var updates: cord.kasane.music.update.AndroidUpdates
        private set

    lateinit var musicSegments: cord.kasane.music.playback.MusicSegments
        private set

    lateinit var diagnostics: cord.kasane.music.diagnostics.AndroidDiagnostics
        private set

    lateinit var localLibrary: cord.kasane.music.locallibrary.LocalLibraryManager
        private set

    override fun onCreate() {
        super.onCreate()
        // First: the uncaught handler must exist before any component can crash.
        cord.kasane.music.diagnostics.AndroidDiagnostics.installEarly(this)
        settings = cord.kasane.music.settings.AppSettings(this)
        searchHistory = cord.kasane.music.settings.SearchHistory(this)

        renameLegacyDatabase()
        database = Room.databaseBuilder(
            applicationContext,
            KasaneDatabase::class.java,
            DATABASE_NAME
        ).addMigrations(KasaneDatabase.MIGRATION_1_2, KasaneDatabase.MIGRATION_2_3, KasaneDatabase.MIGRATION_3_4, KasaneDatabase.MIGRATION_4_5, KasaneDatabase.MIGRATION_5_6, KasaneDatabase.MIGRATION_6_7, KasaneDatabase.MIGRATION_7_8, KasaneDatabase.MIGRATION_8_9, KasaneDatabase.MIGRATION_9_10, KasaneDatabase.MIGRATION_10_11, KasaneDatabase.MIGRATION_11_12, KasaneDatabase.MIGRATION_12_13).build()

        cord.kasane.music.network.installSocksAuthenticator { settings.proxyConfig.value }
        val bundledSingBox = java.io.File(applicationInfo.nativeLibraryDir, "libsingbox.so")
            .takeIf { it.isFile && it.canExecute() }
        singBox = cord.kasane.music.network.SingBoxProcessRunner(
            rootDir = filesDir,
            scope = applicationScope,
            downloadClient = null,
            offline = { settings.offlineOnly.value },
            bundledBinary = bundledSingBox,
            canDownload = false,
            unsupportedReason = "Built-in sing-box core is not included in the lean APK. Install the arm64 +singbox APK from GitHub Releases, or use SOCKS5 mode with external sing-box / NekoBox / qWDTT.",
            onReady = { if (::httpClient.isInitialized) httpClient.connectionPool.evictAll() },
        )
        httpClient = okhttp3.OkHttpClient.Builder()
            .apply {
                if (BuildConfig.UPDATE_CHANNEL == "nightly")
                    eventListenerFactory { cord.kasane.music.diagnostics.NightlyTrace.network(it) }
            }
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .applyDynamicProxy(
                config = { settings.proxyConfig.value },
                singBoxPort = { singBox.state.value.activePort },
            )
            .addInterceptor(cord.kasane.music.offline.OfflineGateInterceptor { settings.offlineOnly.value })
            .build()
        Runtime.getRuntime().addShutdownHook(Thread { runCatching { singBox.close() } })
        applicationScope.launch {
            settings.proxyConfig.collect { cfg ->
                singBox.apply(cfg)
                httpClient.connectionPool.evictAll()
            }
        }
        coil.Coil.setImageLoader(
            coil.ImageLoader.Builder(this)
                .okHttpClient(httpClient)
                .build()
        )
        musicSegments = cord.kasane.music.playback.MusicSegments(filesDir, httpClient, applicationScope,
            allowed = { !settings.offlineOnly.value && settings.skipNonMusic.value })
        diagnostics = cord.kasane.music.diagnostics.AndroidDiagnostics(this, settings, httpClient, applicationScope)
        localLibrary = cord.kasane.music.locallibrary.LocalLibraryManager(this)
        ytProvider = YouTubeMusicProvider(
            client = httpClient,
            playerDiagnostic = { cord.kasane.music.diagnostics.DiagLog.d("playback", it) },
            accountSession = { accountRepository.session() },
            verificationRuntime = cord.kasane.music.provider.verification.WebViewVerificationRuntime(applicationContext),
            clientProfile = cord.kasane.music.provider.deviceClientProfile(
                userAgent = android.webkit.WebSettings.getDefaultUserAgent(applicationContext),
                platform = if (resources.configuration.smallestScreenWidthDp >= 600) "TABLET" else "MOBILE",
                osName = "Android", osVersion = android.os.Build.VERSION.RELEASE),
        )
        accountLibraryProvider = ytProvider.catalog
        catalogCache = CatalogCache(RoomCatalogCacheStore(database.catalogCacheDao()))
        cachedCatalog = CachedCatalogRepository(catalogCache, ytProvider.catalog)
        lyrics = cord.kasane.music.lyrics.LyricsRepository(database, httpClient, ytProvider.catalog,
            { accountRepository.session() },
            onResolved = { track, res -> diagnostics.recordLyricsResolution(track, res) })
        metadata = cord.kasane.music.metadata.MetadataRepository(database, httpClient,
            { settings.enrichMetadata.value })
        accountRepository = cord.kasane.music.auth.AccountRepository(
            cord.kasane.music.auth.KeystoreSessionStore(this), ytProvider.catalog::identity)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            // An explicit guest must not resurrect a stored account session (shared SessionPolicy).
            if (cord.kasane.music.auth.SessionPolicy.restoresStoredSession(settings.sessionMode())) {
                accountRepository.restore()
            }
        }

        audioStores = cord.kasane.music.offline.AudioStores(this, settings)
        offline = cord.kasane.music.offline.OfflineManager(
            context = this,
            dao = database.audioDao(),
            trackDao = database.trackDao(),
            stores = audioStores,
            settings = settings,
            resolve = ytProvider.hlsResolver::resolveForSave,
            network = cord.kasane.music.playback.OkHttpMediaDataSource.Factory(httpClient),
            http = httpClient,
            scope = applicationScope,
            recoverArtworkUrl = { id -> ytProvider.catalog.radioPage(id).tracks.firstOrNull { it.id == id }?.thumbnailUri },
            onTrackSaved = { id ->
                if (settings.skipNonMusic.value) musicSegments.request(id)
                database.trackDao().getTrackById(id)?.let { track ->
                    metadata.enrichIfMissing(track)
                    runCatching { lyrics.lyricsFor(track) } // persist lyrics offline alongside the audio
                    // Official release cover (CAA) replaces the YTM thumbnail for offline display.
                    metadata.metadataFor(track)?.coverArtUrl?.let { url ->
                        runCatching { offline.saveArtworkFrom(id, url) }
                    }
                }
            },
        )

        analysisController = cord.kasane.music.analysis.AndroidAnalysisController(
            this, database.audioDao(), audioStores.saved, audioStores.temp, applicationScope, neural)
        applicationScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            neural.state.map { it.enabled }.distinctUntilChanged().collect { enabled ->
                if (enabled) {
                    analysisController.scanCollection()
                    localLibrary.tracks.value.forEach { track ->
                        track.streamUri?.let { analysisController.analyzeLocalFile(track.id, java.io.File(it)) }
                    }
                }
            }
        }
        backgroundWork = cord.kasane.music.backgroundwork.AndroidBackgroundWork(
            analysisController, offline, database.trackDao(), applicationScope)
        analysisController.workEvents = backgroundWork
        backgroundWork.start()
        // UI contract for the background-analysis dialog: resolve titles lazily, never in the worker path.
        analysisController.startActiveWatcher { id ->
            runCatching { database.trackDao().getTrackById(id) }.getOrNull()?.let { it.title to it.artist }
        }
        profileManager = cord.kasane.music.profile.ProfileManager(
            this, applicationScope, analysisController::analysis, neural)
        // foreground/background pause hook — zero-dependency activity counting
        var startedActivities = 0
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: android.app.Activity) {
                startedActivities++
                analysisController.setForeground(true)
            }
            override fun onActivityStopped(a: android.app.Activity) {
                if (--startedActivities <= 0) { startedActivities = 0; analysisController.setForeground(false) }
            }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        applicationScope.launch {
            kotlinx.coroutines.delay(10_000) // let startup settle; analysis is lowest priority
            analysisController.scanCollection()
        }

        scrobbler = cord.kasane.music.scrobble.Scrobbler(applicationScope,
            cord.kasane.music.scrobble.JsonScrobbleQueueStore(java.io.File(filesDir, "scrobbles.json")))
        applicationScope.launch {
            settings.scrobbleConfig.collect { config ->
                scrobbler.submitter = config.submitter(httpClient)
                scrobbler.scheduleFlush()
            }
        }

        playbackManager = PlaybackManager(
            context = applicationContext,
            trackDao = database.trackDao(),
            ytProvider = ytProvider,
            canRecordHistory = { settings.historyRecordingEnabled(accountRepository.session() != null) },
            historyOwner = { if (accountRepository.session() != null) "account" else "guest" },
            artwork = { offline.artwork.value },
        )

        updates = cord.kasane.music.update.AndroidUpdates.create(
            this, httpClient, applicationScope,
            readLastCheckMs = settings::readUpdateCheckMs,
            writeLastCheckMs = settings::writeUpdateCheckMs)
        // Offline Only blocks every outgoing request — never burn the OTA check behind it.
        if (!settings.offlineOnly.value) updates.checkOnStart()

        applicationScope.launch {
            settings.connectEnabled.collect { enabled ->
                if (enabled && connect == null) {
                    connect = cord.kasane.music.connect.AndroidConnect
                        .createService(applicationContext, playbackManager, BuildConfig.VERSION_NAME, applicationScope)
                        .also {
                            it.start()
                            remote.value = cord.kasane.music.connect.RemoteController(
                                it.manager, playbackManager, applicationScope)
                        }
                } else if (!enabled) {
                    connect?.stop()
                    connect = null
                    remote.value = null
                }
            }
        }
    }

    /** Earlier builds named the database after the old project name; keep the user's data. */
    private fun renameLegacyDatabase() {
        val legacy = getDatabasePath(LEGACY_DATABASE_NAME)
        if (!legacy.exists() || getDatabasePath(DATABASE_NAME).exists()) return
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            val from = getDatabasePath(LEGACY_DATABASE_NAME + suffix)
            if (from.exists()) from.renameTo(getDatabasePath(DATABASE_NAME + suffix))
        }
    }

    private companion object {
        const val DATABASE_NAME = "kasane.db"
        const val LEGACY_DATABASE_NAME = "kanade.db"
    }
}
