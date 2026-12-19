package cord.kasane.desktop.diagnostics

import cord.kasane.desktop.DesktopSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopDiagnosticsTest {
    private lateinit var root: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @BeforeTest fun setUp() {
        root = kotlin.io.path.createTempDirectory().toFile()
    }

    @AfterTest fun tearDown() {
        scope.cancel()
        root.deleteRecursively()
    }

    private fun diagnostics(): DesktopDiagnostics {
        val settings = DesktopSettings(File(root, "settings.json"))
        return DesktopDiagnostics(root, settings, OkHttpClient(), scope)
    }

    /** The prefs collector is async like in production; give it real time to deliver. */
    private fun await(cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3000
        while (!cond() && System.currentTimeMillis() < deadline) Thread.sleep(10)
    }

    @Test fun `opt-in off writes no files and exposes disabled state`() {
        val diag = diagnostics()
        await { diag.uiState.value.pendingCrashes == 0 }
        assertFalse(diag.uiState.value.diagnosticsEnabled)
        assertFalse(File(root, "logs").exists(), "no log dir while opted out")
        assertEquals(0, diag.uiState.value.pendingCrashes)
    }

    @Test fun `enabling starts the file sink`() {
        val diag = diagnostics()
        diag.setDiagnosticsEnabled(true)
        await { diag.uiState.value.diagnosticsEnabled }
        cord.kasane.music.diagnostics.DiagLog.i("test", "hello diagnostics")
        assertTrue(diag.uiState.value.diagnosticsEnabled)
        assertTrue(File(root, "logs/kasane.log").readText().contains("hello diagnostics"))
    }

    @Test fun `sendPending is a no-op without DSN`() {
        // Force the no-DSN path regardless of a DSN baked into the build/env.
        val diag = DesktopDiagnostics(root, DesktopSettings(File(root, "settings.json")),
            OkHttpClient(), scope, dsnFallback = { null })
        diag.setDiagnosticsEnabled(true)
        await { diag.uiState.value.diagnosticsEnabled }
        // No network is attempted: the gate exits on the missing DSN before any call.
        diag.sendPending()
        assertEquals("no DSN configured", diag.uiState.value.lastSendResult)
    }

    @Test fun `export bundle survives empty diagnostics dirs`() {
        val diag = diagnostics()
        val zip = diag.exportBundle(root)
        assertTrue(zip.isFile)
        java.util.zip.ZipFile(zip).use { z ->
            assertTrue(z.entries().asSequence().any { it.name == "manifest.json" })
        }
    }

    @Test fun `deleteAll wipes logs and crashes`() {
        val diag = diagnostics()
        File(root, "logs").mkdirs()
        File(root, "logs/kasane.log").writeText("x")
        cord.kasane.music.diagnostics.CrashStore(File(root, "crashes")).record(
            cord.kasane.music.diagnostics.CrashRecord(
                id = "wipeme12", timestampMs = 1, app = diag.info, threadName = "t",
                exceptionClass = "java.lang.Error", message = null, stacktrace = "s"))
        diag.deleteAll()
        assertFalse(File(root, "logs/kasane.log").exists())
        assertEquals(0, diag.uiState.value.pendingCrashes)
    }

    @Test fun `toggling diagnostics off mid-send stops further uploads`() {
        val server = okhttp3.mockwebserver.MockWebServer()
        val releaseFirstResponse = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                check(releaseFirstResponse.await(10, java.util.concurrent.TimeUnit.SECONDS))
                return okhttp3.mockwebserver.MockResponse().setResponseCode(200)
            }
        }
        server.start()
        try {
            val settings = DesktopSettings(File(root, "settings.json"))
            val dsn = cord.kasane.music.diagnostics.SentryDsn(
                "abcdef0123456789abcdef0123456789", server.hostName + ":" + server.port, "9", "http")
            val diag = DesktopDiagnostics(root, settings, OkHttpClient(), scope, injectedDsn = dsn)
            diag.setDiagnosticsEnabled(true)
            val store = cord.kasane.music.diagnostics.CrashStore(File(root, "crashes"))
            repeat(3) { i ->
                store.record(cord.kasane.music.diagnostics.CrashRecord(
                    id = "c$i", timestampMs = i.toLong(), app = diag.info, threadName = "t",
                    exceptionClass = "java.lang.Error", message = null, stacktrace = "s"))
            }
            // Send on a worker thread; flip consent the moment the first envelope lands.
            val sender = Thread { diag.sendPending() }.apply { isDaemon = true; start() }
            // Hold the response until consent is revoked. Receiving a request alone does
            // not prevent a fast server from completing it and accepting the next one.
            assertTrue(server.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS) != null)
            diag.setDiagnosticsEnabled(false)
            releaseFirstResponse.countDown()
            sender.join(10_000)
            assertEquals(1, server.requestCount, "consent revoked mid-flight — queue must drop, not retry")
            assertEquals(2, store.pendingCount(), "unsent records stay pending, nothing is lost or retried")
        } finally {
            releaseFirstResponse.countDown()
            server.shutdown()
        }
    }

    @Test fun `sendLogs uploads redacted logs and enforces rate limit on immediate retry`() {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(200))
        server.start()
        try {
            var now = 1_700_000_000_000L
            val settings = DesktopSettings(File(root, "settings.json"))
            val dsn = cord.kasane.music.diagnostics.SentryDsn(
                "abcdef0123456789abcdef0123456789", server.hostName + ":" + server.port, "9", "http")
            val diag = DesktopDiagnostics(root, settings, OkHttpClient(), scope, injectedDsn = dsn, nowMs = { now })
            diag.setDiagnosticsEnabled(true)
            File(root, "logs").mkdirs()
            File(root, "logs/kasane.log").writeText("INFO test — token=supersecret99\n")

            assertTrue(diag.sendLogs())
            assertEquals("logs sent to GlitchTip", diag.uiState.value.lastSendResult)
            assertEquals(1, server.requestCount)
            val body = server.takeRequest().body.readUtf8()
            assertFalse(body.contains("supersecret99"))

            assertFalse(diag.sendLogs())
            assertTrue(diag.uiState.value.lastSendResult.orEmpty().startsWith("rate limited"))
            assertEquals(1, server.requestCount, "rate-limited call must not hit network")
        } finally {
            server.shutdown()
        }
    }
}
