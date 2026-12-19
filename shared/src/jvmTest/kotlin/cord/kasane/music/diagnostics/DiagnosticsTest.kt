package cord.kasane.music.diagnostics

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiagnosticsTest {
    private lateinit var dir: File

    private val info = DiagnosticsInfo("Kasane", "0.2.1-alpha", "stable", "desktop", "Linux", "6.1")

    @BeforeTest fun setUp() {
        dir = kotlin.io.path.createTempDirectory().toFile()
    }

    @AfterTest fun tearDown() {
        dir.deleteRecursively()
    }

    // ---------- RotatingFileLogSink ----------

    @Test fun `log file rotates at size and keeps bounded files`() {
        val sink = RotatingFileLogSink(dir, maxBytes = 200, keep = 3)
        repeat(20) { i -> sink.log(DiagLevel.INFO, "t", "line $i ${"x".repeat(50)}", null) }
        val files = dir.listFiles()!!.map { it.name }.toSet()
        assertTrue("kasane.log" in files)
        assertTrue("kasane.log.1" in files)
        assertFalse(files.any { it == "kasane.log.3" }, "oldest backup must be dropped")
        assertTrue(File(dir, "kasane.log").length() <= 200)
    }

    @Test fun `throwable stacktrace lands in the log`() {
        val sink = RotatingFileLogSink(dir)
        sink.log(DiagLevel.ERROR, "t", "boom", IllegalStateException("kaboom"))
        assertTrue(File(dir, "kasane.log").readText().contains("kaboom"))
    }

    // ---------- SentryClient non-fatal events ----------

    @Test fun `sendError envelope carries level error, stage tag and redacted message`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.start()
        val dsn = SentryDsn("0123456789abcdef", "127.0.0.1:" + server.port, "1", scheme = "http")
        val ok = SentryClient(OkHttpClient(), dsn).sendError(
            type = "PlaybackError",
            message = "media3 code=2004 http=403 posMs=12000",
            tags = mapOf("stage" to "stream", "track_id" to "abc123xyz99"),
            app = info,
        )
        assertTrue(ok)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"level\":\"error\""), "non-fatal level, got: $body")
        assertTrue(body.contains("\"stage\":\"stream\""))
        assertTrue(body.contains("\"track_id\":\"abc123xyz99\""))
        assertTrue(body.contains("\"type\":\"PlaybackError\""))
        server.shutdown()
    }

    @Test fun `playback reporter redacts signed-url noise before logging and sinking`() {
        var captured: PlaybackErrorReporter.PlaybackError? = null
        PlaybackErrorReporter.sink = { captured = it }
        PlaybackErrorReporter.report(
            PlaybackErrorReporter.Stage.RESOLVE, "vid123",
            "resolve failed for https://googlevideo.com/videoplayback?sig=abcdef123456&ip=1.2.3.4")
        val msg = captured!!.message
        assertFalse(msg.contains("abcdef123456"), "signed params must be scrubbed, got: $msg")
        assertTrue(msg.contains("<redacted>"))
        PlaybackErrorReporter.sink = null
    }

    // ---------- CrashStore ----------

    private fun crash(id: String = "abc12345") = CrashRecord(
        id = id, timestampMs = 1700000000000, app = info,
        threadName = "main", exceptionClass = "java.lang.IllegalStateException",
        message = "forced", stacktrace = "java.lang.IllegalStateException: forced\n\tat x.Y.z(Y.java:1)",
    )

    @Test fun `crash record round-trips and pending detects previous run`() {
        val store = CrashStore(dir)
        store.record(crash())
        assertEquals(1, store.pendingCount())
        val pending = store.pending()
        assertEquals("java.lang.IllegalStateException", pending.single().exceptionClass)
    }

    @Test fun `markSent removes record from pending`() {
        val store = CrashStore(dir)
        store.record(crash("deadbeef"))
        store.markSent("deadbeef")
        assertEquals(0, store.pendingCount())
        assertTrue(dir.listFiles()!!.any { it.name.endsWith(".sent") })
    }

    // ---------- retention ----------

    @Test fun `crash store keeps at most MAX_FILES newest records`() {
        dir.mkdirs()
        val now = System.currentTimeMillis()
        for (i in 1..12) {
            val f = File(dir, "crash-${now + i}-id$i.json")
            f.writeText("{}")
            f.setLastModified(now - 60_000 + i * 1000)
        }
        CrashStore(dir) // cleanup runs in init
        val left = dir.listFiles { f -> f.name.startsWith("crash-") }!!
        assertEquals(CrashStore.MAX_FILES, left.size)
        assertTrue(left.none { it.name.endsWith("-id1.json") || it.name.endsWith("-id2.json") },
            "oldest must go first")
        assertTrue(left.any { it.name.contains("id12") }, "newest must stay")
    }

    @Test fun `crash records older than MAX_AGE_MS are purged`() {
        dir.mkdirs()
        val stale = File(dir, "crash-1-old0000.json").apply {
            writeText("{}")
            setLastModified(System.currentTimeMillis() - CrashStore.MAX_AGE_MS - 1000)
        }
        CrashStore(dir)
        assertFalse(stale.exists())
    }

    @Test fun `deleteAll wipes pending and sent crash files`() {
        val store = CrashStore(dir)
        store.record(crash("aaaaaaaa"))
        store.record(crash("bbbbbbbb"))
        store.markSent("aaaaaaaa")
        store.deleteAll()
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun `log files past retention age are purged on sink init`() {
        dir.mkdirs()
        val old = File(dir, "kasane.log.1").apply {
            writeText("stale")
            setLastModified(System.currentTimeMillis() - RotatingFileLogSink.MAX_AGE_MS - 1000)
        }
        val fresh = File(dir, "kasane.log").apply { writeText("current") }
        RotatingFileLogSink(dir)
        assertFalse(old.exists())
        assertTrue(fresh.exists())
    }

    // ---------- Redactor ----------

    @Test fun `redacts secrets, emails and home paths`() {
        val raw = """
            GET https://googlevideo.com/videoplayback?sig=abc123&ip=203.0.113.7
            Authorization: Bearer ya29.a0AfH6SMB_longtoken
            Cookie: SAPISID=secretValue123; SID=other
            "visitorData":"Cgtxyz123"
            user mail is jane.doe@example.com
            cwd /home/slut/.local/share/cord.kasane.compose
            win C:\Users\jane\appdata
            sapisidhash 1712345678_deadbeefcafe
        """.trimIndent()
        val out = Redactor.redact(raw)
        assertFalse(out.contains("abc123"), "signed-url param must go")
        assertFalse(out.contains("ya29.a0AfH6SMB"), "bearer token must go")
        assertFalse(out.contains("secretValue123"), "cookie value must go")
        assertFalse(out.contains("Cgtxyz123"), "visitorData must go")
        assertFalse(out.contains("jane.doe@example.com"), "email must go")
        assertFalse(out.contains("/home/slut"), "home path must go")
        assertFalse(out.contains("203.0.113.7"), "client ip must go")
        assertFalse(out.contains("deadbeefcafe"), "sapisidhash must go")
        assertTrue(out.contains("~"), "home path collapses to ~")
    }

    @Test fun `redact keeps ordinary text`() {
        val benign = "playing track Espresso duration 175 volume 0.45 shuffle=true"
        assertEquals(benign, Redactor.redact(benign))
    }

    @Test fun `listening and device identifiers are scrubbed`() {
        val raw = "videoId=9bZkp7q19f0 trackId=abc123 queue=q1ab,c2de deviceId=dev-0042 peerId=peer-0042 playlistid=VLabc channelid=UCxxx"
        val out = Redactor.redact(raw)
        for (v in listOf("9bZkp7q19f0", "abc123", "dev-0042", "peer-0042", "VLabc", "UCxxx"))
            assertFalse(out.contains(v), "$v must be scrubbed: $out")
    }

    @Test fun `DiagLog scrubs messages before any sink sees them`() {
        val captured = StringBuilder()
        val sink = object : DiagSink {
            override fun log(level: DiagLevel, tag: String, message: String, throwable: Throwable?) {
                captured.append(message).append('\n')
            }
        }
        DiagLog.install(sink)
        try {
            DiagLog.i("playback", "videoId=dQw4w9WgXcQ token=sekrit123")
        } finally {
            DiagLog.uninstall(sink)
        }
        val text = captured.toString()
        assertFalse(text.contains("dQw4w9WgXcQ"))
        assertFalse(text.contains("sekrit123"))
        assertTrue(text.contains("<redacted>"))
    }

    // ---------- DiagnosticsBundle ----------

    @Test fun `bundle carries manifest, logs, crashes and redacted settings`() {
        val logs = File(dir, "logs").apply { mkdirs() }
        val crashes = File(dir, "crashes").apply { mkdirs() }
        CrashStore(crashes).record(crash())
        File(logs, "kasane.log").writeText("INFO t — token=supersecretvalue\n")
        val settings = File(dir, "settings.json").apply {
            writeText("""{"theme":"DARK","sessionCookie":"SAPISID=abc12345","path":"/home/slut/x"}""")
        }
        val zip = DiagnosticsBundle.export(File(dir, "out.zip"), info, logs, crashes, settings)
        ZipFile(zip).use { z ->
            val names = z.entries().asSequence().map { it.name }.toSet()
            assertTrue("manifest.json" in names)
            assertTrue(names.any { it.startsWith("logs/") })
            assertTrue(names.any { it.startsWith("crashes/") })
            assertTrue("settings-redacted.json" in names)
            val all = names.joinToString("\n") { z.getInputStream(z.getEntry(it)).reader().readText() }
            assertFalse(all.contains("supersecretvalue"), "log secret must be redacted")
            assertFalse(all.contains("SAPISID=abc12345"), "settings secret must be redacted")
            assertFalse(all.contains("/home/slut"), "settings path must be redacted")
        }
    }

    @Test fun `exported bundle leaks no secrets or identifiers end-to-end`() {
        val logs = File(dir, "logs").apply { mkdirs() }
        val crashes = File(dir, "crashes").apply { mkdirs() }
        RotatingFileLogSink(logs).log(DiagLevel.ERROR, "playback",
            "videoId=dQw4w9WgXcQ Authorization: Bearer toktoktok123 deviceId=dev-0042",
            RuntimeException("SAPISID=crashvalue99"))
        CrashStore(crashes).record(crash().copy(
            stacktrace = "at x.Y.z(Y.java:1) visitorData=Cgtsecret"))
        File(dir, "settings.json").writeText(
            """{"session":"cookie=SAPISID=settingssecret","mail":"a@b.co","p":"/home/slut/x"}""")
        val zip = DiagnosticsBundle.export(File(dir, "out.zip"), info, logs, crashes, File(dir, "settings.json"))
        ZipFile(zip).use { z ->
            val all = z.entries().asSequence()
                .joinToString("\n") { z.getInputStream(it).reader().readText() }
            for (leak in listOf("dQw4w9WgXcQ", "toktoktok123", "dev-0042", "SAPISID=crashvalue99",
                "Cgtsecret", "SAPISID=settingssecret", "a@b.co", "/home/slut"))
                assertFalse(all.contains(leak), "bundle leaked $leak")
        }
    }

    // ---------- SentryClient ----------

    @Test fun `dsn parses canonical form only`() {
        val d = SentryDsn.parse("https://abcdef0123456789abcdef0123456789@o123.ingest.sentry.io/456")
        assertNotNull(d)
        assertEquals("https://o123.ingest.sentry.io/api/456/envelope/", d.envelopeUrl)
        assertNull(SentryDsn.parse(""))
        assertNull(SentryDsn.parse("https://short@host/1"))
        assertNull(SentryDsn.parse("http://abcdef0123456789abcdef0123456789@host/1"))
    }

    @Test fun `envelope POST hits the ingest endpoint with auth header`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200))
        server.start()
        try {
            val dsn = SentryDsn("abcdef0123456789abcdef0123456789", server.hostName + ":" + server.port, "9", "http")
            val sent = SentryClient(OkHttpClient(), dsn).send(crash())
            assertTrue(sent)
            val req = server.takeRequest()
            assertEquals("/api/9/envelope/", req.path)
            assertTrue(req.getHeader("X-Sentry-Auth")!!.contains("sentry_key=abcdef0123456789abcdef0123456789"))
            val body = req.body.readUtf8()
            val lines = body.split("\n")
            assertTrue(lines[0].contains("\"event_id\""))
            assertTrue(lines[1].contains("\"type\":\"event\""))
            assertTrue(lines[2].contains("IllegalStateException"))
            assertTrue(lines[2].contains("\"stacktrace\""))
        } finally {
            server.shutdown()
        }
    }

    @Test fun `send never throws on network failure`() {
        val dead = SentryDsn("abcdef0123456789abcdef0123456789", "localhost:1", "9", "http")
        assertFalse(SentryClient(OkHttpClient(), dead).send(crash()))
    }

    // ---------- sendLogs & DiagnosticsUploadLimiter ----------

    @Test fun `sendLogs redacts secrets, bounds payload, and posts info envelope`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.start()
        try {
            val dsn = SentryDsn("0123456789abcdef", "127.0.0.1:" + server.port, "1", scheme = "http")
            val oversized = ("line Authorization: Bearer secretToken99 /home/slut/dir\n").repeat(2500)
            val ok = SentryClient(OkHttpClient(), dsn).sendLogs(oversized, info)
            assertTrue(ok)
            val body = server.takeRequest().body.readUtf8()
            assertTrue(body.contains("\"level\":\"info\""))
            assertTrue(body.contains("\"kind\":\"diagnostic_log\""))
            assertTrue(body.contains("\"truncated\":true"))
            assertFalse(body.contains("secretToken99"))
            assertFalse(body.contains("/home/slut"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun `upload limiter enforces 10-min cooldown, 5-per-day cap, persistence, and failure backoff`() {
        var now = 1_000_000_000_000L
        val rateFile = File(dir, "rate.txt")
        val limiter = DiagnosticsUploadLimiter(rateFile) { now }

        assertEquals(UploadGate.Allowed, limiter.checkLogUpload())

        // Failed upload triggers 60s backoff without consuming the 5/day quota
        limiter.recordLogUploadFailure()
        val afterFail = limiter.checkLogUpload()
        assertTrue(afterFail is UploadGate.RateLimited)
        now += DiagnosticsUploadLimiter.FAILURE_BACKOFF_MS
        assertEquals(UploadGate.Allowed, limiter.checkLogUpload())

        // 5 successful uploads spaced 10 minutes apart
        repeat(DiagnosticsUploadLimiter.MAX_LOGS_PER_DAY) { i ->
            assertEquals(UploadGate.Allowed, limiter.checkLogUpload(), "attempt $i should be allowed")
            limiter.recordLogUploadSuccess()
            // Immediate retry is blocked by 10-min cooldown
            assertTrue(limiter.checkLogUpload() is UploadGate.RateLimited)
            now += DiagnosticsUploadLimiter.LOG_COOLDOWN_MS
        }

        // 6th attempt within 24h is blocked by daily cap even after cooldown
        val capped = limiter.checkLogUpload()
        assertTrue(capped is UploadGate.RateLimited)

        // New instance reads persisted timestamps from disk
        val reloaded = DiagnosticsUploadLimiter(rateFile) { now }
        assertTrue(reloaded.checkLogUpload() is UploadGate.RateLimited)

        // Advancing past 24h from the first upload frees a slot
        now += DiagnosticsUploadLimiter.DAY_MS
        assertEquals(UploadGate.Allowed, reloaded.checkLogUpload())
    }

    @Test fun `non-fatal error limiter deduplicates within 5 min and caps at 10 per hour`() {
        var now = 1_000_000_000_000L
        val limiter = DiagnosticsUploadLimiter(File(dir, "rate.txt")) { now }
        assertTrue(limiter.allowNonFatalError("stream:403"))
        assertFalse(limiter.allowNonFatalError("stream:403"), "duplicate within 5 min must be suppressed")
        now += DiagnosticsUploadLimiter.NON_FATAL_DEDUPE_MS
        assertTrue(limiter.allowNonFatalError("stream:403"), "duplicate after 5 min is allowed")

        repeat(8) { i -> assertTrue(limiter.allowNonFatalError("err:$i")) }
        assertFalse(limiter.allowNonFatalError("err:overflow"))
    }

    @Test fun `collectRecentLogs reads rotated logs oldest-first and redacts`() {
        val logs = File(dir, "logs").apply { mkdirs() }
        File(logs, "kasane.log.1").writeText("older line Cookie: SAPISID=abc123\n")
        File(logs, "kasane.log").writeText("newer line /home/slut/music\n")
        val collected = collectRecentLogs(logs)
        assertNotNull(collected)
        assertTrue(collected.indexOf("older line") < collected.indexOf("newer line"))
        assertFalse(collected.contains("abc123"))
        assertFalse(collected.contains("/home/slut"))
    }

}
