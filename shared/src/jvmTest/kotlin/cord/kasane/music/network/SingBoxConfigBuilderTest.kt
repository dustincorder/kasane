package cord.kasane.music.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SingBoxConfigBuilderTest {

    @Test fun parsesVlessRealityAndHidesSecretsInSummary() {
        val uuid = "11111111-2222-3333-4444-555555555555"
        val pubKey = "my_secret_public_key_value"
        val shortId = "abcd1234"
        val uri = "vless://$uuid@edge.example.com:443?encryption=none&flow=xtls-rprx-vision&security=reality&sni=www.google.com&fp=chrome&pbk=$pubKey&sid=$shortId&type=tcp#EdgeNode"
        val res = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig(uri, localPort = 20808, scope = ProxyScope.ALL)
        )
        assertFalse(uuid in res.outboundSummary)
        assertFalse(pubKey in res.outboundSummary)
        assertFalse(shortId in res.outboundSummary)
        assertTrue("VLESS" in res.outboundSummary)
        assertTrue("edge.example.com:443" in res.outboundSummary)

        val root = Json.parseToJsonElement(res.configJson).jsonObject
        val inbounds = root["inbounds"]!!.jsonArray
        assertEquals("mixed", inbounds[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("127.0.0.1", inbounds[0].jsonObject["listen"]!!.jsonPrimitive.content)
        assertNull(inbounds[0].jsonObject["sniff"], "deprecated inbound sniff must not be emitted")

        val outbounds = root["outbounds"]!!.jsonArray
        assertEquals(2, outbounds.size)
        val proxy = outbounds[0].jsonObject
        assertEquals("vless", proxy["type"]!!.jsonPrimitive.content)
        assertEquals(uuid, proxy["uuid"]!!.jsonPrimitive.content)
        assertEquals("xtls-rprx-vision", proxy["flow"]!!.jsonPrimitive.content)
        val reality = proxy["tls"]!!.jsonObject["reality"]!!.jsonObject
        assertEquals(pubKey, reality["public_key"]!!.jsonPrimitive.content)
        assertEquals(shortId, reality["short_id"]!!.jsonPrimitive.content)

        val rules = root["route"]!!.jsonObject["rules"]!!.jsonArray
        assertEquals("sniff", rules[0].jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals("true", rules[1].jsonObject["ip_is_private"]!!.jsonPrimitive.content)
    }

    @Test fun parsesVlessWsAndGrpc() {
        val ws = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig(
                "vless://aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee@ws.example.com:443?security=tls&sni=ws.example.com&type=ws&host=cdn.example.com&path=%2Fws%3Fed%3D2048"
            )
        )
        val wsOut = Json.parseToJsonElement(ws.configJson).jsonObject["outbounds"]!!.jsonArray[0].jsonObject
        val wsTr = wsOut["transport"]!!.jsonObject
        assertEquals("ws", wsTr["type"]!!.jsonPrimitive.content)
        assertEquals("/ws?ed=2048", wsTr["path"]!!.jsonPrimitive.content)
        assertEquals("cdn.example.com", wsTr["headers"]!!.jsonObject["Host"]!!.jsonPrimitive.content)

        val grpc = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig(
                "vless://aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee@grpc.example.com:443?security=tls&type=grpc&serviceName=tunService"
            )
        )
        val grpcOut = Json.parseToJsonElement(grpc.configJson).jsonObject["outbounds"]!!.jsonArray[0].jsonObject
        assertEquals("grpc", grpcOut["transport"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("tunService", grpcOut["transport"]!!.jsonObject["service_name"]!!.jsonPrimitive.content)
    }

    @Test fun parsesHysteria2TuicTrojanAnyTlsSsAndVmess() {
        val hy2 = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig(
                "hy2://s3cr3t@hy.example.com:443?sni=hy.example.com&obfs=salamander&obfs-password=obfpass&alpn=h3"
            )
        )
        val hy2Out = Json.parseToJsonElement(hy2.configJson).jsonObject["outbounds"]!!.jsonArray[0].jsonObject
        assertEquals("hysteria2", hy2Out["type"]!!.jsonPrimitive.content)
        assertEquals("salamander", hy2Out["obfs"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("obfpass", hy2Out["obfs"]!!.jsonObject["password"]!!.jsonPrimitive.content)

        val tuic = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig(
                "tuic://11111111-2222-3333-4444-555555555555:tuicpass@tuic.example.com:8443?congestion_control=bbr&udp_relay_mode=native&alpn=h3"
            )
        )
        val tuicOut = Json.parseToJsonElement(tuic.configJson).jsonObject["outbounds"]!!.jsonArray[0].jsonObject
        assertEquals("tuic", tuicOut["type"]!!.jsonPrimitive.content)
        assertEquals("bbr", tuicOut["congestion_control"]!!.jsonPrimitive.content)
        assertEquals("native", tuicOut["udp_relay_mode"]!!.jsonPrimitive.content)

        val trojan = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig("trojan://trpass@tr.example.com:443?sni=tr.example.com")
        )
        assertEquals("trojan", Json.parseToJsonElement(trojan.configJson).jsonObject["outbounds"]!!.jsonArray[0].jsonObject["type"]!!.jsonPrimitive.content)

        val anytls = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig("anytls://anypass@any.example.com:443?sni=any.example.com&fp=chrome")
        )
        assertEquals("anytls", Json.parseToJsonElement(anytls.configJson).jsonObject["outbounds"]!!.jsonArray[0].jsonObject["type"]!!.jsonPrimitive.content)

        val sip002Creds = Base64.getUrlEncoder().withoutPadding().encodeToString("aes-256-gcm:sspass".toByteArray())
        val ss1 = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig("ss://$sip002Creds@ss.example.com:8388#SS")
        )
        val ss1Out = Json.parseToJsonElement(ss1.configJson).jsonObject["outbounds"]!!.jsonArray[0].jsonObject
        assertEquals("shadowsocks", ss1Out["type"]!!.jsonPrimitive.content)
        assertEquals("aes-256-gcm", ss1Out["method"]!!.jsonPrimitive.content)
        assertEquals("sspass", ss1Out["password"]!!.jsonPrimitive.content)

        val legacyPayload = Base64.getEncoder().encodeToString("chacha20-ietf-poly1305:legpass@ss2.example.com:9000".toByteArray())
        val ss2 = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig("ss://$legacyPayload")
        )
        assertEquals("ss2.example.com", Json.parseToJsonElement(ss2.configJson).jsonObject["outbounds"]!!.jsonArray[0].jsonObject["server"]!!.jsonPrimitive.content)

        val vmessJson = """{"v":"2","ps":"V","add":"vm.example.com","port":"443","id":"11111111-2222-3333-4444-555555555555","aid":"0","net":"ws","host":"vm.example.com","path":"/vm","tls":"tls"}"""
        val vmessB64 = Base64.getEncoder().encodeToString(vmessJson.toByteArray())
        val vmess = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig("vmess://$vmessB64")
        )
        assertEquals("vmess", Json.parseToJsonElement(vmess.configJson).jsonObject["outbounds"]!!.jsonArray[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun handlesRawFullConfigAndSingleOutboundAndRoutingScopes() {
        val fullJsonNoInbound = """{"outbounds":[{"type":"socks","tag":"proxy","server":"10.0.0.2","server_port":1080}]}"""
        val resFull = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig(fullJsonNoInbound, localPort = 21234)
        )
        assertEquals(21234, resFull.localPort)
        val parsedFull = Json.parseToJsonElement(resFull.configJson).jsonObject
        assertEquals(21234, parsedFull["inbounds"]!!.jsonArray[0].jsonObject["listen_port"]!!.jsonPrimitive.content.toInt())

        val fullJsonWithInbound = """{"inbounds":[{"type":"socks","tag":"in","listen":"127.0.0.1","listen_port":19090}],"outbounds":[{"type":"direct","tag":"direct"}]}"""
        val resWithIn = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig(fullJsonWithInbound, localPort = 20808)
        )
        assertEquals(19090, resWithIn.localPort)

        val singleOutbound = """{"type":"wireguard","server":"wg.example.com","server_port":51820}"""
        val resSingle = assertIs<SingBoxBuildResult.Success>(
            SingBoxConfigBuilder.buildConfig(
                singleOutbound,
                scope = ProxyScope.YOUTUBE_ONLY,
                bypassHosts = "lrclib.net, github.com",
            )
        )
        val route = Json.parseToJsonElement(resSingle.configJson).jsonObject["route"]!!.jsonObject
        assertEquals("direct", route["final"]!!.jsonPrimitive.content)
        val rules = route["rules"]!!.jsonArray
        assertTrue(rules.any { it.jsonObject["domain_suffix"]?.jsonArray?.any { d -> d.jsonPrimitive.content == "youtube.com" } == true })
        assertTrue(rules.any { it.jsonObject["domain_suffix"]?.jsonArray?.any { d -> d.jsonPrimitive.content == "lrclib.net" } == true })
    }

    @Test fun redactsSensitiveUrisUuidsAndJsonFields() {
        val raw = """failed to dial vless://11111111-2222-3333-4444-555555555555@host:443?pbk=secret {"password":"top-secret","public_key":"pk123"}"""
        val redacted = SingBoxConfigBuilder.redactSingBoxOutput(raw)
        assertFalse("11111111-2222-3333-4444-555555555555" in redacted)
        assertFalse("top-secret" in redacted)
        assertFalse("pk123" in redacted)
        assertTrue("vless://<redacted>" in redacted)
    }
}
