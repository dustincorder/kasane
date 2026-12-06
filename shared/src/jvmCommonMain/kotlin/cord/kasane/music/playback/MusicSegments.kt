package cord.kasane.music.playback

import cord.kasane.music.io.readBounded
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Read-only, hash-prefix SponsorBlock music_offtopic lookup, persisted for offline playback. */
class MusicSegments(
    root: File,
    http: OkHttpClient,
    private val scope: CoroutineScope,
    private val allowed: () -> Boolean,
    private val baseUrl: String = "https://sponsor.ajay.app/",
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable private data class Entry(val at: Long, val duration: Double = 0.0, val segments: List<SkipInterval>)
    private val dir = File(root, "music-segments")
    private val json = Json { ignoreUnknownKeys = true }
    private val client = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
    private val permits = Semaphore(2)
    private val entries = ConcurrentHashMap<String, Entry>()
    private val loaded = ConcurrentHashMap.newKeySet<String>()
    private val attempted = ConcurrentHashMap<String, Long>()
    private val fetching = ConcurrentHashMap.newKeySet<String>()
    private val updates = MutableStateFlow(0L)
    val revision = updates.asStateFlow()

    fun intervals(id: String, duration: Double): List<SkipInterval> {
        val e = entries[id] ?: return emptyList()
        if (e.duration > 0 && duration > 0 && kotlin.math.abs(e.duration - duration) > maxOf(2.0, duration * 0.01)) return emptyList()
        return MusicTimeline.normalized(e.segments, duration)
    }

    fun request(id: String) {
        if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) return
        if (loaded.contains(id) && (!allowed() || entries[id]?.let { now() - it.at < 24 * 3600_000L } == true ||
            now() - (attempted[id] ?: Long.MIN_VALUE / 2) < 60_000)) return
        if (!fetching.add(id)) return
        scope.launch(Dispatchers.IO) {
            try { permits.withPermit {
                if (loaded.add(id)) runCatching { json.decodeFromString<Entry>(File(dir, "$id.json").readText()) }
                    .getOrNull()?.let { entries[id] = it; updates.update { n -> n + 1 } }
                val old = entries[id]
                if (!allowed() || (old != null && now() - old.at < 24 * 3600_000L)) return@withPermit
                if (now() - (attempted[id] ?: Long.MIN_VALUE / 2) < 60_000) return@withPermit
                attempted[id] = now()
                val hash = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
                val url = baseUrl.toHttpUrl().newBuilder().addPathSegments("api/skipSegments/${hash.take(4)}")
                    .addQueryParameter("categories", "[\"music_offtopic\"]").addQueryParameter("actionTypes", "[\"skip\"]").build()
                val entry = client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (response.code == 404) Entry(now(), segments = emptyList())
                    else {
                        if (!response.isSuccessful) return@withPermit
                        val body = response.body ?: return@withPermit
                        if (body.contentLength() > 512 * 1024) return@withPermit
                        val bytes = body.byteStream().use { it.readBounded(512 * 1024) }
                        if (bytes.size > 512 * 1024) return@withPermit
                        val rootJson = json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonArray
                        val found = rootJson.mapNotNull { it as? JsonObject }.firstOrNull { it["videoID"]?.jsonPrimitive?.contentOrNull == id }
                        val seg = found?.get("segments")?.jsonArray.orEmpty().mapNotNull {
                            val o = it.jsonObject
                            if (o["category"]?.jsonPrimitive?.contentOrNull != "music_offtopic" ||
                                o["actionType"]?.jsonPrimitive?.contentOrNull != "skip" ||
                                (o["votes"]?.jsonPrimitive?.intOrNull ?: 0) < 0) return@mapNotNull null
                            val s = o["segment"]?.jsonArray ?: return@mapNotNull null
                            if (s.size != 2) return@mapNotNull null
                            val a = s[0].jsonPrimitive.doubleOrNull ?: return@mapNotNull null
                            val b = s[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null
                            SkipInterval(a, b).takeIf { a.isFinite() && b.isFinite() && a >= 0 && b > a }
                        }
                        val duration = found?.get("segments")?.jsonArray?.firstOrNull()?.jsonObject?.get("videoDuration")?.jsonPrimitive?.doubleOrNull ?: 0.0
                        Entry(now(), duration, seg)
                    }
                }
                entries[id] = entry; updates.update { it + 1 }
                dir.mkdirs()
                val tmp = File(dir, "$id.tmp")
                tmp.writeText(json.encodeToString(Entry.serializer(), entry))
                check(tmp.renameTo(File(dir, "$id.json")))
            } } catch (e: CancellationException) { throw e } catch (_: Exception) {
                // Playback never depends on this service. Retry is permitted on a later request.
            } finally { fetching.remove(id) }
        }
    }
}
