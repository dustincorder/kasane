package cord.kasane.desktop.audio

import com.sun.net.httpserver.HttpServer
import cord.kasane.music.provider.GuestPlayerResolver
import cord.kasane.music.provider.ResolvedAudioStream
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The proxy's HTTP contract against a local stand-in for googlevideo — no YouTube, real sockets.
 * Covers the bounded `&range=` reads YouTube requires, the signed-URL refresh on 403/410 and the
 * cut-off marker the player turns into an end-of-stream message.
 */
class StreamProxyTest {
    private val videoId = "abcdefghij1"

    private fun bytes(size: Int) = ByteArray(size) { (it * 31 % 251).toByte() }

    /** A CDN that serves `?range=START-END` chunks, refusing every offset at or past [refuseFrom]. */
    private class AudioServer(val bytes: ByteArray, val refuseFrom: Long = Long.MAX_VALUE,
        val queryOnly: Boolean = false) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { it.start() }
        val url = "http://127.0.0.1:${server.address.port}/audio"
        val requests = AtomicInteger()
        init {
            server.createContext("/audio") { ex ->
                requests.incrementAndGet()
                val spec = ex.requestURI.rawQuery?.split('&')
                    ?.firstOrNull { it.startsWith("range=") }?.removePrefix("range=")
                val (from, to) = spec?.split('-')?.let { it[0].toLong() to it[1].toLong() } ?: (0L to bytes.size - 1L)
                if (from >= refuseFrom) {
                    ex.sendResponseHeaders(403, -1); ex.close(); return@createContext
                }
                val slice = bytes.copyOfRange(from.toInt(), (to + 1).toInt().coerceAtMost(bytes.size))
                if (!queryOnly) ex.responseHeaders.add("Content-Range", "bytes $from-${from + slice.size - 1}/${bytes.size}")
                ex.sendResponseHeaders(200, if (queryOnly) 0L else slice.size.toLong())
                ex.responseBody.write(slice)
                ex.close()
            }
        }
        override fun close() = server.stop(0)
    }

    private inner class Rig : AutoCloseable {
        val http = OkHttpClient()
        val proxy = StreamProxy(http, GuestPlayerResolver(http))
        override fun close() = proxy.close()

        fun get(url: String, range: String? = null) = http.newCall(
            Request.Builder().url(url).apply { range?.let { header("Range", it) } }.build()).execute()

        fun stream(url: String, contentLength: Long) =
            ResolvedAudioStream(url, 140, "audio/mp4", System.currentTimeMillis() + 3_600_000, contentLength)
    }

    private fun rejectChunk(code: Int, range: String?, size: Int) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = AtomicInteger()
        server.createContext("/audio") { exchange ->
            exchange.use {
                // Bound the fixture even when the broken proxy retries an empty body forever.
                if (requests.incrementAndGet() > 1) {
                    it.sendResponseHeaders(500, -1)
                } else {
                    if (range != null) it.responseHeaders.add("Content-Range", range)
                    it.sendResponseHeaders(code, size.toLong())
                    it.responseBody.write(bytes(size))
                }
            }
        }
        server.start()
        try {
            Rig().use { rig ->
                val cached = AtomicInteger()
                rig.proxy.streamSink = { _, _, _, _, _, _, _, n -> cached.addAndGet(n) }
                val stream = rig.stream("http://127.0.0.1:${server.address.port}/audio", 800)
                val url = rig.proxy.register(videoId, stream)
                rig.get(url, "bytes=100-199").use { r ->
                    kotlin.test.assertFailsWith<java.io.IOException> { r.body!!.byteStream().read() }
                }
                assertEquals(0, cached.get())
                assertEquals(1, requests.get())
            }
        } finally { server.stop(0) }
    }

    @Test fun wrongOffsetNeverReachesPlayerOrCache() = rejectChunk(206, "bytes 0-99/800", 100)
    @Test fun ignoredRangeNeverReachesPlayerOrCache() = rejectChunk(200, null, 800)
    @Test fun emptyChunkDoesNotRetry() = rejectChunk(200, null, 0)
    @Test fun partialResponseRequiresRange() = rejectChunk(206, null, 100)
    @Test fun wrongTotalIsRejected() = rejectChunk(200, "bytes 100-199/900", 100)
    @Test fun truncatedChunkIsRejected() = rejectChunk(206, "bytes 100-199/800", 50)

    @Test fun `get without range returns the whole stream`() = Rig().use { rig ->
        AudioServer(bytes(800)).use { cdn ->
            val url = rig.proxy.register(videoId, rig.stream(cdn.url, 800))
            rig.get(url).use { r ->
                assertEquals(200, r.code)
                assertEquals("800", r.header("Content-Length"))
                assertEquals("bytes", r.header("Accept-Ranges"))
                assertTrue(r.body!!.bytes().contentEquals(bytes(800)))
            }
        }
    }

    @Test fun `range request returns the requested slice`() = Rig().use { rig ->
        val data = bytes(800)
        AudioServer(data).use { cdn ->
            val url = rig.proxy.register(videoId, rig.stream(cdn.url, 800))
            rig.get(url, "bytes=100-199").use { r ->
                assertEquals(206, r.code)
                assertEquals("bytes 100-199/800", r.header("Content-Range"))
                assertTrue(r.body!!.bytes().contentEquals(data.copyOfRange(100, 200)))
            }
        }
    }

    @Test fun exactChunkedQuerySliceWithoutRangeHeaderIsPlayable() = Rig().use { rig ->
        val data = bytes(800)
        AudioServer(data, queryOnly = true).use { cdn ->
            val url = rig.proxy.register(videoId, rig.stream(cdn.url, 800))
            rig.get(url, "bytes=100-199").use { response ->
                assertTrue(response.body!!.bytes().contentEquals(data.copyOfRange(100, 200)))
            }
        }
    }

    @Test fun `suffix range returns the tail`() = Rig().use { rig ->
        val data = bytes(800)
        AudioServer(data).use { cdn ->
            val url = rig.proxy.register(videoId, rig.stream(cdn.url, 800))
            rig.get(url, "bytes=-20").use { r ->
                assertEquals(206, r.code)
                assertTrue(r.body!!.bytes().contentEquals(data.copyOfRange(780, 800)))
            }
        }
    }

    @Test fun `range beyond the stream is rejected`() = Rig().use { rig ->
        AudioServer(bytes(800)).use { cdn ->
            val url = rig.proxy.register(videoId, rig.stream(cdn.url, 800))
            rig.get(url, "bytes=900-").use { r -> assertEquals(416, r.code) }
        }
    }

    @Test fun `stream length is probed when the resolver did not report it`() = Rig().use { rig ->
        val data = bytes(800)
        AudioServer(data).use { cdn ->
            val url = rig.proxy.register(videoId, rig.stream(cdn.url, -1))
            rig.get(url).use { r ->
                assertEquals(200, r.code)
                assertEquals("800", r.header("Content-Length"))
                assertTrue(r.body!!.bytes().contentEquals(data))
            }
        }
    }

    @Test fun `a refused chunk refreshes the signed url and continues`() = Rig().use { rig ->
        val data = bytes(1_100_000)
        AudioServer(data, refuseFrom = 600_000).use { bad ->
            AudioServer(data).use { good ->
                val refreshes = AtomicInteger()
                val url = rig.proxy.register(videoId, rig.stream(bad.url, data.size.toLong())) {
                    refreshes.incrementAndGet(); rig.stream(good.url, data.size.toLong())
                }
                rig.get(url).use { r ->
                    assertEquals(200, r.code)
                    assertTrue(r.body!!.bytes().contentEquals(data))
                }
                assertEquals(1, refreshes.get())
            }
        }
    }

    @Test fun `repeated refusal marks the stream as cut off, once`() = Rig().use { rig ->
        AudioServer(bytes(800), refuseFrom = 0).use { bad ->
            val url = rig.proxy.register(videoId, rig.stream(bad.url, 800)) { rig.stream(bad.url, 800) }
            rig.get(url).use { r ->
                assertEquals(200, r.code)
                // The headers promise the full length but the CDN never serves a byte.
                runCatching { r.body!!.bytes() }
            }
            assertTrue(rig.proxy.consumeCutOff(videoId))
            assertFalse(rig.proxy.consumeCutOff(videoId))
        }
    }

    @Test fun `streamed bytes are mirrored into the cache sink in order`() = Rig().use { rig ->
        val data = bytes(800)
        AudioServer(data).use { cdn ->
            val chunks = mutableListOf<Pair<Long, ByteArray>>()
            rig.proxy.streamSink = { _, _, _, _, position, bytes, offset, count ->
                chunks += position to bytes.copyOfRange(offset, offset + count)
            }
            val url = rig.proxy.register(videoId, rig.stream(cdn.url, 800))
            rig.get(url).use { r -> r.body!!.bytes() }
            // The proxy thread mirrors bytes after writing them; the client may finish first.
            val deadline = System.currentTimeMillis() + 5_000
            while (chunks.sumOf { it.second.size } < data.size && System.currentTimeMillis() < deadline) Thread.sleep(10)
            var position = 0L
            val received = chunks.fold(ByteArray(0)) { acc, (pos, chunk) ->
                assertEquals(position, pos); position += chunk.size; acc + chunk
            }
            assertTrue(received.contentEquals(data))
        }
    }

    @Test fun `active stream token is not evicted when many other tracks are registered`() = Rig().use { rig ->
        val data = bytes(800)
        AudioServer(data).use { cdn ->
            val activeUrl = rig.proxy.register(videoId, rig.stream(cdn.url, 800))
            rig.get(activeUrl, "bytes=0-99").use { r ->
                assertEquals(206, r.code)
                assertTrue(r.body!!.bytes().contentEquals(data.copyOfRange(0, 100)))
            }
            repeat(20) { i ->
                rig.proxy.register("othertrack${i.toString().padStart(2, '0')}", rig.stream(cdn.url, 800))
            }
            rig.get(activeUrl, "bytes=100-199").use { r ->
                assertEquals(206, r.code)
                assertTrue(r.body!!.bytes().contentEquals(data.copyOfRange(100, 200)))
            }
        }
    }

    @Test fun `transient upstream disconnect retries once and finishes the stream`() = Rig().use { rig ->
        val data = bytes(800)
        val attempts = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { it.start() }
        try {
            server.createContext("/audio") { ex ->
                if (attempts.incrementAndGet() == 1) {
                    ex.close()
                    return@createContext
                }
                val spec = ex.requestURI.rawQuery?.split('&')
                    ?.firstOrNull { it.startsWith("range=") }?.removePrefix("range=")
                val (from, to) = spec?.split('-')?.let { it[0].toLong() to it[1].toLong() } ?: (0L to data.size - 1L)
                val slice = data.copyOfRange(from.toInt(), (to + 1).toInt().coerceAtMost(data.size))
                ex.responseHeaders.add("Content-Range", "bytes $from-${from + slice.size - 1}/${data.size}")
                ex.sendResponseHeaders(200, slice.size.toLong())
                ex.responseBody.write(slice)
                ex.close()
            }
            val url = rig.proxy.register(videoId, rig.stream("http://127.0.0.1:${server.address.port}/audio", data.size.toLong()))
            rig.get(url).use { r ->
                assertEquals(200, r.code)
                assertTrue(r.body!!.bytes().contentEquals(data))
            }
            assertEquals(2, attempts.get())
        } finally {
            server.stop(0)
        }
    }
}
