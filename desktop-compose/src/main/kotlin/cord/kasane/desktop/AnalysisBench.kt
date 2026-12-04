package cord.kasane.desktop

import cord.kasane.desktop.analysis.DesktopAnalysis
import java.io.File

/**
 * Headless verification harness for the MI-1 desktop adapter (`--analyze-bench [seconds]`):
 * runs the real analysis pipeline over the data-dir's saved/cached files — no window, no
 * playback — and prints one status line per second: queue depth, the track being decoded,
 * JVM heap usage and process RSS. Exits 0 when the queue drains (or the time budget ends
 * with the queue empty), 1 on timeout with work left. Cache writes go to the real data-dir —
 * entries are genuine and shared with the app.
 */
fun runAnalyzeBench(budgetSec: Int): Int {
    val root = dataDir
    val analysis = DesktopAnalysis(root)

    // The same inputs the app's reactive scan uses: saved files plus completed cache files.
    val saved = File(root, "offline/saved").listFiles()?.filter { it.isFile } ?: emptyList()
    val cached = File(root, "offline/temp").listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: emptyList()
    val inputs = (saved + cached).mapNotNull { f ->
        // file names are ytm:<videoId>:<itag> — the cache key is the track id for analysis
        val parts = f.name.split(":")
        if (parts.size >= 3) (parts[1] to f) else null
    }.distinctBy { it.first }

    var alreadyCached = 0
    inputs.forEach { (id, file) ->
        if (analysis.cache.has(id)) alreadyCached++ else analysis.submit(id, file)
    }
    println("bench: inputs=${inputs.size} already-cached=$alreadyCached queued=${inputs.size - alreadyCached}")

    val runtime = Runtime.getRuntime()
    val deadline = System.currentTimeMillis() + budgetSec * 1000L
    var lastPending = -1
    var done = 0
    while (System.currentTimeMillis() < deadline) {
        val pending = analysis.pendingCount
        val running = analysis.runningTrackId
        val heapMb = (runtime.totalMemory() - runtime.freeMemory()) / 1048576
        val rss = runCatching {
            File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS") }
                ?.split(Regex("\\s+"))?.getOrNull(1)?.toLong()?.div(1024) ?: -1
        }.getOrDefault(-1)
        done = analysis.let { a -> inputs.count { a.cache.has(it.first) } }
        println("bench: analyzed=$done/${inputs.size} pending=$pending running=${running ?: "-"} paused=${analysis.paused} heap=${heapMb}MB rss=${rss}MB")
        if (pending == 0 && running == null) break
        if (pending != lastPending) lastPending = pending
        Thread.sleep(1000)
    }
    val entries = inputs.count { analysis.cache.has(it.first) }
    val cacheBytes = analysis.cache.sizeBytes
    println("bench: DONE entries=$entries cache-bytes=$cacheBytes per-track=${if (entries > 0) cacheBytes / entries else 0}B")
    analysis.close()
    return if (analysis.pendingCount == 0) 0 else 1
}
