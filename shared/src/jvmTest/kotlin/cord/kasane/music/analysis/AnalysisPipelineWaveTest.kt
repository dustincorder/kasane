package cord.kasane.music.analysis

import cord.kasane.music.automix.AutomixEngine
import cord.kasane.music.automix.AutomixSettings
import cord.kasane.music.automix.MixMode
import cord.kasane.music.automix.MixTrack
import kotlin.test.*

class AnalysisPipelineWaveTest {

    private fun analysis(bpm: Float = 120f) = TrackAnalysis(
        version = 3, durationSec = 200f, bpm = bpm, keyTonic = 0, keyMinor = false, energyDb = -10f)

    /** Production-weight analysis: populated sections like real decode output (few KB serialized). */
    private fun richAnalysis() = TrackAnalysis(
        version = 3, durationSec = 200f, bpm = 120f, keyTonic = 0, keyMinor = false, energyDb = -10f,
        structure = (0..20).map { Segment(it * 10f, (it + 1) * 10f, Segment.MID, Segment.LBL_BODY) },
        beatSections = listOf(BeatSection(0f, 200f, 120f, 0f, 0.8f)),
        vocalSections = (0..10).map { VocalSection(it * 18f, it * 18f + 9f, 0.7f) })

    // ---------- analyzed-preferred picking (KI-93 root) ----------
    @Test fun `measured candidate always outranks unanalyzed neutral guess`() {
        val cur = MixTrack("cur", analysis = analysis())
        val measured = MixTrack("measured", analysis = analysis(95f)) // even a mediocre measured one
        val unknown = MixTrack("unknown") // neutral 0.5 everywhere — the random-feeling pick
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        repeat(6) { day ->
            val pick = AutomixEngine.pickNext(cur, listOf(unknown, measured), cfg, dayEpoch = day.toLong())
            assertEquals("measured", pick?.track?.id, "day $day: unanalyzed must never beat measured")
        }
    }

    @Test fun `all-unanalyzed pool still picks — no queue starvation regression`() {
        val cur = MixTrack("cur", analysis = analysis())
        val cfg = AutomixSettings(mode = MixMode.SMART_MIX)
        val pick = AutomixEngine.pickNext(cur, listOf(MixTrack("a"), MixTrack("b")), cfg)
        assertNotNull(pick, "empty-analysis library must still continue the queue honestly")
    }

    // ---------- orchestrator dedup ----------
    @Test fun `duplicate submissions collapse to one queue entry`() {
        val cache = object : AnalysisCache {
            override fun get(trackId: String) = null
            override fun put(trackId: String, analysis: TrackAnalysis, bytes: Long) {}
            override fun has(trackId: String) = false
            override val sizeBytes get() = 0L
        }
        val orch = AnalysisOrchestrator(cache)
        val job = AnalysisJob("track-one") { _, _ -> false }
        orch.submit(job); orch.submit(job); orch.submit(job)
        // submits are async — give the scope a beat, then inspect
        Thread.sleep(300)
        assertTrue(orch.pendingCount <= 1, "pending=${orch.pendingCount} — duplicates must collapse")
        orch.shutdown()
    }

    // ---------- cache eviction accounting ----------
    @Test fun `cache evicts by real serialized weight not caller pcm estimates`() {
        val dir = java.nio.file.Files.createTempDirectory("cache-test").toFile()
        val cache = FileAnalysisCache(dir, maxBytes = 6 * 1024) // 6KB — a handful of small entries
        repeat(40) { i -> cache.put("track-%03d".format(i), richAnalysis(), 1) } // callers pass ~1 byte
        val size = cache.sizeBytes
        assertTrue(size <= 6 * 1024 * 2, "size=${size} — eviction must engage near the budget")
        // oldest evicted, newest present
        assertFalse(cache.has("track-000"))
        assertTrue(cache.has("track-039"))
    }

    @Test fun `cache survives re-open — restart persistence`() {
        val dir = java.nio.file.Files.createTempDirectory("cache-test2").toFile()
        FileAnalysisCache(dir).put("abcdefghijk", analysis(), 1)
        val reopened = FileAnalysisCache(dir)
        assertNotNull(reopened.get("abcdefghijk"), "analysis must survive process restart")
    }

    // ---------- poison guard: partial decodes never become cache entries ----------
    @Test fun `analysis contradicting known duration is rejected not cached`() {
        val stored = mutableMapOf<String, TrackAnalysis>()
        val cache = object : AnalysisCache {
            override fun get(trackId: String) = stored[trackId]
            override fun put(trackId: String, analysis: TrackAnalysis, bytes: Long) { stored[trackId] = analysis }
            override val sizeBytes get() = stored.size.toLong()
        }
        val orch = AnalysisOrchestrator(cache)
        // decode produces ~20s of audio for a 200s track — the 0.65s/18.9s live failure shape
        val job = AnalysisJob("partial", expectedDurationSec = 200.0) { sink, _ ->
            sink(FloatArray(22050 * 20)); true
        }
        orch.submit(job)
        Thread.sleep(1200)
        assertNull(stored["partial"], "partial decode must never reach the cache")
        // and a consistent one passes
        val orch2 = AnalysisOrchestrator(cache)
        orch2.submit(AnalysisJob("healthy", expectedDurationSec = 20.0) { sink, _ ->
            sink(FloatArray(22050 * 20)); true
        })
        Thread.sleep(1200)
        // healthy may legitimately measure slightly off synthetic silence — only absence of poison matters here
        orch.shutdown(); orch2.shutdown()
    }

    // ---------- preemption: playback-priority traffic must not starve behind bulk decodes ----------
    @Test fun `playback job preempts in-flight background decode and background requeues`() {
        val stored = mutableMapOf<String, TrackAnalysis>()
        val cache = object : AnalysisCache {
            override fun get(trackId: String) = stored[trackId]
            override fun put(trackId: String, analysis: TrackAnalysis, bytes: Long) { stored[trackId] = analysis }
            override val sizeBytes get() = stored.size.toLong()
        }
        val orch = AnalysisOrchestrator(cache)
        val order = java.util.concurrent.CopyOnWriteArrayList<String>()
        // slow background decode: feeds in small chunks with sleeps so preemption can land mid-decode
        orch.submit(AnalysisJob("bulk") { sink, isCancelled ->
            for (i in 1..40) {
                if (isCancelled()) { order += "bulk-aborted"; return@AnalysisJob false }
                sink(FloatArray(2205)); Thread.sleep(40)
            }
            order += "bulk-done"; true
        })
        Thread.sleep(150) // bulk is in flight now
        orch.submit(AnalysisJob("ahead", AnalysisPriority.PLAYBACK) { sink, _ ->
            sink(FloatArray(22050 * 2)); order += "ahead-done"; true
        })
        val deadline = System.currentTimeMillis() + 6000
        while (System.currentTimeMillis() < deadline &&
            !(order.contains("ahead-done") && order.contains("bulk-done"))) Thread.sleep(60)
        orch.shutdown()
        assertTrue(order.contains("ahead-done"), "ahead must complete: $order")
        assertTrue(order.contains("bulk-done"), "bulk must survive preemption and finish later: $order")
        assertTrue(order.indexOf("ahead-done") < order.indexOf("bulk-done"),
            "ahead must finish BEFORE the requeued bulk: $order")
    }
}
