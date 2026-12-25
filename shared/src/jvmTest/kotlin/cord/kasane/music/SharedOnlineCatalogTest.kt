package cord.kasane.music

import cord.kasane.music.auth.AccountSession
import cord.kasane.music.provider.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import kotlin.test.*

class SharedOnlineCatalogTest {
    private val account = AccountSession("SAPISID=fixture-secret", channelId = "UCfixture")
    private fun catalog(server: MockWebServer, session: AccountSession? = account) = SharedOnlineCatalog(
        InnerTubeClient(OkHttpCatalogTransport(OkHttpClient()), { 12345 }, JvmCatalogCrypto::sha1Hex, server.url("/").toString(), true), { session })
    @Test fun libraryReadDoesNotCreateOrModifyAnythingAndKeepsAccountContext() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"contents":{"sectionListRenderer":{"contents":[]}}}"""))
            catalog(server).collection(AccountCollection.ALBUMS)
            assertEquals(1, server.requestCount)
            val request = server.takeRequest()
            assertTrue(request.path.orEmpty().contains("browse"))
            assertEquals(account.cookie, request.getHeader("Cookie"))
            assertEquals(AccountCollection.ALBUMS.browseId, Json.parseToJsonElement(request.body.readUtf8()).jsonObject["browseId"]!!.jsonPrimitive.content)
        }
    }
    @Test fun guestCannotFetchPersonalCollections() = runBlocking<Unit> {
        MockWebServer().use { server ->
            try { catalog(server, null).collection(AccountCollection.PLAYLISTS); fail("Guest must not read account collections") }
            catch (error: CatalogFailure) { assertEquals(CatalogFailureReason.SESSION_EXPIRED, error.reason) }
            assertEquals(0, server.requestCount)
        }
    }
    @Test fun signedRadioUsesSelectedAccountAndContinuation() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"continuations":[{"nextRadioContinuationData":{"continuation":"page-2"}}]}"""))
            server.enqueue(MockResponse().setBody("{}"))
            val api = catalog(server)
            assertEquals("page-2", api.radioPage("fixture0001").continuation)
            api.radioPage("fixture0001", "page-2")
            val first = server.takeRequest(); val second = server.takeRequest()
            assertEquals(account.cookie, first.getHeader("Cookie"))
            assertEquals(account.cookie, second.getHeader("Cookie"))
            assertEquals("RDAMVMfixture0001", Json.parseToJsonElement(first.body.readUtf8()).jsonObject["playlistId"]!!.jsonPrimitive.content)
            assertEquals("page-2", Json.parseToJsonElement(second.body.readUtf8()).jsonObject["continuation"]!!.jsonPrimitive.content)
        }
    }
    @Test fun blankRatingAcknowledgementRequiresMatchingServerStateWithoutRepeatingWrite() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{}"))
            server.enqueue(MockResponse().setBody("""{"likeButtonRenderer":{"target":{"videoId":"fixture0001"},"likeStatus":"LIKE"}}"""))
            catalog(server).setLikedFor(account, "fixture0001", true)
            assertEquals(2, server.requestCount)
            assertTrue(server.takeRequest().path.orEmpty().contains("like/like"))
            assertTrue(server.takeRequest().path.orEmpty().contains("next"))
        }
    }
    @Test fun unknownRatingAfterBlankAcknowledgementIsNotReportedAsSuccess() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{}")); server.enqueue(MockResponse().setBody("{}"))
            try { catalog(server).setLikedFor(account, "fixture0001", true); fail("Unknown is not a confirmed rating") }
            catch (error: CatalogFailure) { assertEquals(CatalogFailureReason.RATING_UNCONFIRMED, error.reason) }
            assertEquals(2, server.requestCount)
        }
    }
    @Test fun explicitRatingReceiptDoesNotFetchTheWholeLikedSongsList() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"status":"STATUS_SUCCEEDED"}"""))
            catalog(server).setDislikedFor(account, "fixture0001", true)
            assertEquals(1, server.requestCount)
            assertTrue(server.takeRequest().path.orEmpty().contains("like/dislike"))
        }
    }
    @Test fun toastAndEntityReceiptsConfirmRatingWithoutCallingNext() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"actions":[{"addToToastAction":{"item":{"notificationTextRenderer":{"successResponseText":{"runs":[{"text":"Added to liked songs"}]}}}}}]}"""
            ))
            server.enqueue(MockResponse().setBody(
                """{"frameworkUpdates":{"entityBatchUpdate":{"mutations":[{"payload":{"likeStatusEntity":{"key":"k1","likeStatus":"DISLIKE"}}}]}}}"""
            ))
            val api = catalog(server)
            api.setLikedFor(account, "fixture0001", true)
            api.setDislikedFor(account, "fixture0001", true)
            assertEquals(2, server.requestCount)
            assertTrue(server.takeRequest().path.orEmpty().contains("like/like"))
            assertTrue(server.takeRequest().path.orEmpty().contains("like/dislike"))
        }
    }
    @Test fun staleStateAfterBlankAcknowledgementRetriesReadOnceAndSucceeds() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{}"))
            server.enqueue(MockResponse().setBody("""{"likeButtonRenderer":{"target":{"videoId":"fixture0001"},"likeStatus":"INDIFFERENT"}}"""))
            server.enqueue(MockResponse().setBody("""{"likeButtonRenderer":{"target":{"videoId":"fixture0001"},"likeStatus":"LIKE"}}"""))
            catalog(server).setLikedFor(account, "fixture0001", true)
            assertEquals(3, server.requestCount)
            assertTrue(server.takeRequest().path.orEmpty().contains("like/like"))
            assertTrue(server.takeRequest().path.orEmpty().contains("next"))
            assertTrue(server.takeRequest().path.orEmpty().contains("next"))
        }
    }
    @Test fun cloudLikesReportsErrorAndSurfacesSessionExpiredMessage() = runBlocking<Unit> {
        var recorded: Pair<String, Throwable>? = null
        val likes = CloudLikes(
            read = { CloudLikeState.NEUTRAL },
            write = { _, _ -> throw CatalogFailure(CatalogFailureReason.SESSION_EXPIRED, 401) },
            dispatcher = Dispatchers.Default,
            onError = { id, err -> recorded = id to err },
        )
        try {
            val emitted = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5000) { likes.errors.first() } }
            likes.toggle("fixture0001")
            withTimeout(5000) { likes.pending.first { "fixture0001" !in it } }
            assertEquals(CatalogFailureReason.SESSION_EXPIRED.safeMessage, emitted.await())
            assertEquals("fixture0001", recorded?.first)
            assertTrue(recorded?.second is CatalogFailure)
        } finally {
            likes.close()
        }
    }
    @Test fun cloudLikesReplacesLikeAndDislikeMutuallyAndCallsOnDislikedOnlyWhenDisliking() = runBlocking<Unit> {
        val dislikedEvents = mutableListOf<String>()
        val likes = CloudLikes(
            read = { CloudLikeState.NEUTRAL },
            write = { _, _ -> },
            writeDislike = { _, _ -> },
            dispatcher = Dispatchers.Default,
            onDisliked = { id -> dislikedEvents += id },
        )
        try {
            likes.toggle("fixture0001")
            withTimeout(5000) { likes.pending.first { "fixture0001" !in it } }
            assertEquals(CloudLikeState.LIKED, likes.states.value["fixture0001"])
            assertTrue(dislikedEvents.isEmpty())

            likes.toggleDislike("fixture0001")
            withTimeout(5000) { likes.pending.first { "fixture0001" !in it } }
            assertEquals(CloudLikeState.DISLIKED, likes.states.value["fixture0001"])
            assertEquals(listOf("fixture0001"), dislikedEvents)

            // Removing dislike should NOT trigger onDisliked again.
            likes.toggleDislike("fixture0001")
            withTimeout(5000) { likes.pending.first { "fixture0001" !in it } }
            assertEquals(CloudLikeState.NEUTRAL, likes.states.value["fixture0001"])
            assertEquals(listOf("fixture0001"), dislikedEvents)

            // Switching from DISLIKED directly to LIKED replaces dislike cleanly.
            likes.toggleDislike("fixture0001")
            withTimeout(5000) { likes.pending.first { "fixture0001" !in it } }
            assertEquals(CloudLikeState.DISLIKED, likes.states.value["fixture0001"])
            likes.toggle("fixture0001")
            withTimeout(5000) { likes.pending.first { "fixture0001" !in it } }
            assertEquals(CloudLikeState.LIKED, likes.states.value["fixture0001"])
            assertEquals(listOf("fixture0001", "fixture0001"), dislikedEvents)
        } finally {
            likes.close()
        }
    }
    @Test fun homeContinuationSendsTokenWithAccountContextAndParsesNextShelves() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"continuationContents":{"sectionListContinuation":{"contents":[{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Forgotten favorites"}]}}},"contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Track A"}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"vid00000001"}}}}]}}],"continuations":[{"nextContinuationData":{"continuation":"home-token-3"}}]}}}"""
            ))
            val page = catalog(server).homeContinuation(account, "home-token-2")
            assertEquals(1, page.shelves.size)
            assertEquals("Forgotten favorites", page.shelves.single().title)
            assertEquals("home-token-3", page.continuation)
            val req = server.takeRequest()
            assertTrue(req.path.orEmpty().contains("browse"))
            assertEquals("home-token-2", req.requestUrl?.queryParameter("continuation"))
            assertEquals("home-token-2", req.requestUrl?.queryParameter("ctoken"))
            assertEquals(account.cookie, req.getHeader("Cookie"))
            val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
            assertNull(body["browseId"])
            assertNull(body["continuation"])
        }
    }
}
