package cord.kasane.music.analysis

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private const val SR = 22050

/** Click-train: short percussive impulses at [bpm] over a quiet pad — beats must be detectable. */
private fun clickTrain(bpm: Double, seconds: Float, sr: Int = SR): FloatArray {
    val n = (seconds * sr).toInt()
    val out = FloatArray(n)
    val interval = sr * 60.0 / bpm
    var next = 0.0
    while (next < n) {
        val start = next.toInt()
        for (k in 0 until min(0.015 * sr, (n - start).toDouble()).toInt()) {
            out[start + k] += (0.9f * sin(2.0 * PI * 180.0 * k / sr) * (1.0 - k / (0.015 * sr))).toFloat()
        }
        next += interval
    }
    // quiet harmonic pad so the signal isn't pure clicks
    for (i in 0 until n) out[i] += 0.05f * sin(2.0 * PI * 220.0 * i / sr).toFloat()
    return out
}

/** Sustained chord: sum of sine partials at the given frequencies, constant amplitude. */
private fun chord(freqs: List<Double>, seconds: Float, amp: Float = 0.3f, sr: Int = SR): FloatArray {
    val n = (seconds * sr).toInt()
    return FloatArray(n) { i ->
        (freqs.sumOf { f -> sin(2.0 * PI * f * i / sr) } / freqs.size * amp).toFloat()
    }
}

private fun sine(freq: Double, seconds: Float, amp: Float, sr: Int = SR) = chord(listOf(freq), seconds, amp, sr)

private fun noise(seconds: Float, amp: Float, sr: Int = SR): FloatArray {
    val rnd = Random(42)
    return FloatArray((seconds * sr).toInt()) { (rnd.nextFloat() * 2 - 1) * amp }
}

private fun silence(seconds: Float, sr: Int = SR) = FloatArray((seconds * sr).toInt())

/** Feed in small blocks (streaming contract) rather than one giant array. */
private fun analyze(pcm: FloatArray, sr: Int = SR, block: Int = 2048): TrackAnalysis {
    val a = StreamingAnalyzer(sr)
    var pos = 0
    while (pos < pcm.size) {
        val len = min(block, pcm.size - pos)
        a.feed(pcm, pos, len)
        pos += len
    }
    return a.result()
}

class AudioAnalysisEngineTest {

    @Test fun `fft magnitudes peak at sine bin`() {
        val n = 2048
        val bin = 100
        val re = FloatArray(n) { sin(2.0 * PI * bin * it / n).toFloat() }
        val im = FloatArray(n)
        val mag = Fft.magnitudes(re, im)
        val peakBin = mag.indices.maxByOrNull { mag[it] }!!
        assertEquals(bin, peakBin)
        assertTrue("peak dominates", mag[bin] > 50f * mag[(bin + 100) % mag.size])
    }

    @Test fun `bpm 120 detected from click train`() {
        val r = analyze(clickTrain(120.0, 30f))
        assertNotNull("bpm present", r.bpm)
        assertTrue("bpm ${r.bpm} within ±3 of 120 (or half/double-time)", withinTempo(r.bpm!!.toDouble(), 120.0))
        assertTrue("beat phase set", r.beatPhaseSec >= 0f)
    }

    @Test fun `bpm 174 detected from click train`() {
        val r = analyze(clickTrain(174.0, 30f))
        assertNotNull(r.bpm)
        assertTrue("bpm ${r.bpm} within ±3 of 174 (or half/double-time)", withinTempo(r.bpm!!.toDouble(), 174.0))
    }

    /** Accept x0.5/x2 octave ambiguity — standard for autocorrelation BPM. */
    private fun withinTempo(actual: Double, target: Double) =
        listOf(target, target / 2, target * 2).any { abs(actual - it) <= 3.0 }

    @Test fun `pure sine yields no bpm`() {
        val r = analyze(sine(440.0, 20f, 0.5f))
        assertNull("no rhythm hallucination on pure tone, got ${r.bpm}", r.bpm)
    }

    @Test fun `A minor chord detected as A minor`() {
        // A3 C4 E4 + octaves for chroma energy spread
        val pcm = chord(listOf(220.0, 261.63, 329.63, 440.0), 15f)
        val r = analyze(pcm)
        assertEquals("tonic ${r.keyName}", 9, r.keyTonic)
        assertTrue("minor", r.keyMinor)
        assertTrue("confidence ${r.keyConfidence}", r.keyConfidence > 0f)
    }

    @Test fun `C major chord detected as C major`() {
        // C4 E4 G4
        val pcm = chord(listOf(261.63, 329.63, 392.0, 523.25), 15f)
        val r = analyze(pcm)
        assertEquals("tonic ${r.keyName}", 0, r.keyTonic)
        assertFalse("major", r.keyMinor)
    }

    @Test fun `louder sine measures louder than quieter`() {
        val loud = analyze(sine(440.0, 10f, 0.8f))
        val quiet = analyze(sine(440.0, 10f, 0.08f))
        assertTrue("LUFS ordering ${loud.lufsI} > ${quiet.lufsI}", loud.lufsI > quiet.lufsI + 10f)
        assertTrue("loudness range small for constant tone", loud.loudnessRange < 3f)
    }

    @Test fun `silence measures floor and no structure beats`() {
        val r = analyze(silence(8f))
        assertTrue("near floor: ${r.lufsI}", r.lufsI <= -60f)
        assertNull(r.bpm)
    }

    @Test fun `noise louder energy than silence`() {
        val n = analyze(noise(6f, 0.4f))
        val s = analyze(silence(6f))
        assertTrue(n.energyDb > s.energyDb + 20f)
    }

    @Test fun `structure finds silence intro and outro around loud body`() {
        val body = noise(20f, 0.5f)
        val pcm = silence(4f) + body + silence(4f)
        val r = analyze(pcm)
        assertTrue("segments present", r.structure.isNotEmpty())
        val first = r.structure.first()
        val last = r.structure.last()
        assertTrue("first segment silent/quiet: kind=${first.kind}", first.kind <= Segment.LOW)
        assertTrue("first starts near 0", first.startSec < 1f)
        assertTrue("last ends near end ${r.durationSec}", last.endSec > r.durationSec - 2f)
        assertEquals(Segment.LBL_SILENCE, first.label)
    }

    @Test fun `serialized size within 10KB budget`() {
        val r = analyze(clickTrain(120.0, 60f))
        val json = kotlinx.serialization.json.Json.encodeToString(TrackAnalysis.serializer(), r)
        assertTrue("size ${json.length}B", json.length <= 10 * 1024)
        assertEquals(TrackAnalysis.ALGO_VERSION, r.version)
    }

    // ---- cache ----

    @Test fun `cache roundtrip and never-reanalyze`() {
        val dir = createTempDir()
        val cache = FileAnalysisCache(dir)
        val a = analyze(sine(440.0, 3f, 0.5f))
        cache.put("t1", a, 3000)
        assertTrue(cache.has("t1"))
        assertEquals(a, cache.get("t1"))
        // survives reload from disk
        val cache2 = FileAnalysisCache(dir)
        assertEquals(a, cache2.get("t1"))
    }

    @Test fun `cache evicts least-recently-used over budget`() {
        val dir = createTempDir()
        val cache = FileAnalysisCache(dir, maxBytes = 5_000)
        val a = analyze(sine(440.0, 2f, 0.5f))
        cache.put("old", a, 3000)
        Thread.sleep(5)
        cache.put("newer", a, 3000) // touches ordering; forces eviction of "old"
        cache.get("newer")
        cache.put("newest", a, 3000)
        assertFalse("lru evicted", cache.has("old"))
        assertTrue(cache.has("newest"))
        assertTrue(cache.sizeBytes <= 6000)
    }

    // ---- orchestrator ----

    @Test fun `orchestrator skips already-analyzed and delivers results`() {
        val dir = createTempDir()
        val cache = FileAnalysisCache(dir)
        val pcm = clickTrain(120.0, 6f)
        val results = mutableMapOf<String, TrackAnalysis>()
        val done = java.util.concurrent.CountDownLatch(1)
        val orch = AnalysisOrchestrator(cache, sampleRate = SR, onResult = { id, a ->
            results[id] = a; cache.put(id, a, 1000); done.countDown()
        })
        orch.submit(AnalysisJob("x1", AnalysisPriority.BACKGROUND) { sink, _ ->
            var pos = 0
            while (pos < pcm.size) { val l = min(4096, pcm.size - pos); sink(pcm.copyOfRange(pos, pos + l)); pos += l }
            true
        })
        assertTrue(done.await(15, java.util.concurrent.TimeUnit.SECONDS))
        assertNotNull(results["x1"]?.bpm)
        // resubmission of an analyzed track must be dropped
        val before = results.size
        orch.submit(AnalysisJob("x1") { _, _ -> error("must never decode") })
        Thread.sleep(300)
        assertEquals(before, results.size)
        orch.shutdown()
    }

    @Test fun `playback priority preempts background order`() {
        val dir = createTempDir()
        val cache = FileAnalysisCache(dir)
        val order = java.util.concurrent.CopyOnWriteArrayList<String>()
        val latch = java.util.concurrent.CountDownLatch(3)
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val active = java.util.concurrent.atomic.AtomicInteger()
        val maximumActive = java.util.concurrent.atomic.AtomicInteger()
        val orch = AnalysisOrchestrator(cache, sampleRate = SR, onResult = { id, _ ->
            order += id; latch.countDown()
        })
        fun job(id: String, p: AnalysisPriority) = AnalysisJob(id, p) { sink, _ ->
            val concurrent = active.incrementAndGet()
            maximumActive.updateAndGet { maxOf(it, concurrent) }
            try {
                if (id == "bg1") { started.countDown(); check(release.await(10, java.util.concurrent.TimeUnit.SECONDS)) }
                sink(sine(440.0, 2f, 0.5f))
                true
            } finally { active.decrementAndGet() }
        }
        try {
            orch.submit(job("bg1", AnalysisPriority.BACKGROUND))
            assertTrue(started.await(10, java.util.concurrent.TimeUnit.SECONDS))
            orch.submit(job("bg2", AnalysisPriority.BACKGROUND))
            orch.submit(job("pb", AnalysisPriority.PLAYBACK))
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(10000) { while (orch.pendingCount < 2) kotlinx.coroutines.delay(10) }
            }
            release.countDown()
            assertTrue(latch.await(15, java.util.concurrent.TimeUnit.SECONDS))
            // Wave-4 preemption semantics: the in-flight bg1 is aborted for the playback-priority
            // job and REQUEUED behind the remaining background work — pb must never wait minutes
            // behind a scan decode, and the aborted work is never lost.
            assertEquals(listOf("pb", "bg2", "bg1"), order.toList())
            assertEquals("exactly one decoder owns the worker", 1, maximumActive.get())
        } finally { release.countDown(); orch.shutdown(); dir.deleteRecursively() }
    }

    @Test fun `cancellation prevents result`() {
        val dir = createTempDir()
        val cache = FileAnalysisCache(dir)
        val results = java.util.concurrent.CopyOnWriteArrayList<String>()
        val started = java.util.concurrent.CountDownLatch(1)
        val orch = AnalysisOrchestrator(cache, sampleRate = SR, onResult = { id, _ -> results += id })
        val pcm = noise(30f, 0.4f)
        orch.submit(AnalysisJob("cx") { sink, isCancelled ->
            var pos = 0
            started.countDown()
            while (pos < pcm.size) {
                if (isCancelled()) return@AnalysisJob false
                val l = min(4096, pcm.size - pos); sink(pcm.copyOfRange(pos, pos + l)); pos += l
                Thread.sleep(2)
            }
            true
        })
        started.await(5, java.util.concurrent.TimeUnit.SECONDS)
        orch.cancel("cx")
        Thread.sleep(1000)
        assertTrue("no result for cancelled: $results", results.isEmpty())
        orch.shutdown()
    }

    // ---- bench ----

    @Test fun `bench streaming analysis memory and cpu`() {
        // 3-minute mixed track: clicks + chords — realistic workload
        val seconds = 180f
        val pcm = FloatArray((seconds * SR).toInt())
        val clicks = clickTrain(128.0, seconds)
        val pad = chord(listOf(220.0, 277.18, 329.63), seconds, 0.2f)
        for (i in pcm.indices) pcm[i] = clicks[i] + pad[i]

        val runtime = Runtime.getRuntime()
        runtime.gc(); Thread.sleep(50); runtime.gc()
        val memBefore = runtime.totalMemory() - runtime.freeMemory()
        val t0 = System.nanoTime()

        // stream in 4096-sample blocks as a decoder would
        val a = StreamingAnalyzer(SR)
        var pos = 0
        while (pos < pcm.size) {
            val len = min(4096, pcm.size - pos)
            a.feed(pcm, pos, len)
            pos += len
        }
        val r = a.result()
        val wallMs = (System.nanoTime() - t0) / 1_000_000
        runtime.gc(); Thread.sleep(50)
        val memAfter = runtime.totalMemory() - runtime.freeMemory()
        val memDeltaMb = (memAfter - memBefore) / (1024.0 * 1024.0)
        val realtimeX = seconds * 1000.0 / wallMs

        println("BENCH: ${seconds}s track analyzed in ${wallMs}ms (${"%.1f".format(realtimeX)}x realtime), " +
            "heap delta ${"%.1f".format(memDeltaMb)}MB, bpm=${r.bpm}, key=${r.keyName}, segments=${r.structure.size}")
        println("BENCH-MEMORY-NOTE: analyzer state is O(duration) in onset/energy envelopes only — " +
            "floats per second of audio ≈ ${r.durationSec * SR / 1024.0 / (1024.0)}KF/s input NOT retained")

        assertTrue("faster than realtime: ${wallMs}ms for ${seconds}s", wallMs < (seconds * 1000).toLong())
        assertTrue("heap growth bounded (<150MB for 3min): $memDeltaMb", memDeltaMb < 150)
        assertNotNull(r.bpm)
        assertTrue(withinTempo(r.bpm!!.toDouble(), 128.0))
    }

    @Test fun `fft magnitudesInto matches allocating magnitudes`() {
        val n = 1024
        val re = FloatArray(n) { sin(it * 0.11).toFloat() }
        val im = FloatArray(n) { sin(it * 0.07).toFloat() }
        val reCopy = re.copyOf()
        val imCopy = im.copyOf()
        val expected = Fft.magnitudes(re, im)
        val actual = FloatArray(n / 2 + 1)
        Fft.magnitudesInto(reCopy, imCopy, actual)
        for (i in expected.indices) assertEquals(expected[i], actual[i], 1e-6f)
    }

    @Test fun `streaming analyzer never labels mid-song high energy as outro`() {
        val seconds = 90f
        val pcm = clickTrain(120.0, seconds)
        val a = StreamingAnalyzer(SR)
        var pos = 0
        while (pos < pcm.size) {
            val len = min(4096, pcm.size - pos)
            a.feed(pcm, pos, len)
            pos += len
        }
        val r = a.result()
        val earlyOutros = r.structure.filter {
            it.label == Segment.LBL_OUTRO && it.startSec < r.durationSec * 0.72f
        }
        assertTrue("mid-song segments must not be labelled OUTRO: $earlyOutros", earlyOutros.isEmpty())
    }

    private fun createTempDir(): File {
        val d = File(System.getProperty("java.io.tmpdir"), "kasane-test-${System.nanoTime()}")
        d.mkdirs()
        return d
    }
}
