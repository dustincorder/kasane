package cord.kasane.music

import cord.kasane.music.auth.AccountSession
import cord.kasane.music.provider.CatalogFailure
import cord.kasane.music.provider.CatalogFailureReason
import cord.kasane.music.provider.CatalogHttpRequest
import cord.kasane.music.provider.CatalogHttpResponse
import cord.kasane.music.provider.ClientProfile
import cord.kasane.music.provider.InnerTubeClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** One consistent client identity per session, and no hammering after YouTube refuses the credentials. */
class ClientIdentityTest {
    private val profile = ClientProfile(userAgent = "UA/1", platform = "TABLET", osName = "Android", osVersion = "14", region = "UA",
        timeZone = "Europe/Kyiv", utcOffsetMinutes = 120)
    private val account = AccountSession("SAPISID=abc; SID=def", 0, null, null, null, null)

    private fun client(seen: MutableList<CatalogHttpRequest>, status: Int = 200, body: String = "{}") =
        InnerTubeClient({ r -> seen += r; CatalogHttpResponse(status, body) }, nowSeconds = { 1 }, sha1Hex = { "0".repeat(40) }, profile = profile)

    @Test fun contextAndHeadersDescribeOneWebClientOnTheRealPlatform() = runBlocking<Unit> {
        val seen = mutableListOf<CatalogHttpRequest>()
        client(seen).request("browse", JsonObject(emptyMap()), account)
        val request = seen.single()
        val c = Json.parseToJsonElement(request.body).jsonObject["context"]!!.jsonObject["client"]!!.jsonObject
        assertEquals("WEB_REMIX", c["clientName"]!!.jsonPrimitive.content)
        assertEquals(ClientProfile.WEB_REMIX_VERSION, c["clientVersion"]!!.jsonPrimitive.content)
        assertEquals("UA", c["gl"]!!.jsonPrimitive.content)
        assertEquals("UA/1", c["userAgent"]!!.jsonPrimitive.content)
        assertEquals("TABLET", c["platform"]!!.jsonPrimitive.content)
        assertEquals("Android", c["osName"]!!.jsonPrimitive.content)
        assertEquals("UA/1", request.headers["User-Agent"])
        assertEquals(ClientProfile.WEB_REMIX_CLIENT_ID, request.headers["X-Youtube-Client-Name"])
        assertEquals(c["clientVersion"]!!.jsonPrimitive.content, request.headers["X-Youtube-Client-Version"])
        assertTrue(listOf("androidSdkVersion", "deviceModel", "deviceMake").none { it in c }, "no hardware identifiers")
    }

    @Test fun aRefusedSessionIsNotRetriedUntilTheCookiesChange() = runBlocking<Unit> {
        val seen = mutableListOf<CatalogHttpRequest>()
        val api = client(seen, status = 401)
        assertFailsWith<CatalogFailure> { api.request("browse", JsonObject(emptyMap()), account) }
        repeat(5) { assertEquals(CatalogFailureReason.SESSION_EXPIRED, assertFailsWith<CatalogFailure> { api.request("browse", JsonObject(emptyMap()), account) }.reason) }
        assertEquals(1, seen.size, "after the first 401 nothing more is sent with those credentials")
        val fresh = AccountSession("SAPISID=new; SID=new", 0, null, null, null, null)
        assertFailsWith<CatalogFailure> { api.request("browse", JsonObject(emptyMap()), fresh) }
        assertEquals(2, seen.size, "a new sign-in is allowed to try again")
    }

    @Test fun aFeedServedSignedOutCountsAsARefusal() = runBlocking<Unit> {
        val seen = mutableListOf<CatalogHttpRequest>()
        val body = """{"responseContext":{"serviceTrackingParams":[{"service":"GFEEDBACK","params":[{"key":"logged_in","value":"0"}]}]}}"""
        val api = client(seen, body = body)
        assertFailsWith<CatalogFailure> { api.request("browse", JsonObject(emptyMap()), account) }
        assertFailsWith<CatalogFailure> { api.request("browse", JsonObject(emptyMap()), account) }
        assertEquals(1, seen.size)
    }

    @Test fun guestRequestsAreNeverBlockedByARefusedAccount() = runBlocking<Unit> {
        val seen = mutableListOf<CatalogHttpRequest>()
        val api = client(seen, status = 401)
        assertFailsWith<CatalogFailure> { api.request("browse", JsonObject(emptyMap()), account) }
        runCatching { api.request("browse", JsonObject(emptyMap()), null) }
        assertEquals(2, seen.size)
    }
}
