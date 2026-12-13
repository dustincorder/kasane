package cord.kasane.music

import cord.kasane.music.diagnostics.AndroidDiagnostics
import cord.kasane.music.diagnostics.CrashRecord
import cord.kasane.music.diagnostics.CrashStore
import cord.kasane.music.diagnostics.DiagLevel
import cord.kasane.music.diagnostics.DiagLog
import cord.kasane.music.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.FixMethodOrder
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AndroidDiagnosticsTest {
    private val context get() = RuntimeEnvironment.application
    private val logsDir get() = File(context.filesDir, "logs")
    private val crashesDir get() = File(context.filesDir, "crashes")

    private fun diag(settings: AppSettings) =
        AndroidDiagnostics(context, settings, okhttp3.OkHttpClient(), CoroutineScope(Dispatchers.Unconfined))

    private fun sampleCrash() = CrashRecord(
        id = "t3st1234", timestampMs = 1_700_000_000_000, app = AndroidDiagnostics.diagnosticsInfo(),
        threadName = "worker", exceptionClass = "java.lang.RuntimeException",
        message = "boom", stacktrace = "java.lang.RuntimeException: boom\n\tat x.y(z:1)")

    @Before fun resetDiag() { DiagLog.uninstallAll(); DiagLog.minLevel = DiagLevel.INFO }
    @After fun detachDiag() { DiagLog.uninstallAll() }

    // First alphabetically: the JVM-wide uncaught handler binds this test's crash dir on install.
    @Test fun a_installEarlyInstallsHandlerAndCapturesWhenEnabled() {
        val settings = AppSettings(context)
        settings.setDiagnosticsEnabled(true)
        AndroidDiagnostics.installEarly(context)
        val handler = Thread.getDefaultUncaughtExceptionHandler()
        assertNotNull(handler)
        handler!!.uncaughtException(Thread.currentThread(), RuntimeException("diag-test crash"))
        assertTrue(crashesDir.listFiles().orEmpty().any { it.name.startsWith("crash-") && it.name.endsWith(".json") })
    }

    @Test fun optInOffWritesNoFilesAndSendsNothing() {
        val settings = AppSettings(context)
        val diagnostics = diag(settings)
        DiagLog.i("test", "must not reach the disk")
        assertFalse(File(logsDir, "kasane.log").exists())
        diagnostics.sendPending()
        assertNull(diagnostics.uiState.value.lastSendResult)
        assertFalse(diagnostics.uiState.value.diagnosticsEnabled)
    }

    @Test fun enablingDiagnosticsAttachesAndDetachesTheFileSink() {
        val settings = AppSettings(context)
        val diagnostics = diag(settings)
        diagnostics.setDiagnosticsEnabled(true)
        assertTrue(diagnostics.uiState.value.diagnosticsEnabled)
        DiagLog.i("test", "hello diagnostics")
        val logFile = File(logsDir, "kasane.log")
        assertTrue(logFile.readText().contains("hello diagnostics"))
        diagnostics.setDiagnosticsEnabled(false)
        DiagLog.i("test", "written after opt-out")
        assertFalse(logFile.readText().contains("written after opt-out"))
    }

    @Test fun crashOnPreviousLaunchCountsAsPending() {
        CrashStore(crashesDir).record(sampleCrash())
        val diagnostics = diag(AppSettings(context))
        assertEquals(1, diagnostics.uiState.value.pendingCrashes)
    }

    @Test fun sendPendingWithoutDsnReportsAndKeepsRecord() {
        val settings = AppSettings(context)
        // Force the no-DSN path regardless of a DSN baked into the build/env.
        val diagnostics = AndroidDiagnostics(context, settings, okhttp3.OkHttpClient(),
            CoroutineScope(Dispatchers.Unconfined), dsnFallback = { null })
        diagnostics.setDiagnosticsEnabled(true)
        CrashStore(crashesDir).record(sampleCrash())
        diagnostics.sendPending()
        assertEquals("no DSN configured", diagnostics.uiState.value.lastSendResult)
        // Nothing sent means the record stays pending for the export channel.
        assertEquals(1, diagnostics.uiState.value.pendingCrashes)
    }

    @Test fun exportBundleRedactsSecretsAndListsEntries() {
        val settings = AppSettings(context)
        val diagnostics = diag(settings)
        diagnostics.setDiagnosticsEnabled(true)
        DiagLog.i("test", "auth cookie=SAPISID_SECRET_12345 token=abcde12345 done")
        CrashStore(crashesDir).record(sampleCrash())
        val zip = diagnostics.exportBundle()
        assertTrue(zip.isFile)
        val names = mutableListOf<String>()
        var logText = ""
        ZipInputStream(zip.inputStream()).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                names += entry.name
                if (entry.name == "logs/kasane.log") logText = stream.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertTrue(names.toString(), "logs/kasane.log" in names)
        assertTrue(names.toString(), names.any { it.startsWith("crashes/") })
        assertTrue("manifest.json" in names)
        assertTrue("shared_prefs should ride along" , "settings-redacted.json" in names)
        assertFalse("raw secret must not ship", logText.contains("SAPISID_SECRET_12345"))
        assertFalse("raw token must not ship", logText.contains("abcde12345"))
        assertTrue(logText.contains("<redacted>"))
    }

    @Test fun bundlePreviewMirrorsTheExportAndIsRedacted() {
        val settings = AppSettings(context)
        val diagnostics = diag(settings)
        diagnostics.setDiagnosticsEnabled(true)
        DiagLog.i("test", "visitor_data=SECRETDATA123456")
        CrashStore(crashesDir).record(sampleCrash())
        val preview = diagnostics.bundlePreview().map { it.name }
        assertTrue("logs/kasane.log" in preview)
        assertTrue(preview.any { it.startsWith("crashes/crash-") })
        assertTrue("settings-redacted.json" in preview)
        assertTrue("manifest.json" in preview)
        val text = diagnostics.previewEntry("logs/kasane.log")
        assertNotNull(text)
        assertFalse(text!!.contains("SECRETDATA123456"))
    }

    @Test fun deleteAllWipesLogsAndCrashes() {
        val settings = AppSettings(context)
        val diagnostics = diag(settings)
        diagnostics.setDiagnosticsEnabled(true)
        DiagLog.i("test", "to be deleted")
        CrashStore(crashesDir).record(sampleCrash())
        diagnostics.deleteAll()
        assertFalse(File(logsDir, "kasane.log").exists())
        assertEquals(0, diagnostics.uiState.value.pendingCrashes)
    }

    @Test fun togglingDiagnosticsOffMidSendStopsFurtherUploads() {
        val server = okhttp3.mockwebserver.MockWebServer()
        // Hold the first response until consent is withdrawn, independent of thread scheduling.
        val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                val ready = release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                return okhttp3.mockwebserver.MockResponse().setResponseCode(if (ready) 200 else 500)
            }
        }
        server.start()
        try {
            val settings = AppSettings(context)
            settings.setDiagnosticsEnabled(true)
            val dsn = cord.kasane.music.diagnostics.SentryDsn(
                "abcdef0123456789abcdef0123456789", server.hostName + ":" + server.port, "9", "http")
            val diagnostics = AndroidDiagnostics(context, settings, okhttp3.OkHttpClient(),
                CoroutineScope(Dispatchers.Unconfined), injectedDsn = dsn)
            val store = CrashStore(crashesDir)
            repeat(3) { i -> store.record(sampleCrash().copy(id = "c$i", timestampMs = i.toLong())) }
            val sender = Thread { diagnostics.sendPending() }.apply { isDaemon = true; start() }
            checkNotNull(server.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS))
            settings.setDiagnosticsEnabled(false)
            release.countDown()
            sender.join(10_000)
            check(!sender.isAlive)
            assertEquals(1, server.requestCount)
            assertEquals(2, store.pendingCount())
        } finally {
            release.countDown()
            server.shutdown()
        }
    }
}
