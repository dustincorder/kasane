package cord.kasane.music.playback

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import kotlin.test.*

class MusicSegmentsTest {
    @Test fun `hash lookup cached for offline and never applies to wrong duration`() = runBlocking {
        val root = kotlin.io.path.createTempDirectory().toFile()
        val server = MockWebServer()
        val id = "abcdefghijk"
        server.enqueue(MockResponse().setBody("""[{"videoID":"$id","segments":[{"category":"music_offtopic","actionType":"skip","votes":2,"videoDuration":100,"segment":[0,12]},{"category":"sponsor","actionType":"skip","segment":[30,40]}]}]"""))
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = MusicSegments(root, OkHttpClient(), scope, { true }, server.url("/").toString())
            repo.request(id)
            withTimeout(5000) { while (repo.intervals(id,100.0).isEmpty()) delay(10) }
            val request = assertNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
            assertFalse(request.path!!.contains(id))
            assertTrue(request.path!!.contains("music_offtopic"))
            assertEquals(listOf(SkipInterval(0.0,12.0)), repo.intervals(id,100.0))
            assertTrue(repo.intervals(id,120.0).isEmpty())
            withTimeout(5000) { while (!java.io.File(root,"music-segments/$id.json").exists()) delay(10) }
            val offline = MusicSegments(root, OkHttpClient(), scope, { false }, server.url("/").toString())
            offline.request(id)
            withTimeout(5000) { while (offline.intervals(id,100.0).isEmpty()) delay(10) }
            assertEquals(1, server.requestCount)
            repo.request("../invalid")
            assertEquals(1, server.requestCount)
        } finally { scope.cancel(); server.shutdown(); root.deleteRecursively() }
    }
}
