package cord.kasane.desktop

import cord.kasane.music.auth.AccountState
import kotlinx.coroutines.flow.first
import okhttp3.MediaType.Companion.toMediaType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * `--probe-account [pages]`: read-only structural dump of the signed-in account's Home and History feeds
 * (shelf renderer types, titles, item renderer types, endpoint kinds, playlist-id prefixes, continuation
 * presence). Prints no cookies, tokens or ids beyond the playlist-id prefix; performs only browse reads.
 */
fun runAccountProbe(args: List<String>): Int = runBlocking {
    val pages = args.firstOrNull()?.toIntOrNull() ?: 3
    val version = args.getOrNull(1) ?: "1.20240101.01.00"
    DesktopApp(audioOutput = "null", autoStartConnect = false).use { app ->
        val state = runCatching { withTimeout(20_000) { app.account.state.first { it is AccountState.SignedIn || it is AccountState.Expired } } }.getOrNull()
        println("probe: account=${state?.let { it::class.simpleName }}")
        if (state !is AccountState.SignedIn) return@runBlocking 1
        suspend fun feed(name: String, first: JsonObject) {
            var body = first
            for (page in 1..pages) {
                val root = app.catalog.request("browse", body, app.account.session(), version)
                println("== $name page $page")
                if (page == 1) println("   renderers=${renderers(root).groupingBy { it }.eachCount()}")
                describe(root)
                val token = findFirst(root, "continuation")?.takeIf { it.length > 20 } ?: findFirst(root, "token")
                println("   continuation=${token != null} keys=${contKeys(root).distinct()}")
                if (token == null) break
                body = buildJsonObject { put("continuation", token) }
            }
        }
        if (args.getOrNull(2) == "android") {
            val session = app.account.session()!!
            val secret = session.cookie.split(';').map { it.trim().split('=', limit = 2) }.firstOrNull { it[0] == "SAPISID" }?.get(1) ?: return@runBlocking 2
            val t = System.currentTimeMillis() / 1000
            val hash = java.security.MessageDigest.getInstance("SHA-1").digest("$t $secret https://music.youtube.com".toByteArray()).joinToString("") { "%02x".format(it) }
            val name = args.getOrNull(3) ?: "ANDROID_MUSIC"
            val body = """{"context":{"client":{"clientName":"$name","clientVersion":"${args.getOrNull(4) ?: "8.12.51"}","androidSdkVersion":34,"hl":"ru","gl":"UA"}},"browseId":"FEmusic_home"}"""
            val req = okhttp3.Request.Builder().url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
                .post(okhttp3.RequestBody.create("application/json".toMediaType(), body))
                .header("Cookie", session.cookie).header("Authorization", "SAPISIDHASH ${t}_$hash").header("Origin", "https://music.youtube.com")
                .header("X-Goog-AuthUser", session.authUser.toString()).header("X-Youtube-Client-Name", when (name) { "ANDROID_MUSIC" -> "21"; "IOS_MUSIC" -> "26"; "MWEB_REMIX", "WEB_REMIX" -> "67"; else -> "67" })
                .header("User-Agent", if (name == "IOS_MUSIC") "com.google.ios.youtubemusic/${args.getOrNull(4)} (iPhone16,2; U; CPU iOS 17_5 like Mac OS X)" else if (name == "ANDROID_MUSIC") "com.google.android.apps.youtube.music/${args.getOrNull(4) ?: "8.12.51"} (Linux; U; Android 14) gzip" else "Mozilla/5.0").build()
            app.http.newCall(req).execute().use { r ->
                println("android-client http=${r.code}")
                val text = r.body!!.string()
                if (!r.isSuccessful) { println(text.take(400)); return@use }
                val root = kotlinx.serialization.json.Json.parseToJsonElement(text) as JsonObject
                println("   renderers=${renderers(root).groupingBy { it }.eachCount().filterKeys { it.contains("Shelf") || it.contains("Grid") || it.contains("Carousel") }}")
                describe(root)
            }
            return@runBlocking 0
        }
        feed("HOME", buildJsonObject { put("browseId", "FEmusic_home") })
        feed("HISTORY", buildJsonObject { put("browseId", "FEmusic_history") })
        0
    }
}

private val shelfKeys = setOf("musicCarouselShelfRenderer", "musicShelfRenderer", "musicImmersiveCarouselShelfRenderer",
    "musicPlaylistShelfRenderer", "gridRenderer", "musicCardShelfRenderer")
private val itemKeys = setOf("musicTwoRowItemRenderer", "musicResponsiveListItemRenderer", "musicMultiRowListItemRenderer",
    "musicNavigationButtonRenderer")

private fun findFirst(node: JsonElement?, key: String): String? = when (node) {
    is JsonObject -> node[key]?.let { v -> (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: findFirst(v, "token") ?: findFirst(v, key) }
        ?: node.values.firstNotNullOfOrNull { findFirst(it, key) }
    is JsonArray -> node.firstNotNullOfOrNull { findFirst(it, key) }
    else -> null
}

private fun describe(root: JsonObject) {
    fun walk(node: JsonElement?) {
        when (node) {
            is JsonObject -> {
                for ((k, v) in node) {
                    if (k in shelfKeys && v is JsonObject) shelf(k, v) else walk(v)
                }
            }
            is JsonArray -> node.forEach(::walk)
            else -> Unit
        }
    }
    walk(root)
}

private fun runsText(n: JsonElement?): String = (n as? JsonObject)?.get("runs")?.jsonArray
    ?.joinToString("") { (it as? JsonObject)?.get("text")?.jsonPrimitive?.content.orEmpty() }.orEmpty()

private fun shelf(kind: String, s: JsonObject) {
    val title = runsText(s["title"]) .ifBlank { runsText(findObj(s["header"], "title")) }
    val items = mutableListOf<Pair<String, JsonObject>>()
    fun collect(n: JsonElement?) {
        when (n) {
            is JsonObject -> n.forEach { (k, v) -> if (k in itemKeys && v is JsonObject) items += k to v else collect(v) }
            is JsonArray -> n.forEach(::collect)
            else -> Unit
        }
    }
    collect(s["contents"] ?: s["items"])
    val kinds = items.groupingBy { it.first.removePrefix("music").removeSuffix("Renderer") + ":" + endpoint(it.second) }.eachCount()
    println("-- $kind \"$title\" items=${items.size} $kinds")
    items.take(2).forEach { (_, b) ->
        val t = runsText((b["title"] as? JsonObject) ?: ((b["flexColumns"] as? JsonArray)?.firstOrNull()?.jsonObject
            ?.get("musicResponsiveListItemFlexColumnRenderer")?.jsonObject?.get("text")))
        println("     e.g. \"$t\" -> ${endpointDetail(b)}")
    }
}

private fun findObj(n: JsonElement?, key: String): JsonElement? = when (n) {
    is JsonObject -> n[key] ?: n.values.firstNotNullOfOrNull { findObj(it, key) }
    is JsonArray -> n.firstNotNullOfOrNull { findObj(it, key) }
    else -> null
}

private fun nav(b: JsonObject): JsonObject? = (b["navigationEndpoint"] as? JsonObject)
    ?: ((b["overlay"] as? JsonObject)?.let { findObj(it, "playNavigationEndpoint") } as? JsonObject)

private fun endpoint(b: JsonObject): String = nav(b)?.keys?.firstOrNull { it.endsWith("Endpoint") } ?: "none"

private fun endpointDetail(b: JsonObject): String {
    val n = nav(b) ?: return "none"
    val type = n.keys.firstOrNull { it.endsWith("Endpoint") } ?: return "?"
    val e = n[type] as? JsonObject
    val pl = e?.get("playlistId")?.jsonPrimitive?.content?.take(6)
    val vid = e?.get("videoId") != null
    val bid = e?.get("browseId")?.jsonPrimitive?.content?.take(4)
    val overlay = (b["overlay"] as? JsonObject)?.let { findObj(it, "playNavigationEndpoint") } as? JsonObject
    val overlayType = overlay?.keys?.firstOrNull { it.endsWith("Endpoint") }
    val overlayPl = ((overlay?.get(overlayType ?: "") as? JsonObject)?.get("playlistId"))?.jsonPrimitive?.content?.take(6)
    return "$type(video=$vid playlist=$pl browse=$bid) overlay=$overlayType playlist=$overlayPl"
}

private fun contKeys(n: JsonElement?, path: String = ""): List<String> = when (n) {
    is JsonObject -> n.flatMap { (k, v) ->
        (if (k.contains("ontinuation") || k == "token") listOf("$k") else emptyList()) + contKeys(v, k)
    }
    is JsonArray -> n.flatMap { contKeys(it, path) }
    else -> emptyList()
}

private fun renderers(n: JsonElement?): List<String> = when (n) {
    is JsonObject -> n.flatMap { (k, v) -> (if (k.endsWith("Renderer") || k.endsWith("Shelf")) listOf(k) else emptyList()) + renderers(v) }
    is JsonArray -> n.flatMap(::renderers)
    else -> emptyList()
}

/**
 * `--probe-sync [QUERY]`: plays one song for ~40 s with the real signed-in session (muted, scratch data dir) and
 * checks whether it reaches the account's YouTube Music history. Prints the history head before and after.
 */
fun runSyncProbe(args: List<String>): Int = runBlocking {
    val root = kotlin.io.path.createTempDirectory("kasane-sync").toFile()
    DesktopApp(audioOutput = "null", root = root, autoStartConnect = false).use { app ->
        val state = runCatching { withTimeout(20_000) { app.account.state.first { it is AccountState.SignedIn || it is AccountState.Expired } } }.getOrNull()
        println("sync: account=${state?.let { it::class.simpleName }}")
        if (state !is AccountState.SignedIn) return@runBlocking 1
        suspend fun head(): List<String> = cord.kasane.music.provider.CatalogJsonParser.page(
            app.catalog.request("browse", buildJsonObject { put("browseId", "FEmusic_history") }, app.account.session()))
            .shelves.flatMap { it.items }.take(5).map { it.id + ":" + it.title.take(24) }
        println("sync: history before = ${head()}")
        val track = app.catalog.search(args.joinToString(" ").ifBlank { "Daft Punk Around the World" },
            cord.kasane.music.model.CatalogKind.SONG, null).tracks.first()
        app.player.playTrack(track)
        val started = runCatching { withTimeout(40_000) { app.player.state.first { it.isPlaying && it.positionSec > 1 } } }.getOrNull()
        println("sync: playing ${track.id} source=${app.player.lastSource} started=${started != null}")
        if (started == null) return@runBlocking 1
        kotlinx.coroutines.delay(38_000)
        println("sync: position=${app.player.state.value.positionSec.toInt()}s, waiting for the ping")
        kotlinx.coroutines.delay(6_000)
        val after = head()
        println("sync: history after = $after")
        println(if (after.any { it.startsWith(track.id) }) "sync: RESULT reached-cloud-history" else "sync: RESULT NOT-in-cloud-history")
        0
    }
}

/** `--probe-tracking VIDEOID`: shape (keys only) of the player response's playbackTracking block. */
fun runTrackingProbe(args: List<String>): Int = runBlocking {
    DesktopApp(audioOutput = "null", root = kotlin.io.path.createTempDirectory("kasane-trk").toFile(), autoStartConnect = false).use { app ->
        kotlinx.coroutines.delay(3000)
        val root = app.catalog.request("player", buildJsonObject { put("videoId", args.first()); put("contentCheckOk", true); put("racyCheckOk", true) }, app.account.session())
        val tracking = root["playbackTracking"] as? JsonObject
        println("tracking: status=${(root["playabilityStatus"] as? JsonObject)?.get("status")} keys=${tracking?.keys}")
        tracking?.forEach { (k, v) ->
            val shape = (v as? JsonObject)?.let { o -> "object{${o.keys.joinToString()}} base=" + (o["baseUrl"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.substringBefore('?')?.take(60) +
                " params=" + (o["baseUrl"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.substringAfter('?', "")?.split('&')?.map { it.substringBefore('=') } } ?: v.toString().take(40)
            println("tracking: $k -> $shape")
        }
        0
    }
}

/** `--probe-ping VIDEOID [exact]`: send one history ping (ytmusicapi-style when `exact`) and poll the account history for it. */
fun runPingProbe(args: List<String>): Int = runBlocking {
    DesktopApp(audioOutput = "null", root = kotlin.io.path.createTempDirectory("kasane-ping").toFile(), autoStartConnect = false).use { app ->
        withTimeout(20_000) { app.account.state.first { it is AccountState.SignedIn } }
        val id = args.first()
        val root = app.catalog.request("player", buildJsonObject { put("videoId", id); put("contentCheckOk", true); put("racyCheckOk", true) }, app.account.session())
        val base = ((root["playbackTracking"] as JsonObject)["videostatsPlaybackUrl"] as JsonObject)["baseUrl"]!!.jsonPrimitive.content
        val url = if (args.getOrNull(1) == "exact") "$base&ver=2&c=WEB_REMIX&cpn=" + (1..16).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"[(0..63).random()] }.joinToString("")
            else cord.kasane.music.playback.WatchReport.url(base, 31.0, 200.0, cpn = "AbCdEfGhIjKlMnOp", client = "WEB_REMIX")!!
        if (args.getOrNull(1) == "reporter") {
            println("ping: reporter ok=${cord.kasane.music.playback.WatchReporter(app.http, { app.account.signedInHeaders() }, app.catalog::playbackTracking, { println("ping: $it") }).report(id, 31.0, 200.0, 251)}")
        } else {
        val headers = app.account.signedInHeaders()!!
        val req = okhttp3.Request.Builder().url(url).get().header("User-Agent", "Mozilla/5.0").also { b -> headers.forEach { (k, v) -> b.header(k, v) } }.build()
        println("ping: status=${app.http.newCall(req).execute().use { it.code }}")
        }
        repeat(8) { i ->
            kotlinx.coroutines.delay(8_000)
            val head = cord.kasane.music.provider.CatalogJsonParser.page(
                app.catalog.request("browse", buildJsonObject { put("browseId", "FEmusic_history") }, app.account.session()))
                .shelves.flatMap { it.items }.take(3).map { it.id }
            println("ping: t=${(i + 1) * 8}s head=$head")
            if (id in head) { println("ping: RESULT reached-history"); return@runBlocking 0 }
        }
        println("ping: RESULT not-reached"); 1
    }
}

/** `--probe-home-sections`: top-level section kinds of the signed-in Home response and its login markers (no content). */
fun runHomeSectionsProbe(args: List<String>): Int = runBlocking {
    DesktopApp(audioOutput = "null", root = kotlin.io.path.createTempDirectory("kasane-hs").toFile(), autoStartConnect = false).use { app ->
        withTimeout(20_000) { app.account.state.first { it is AccountState.SignedIn } }
        val root = app.catalog.request("browse", buildJsonObject { put("browseId", "FEmusic_home") }, app.account.session(), args.firstOrNull() ?: "1.20240101.01.00")
        val tracking = ((root["responseContext"] as? JsonObject)?.get("serviceTrackingParams") as? JsonArray).orEmpty().map { it as JsonObject }
        tracking.forEach { t ->
            val params = (t["params"] as? JsonArray).orEmpty().map { it as JsonObject }.associate { it["key"]!!.jsonPrimitive.content to it["value"]!!.jsonPrimitive.content }
            println("home: tracking service=${t["service"]?.jsonPrimitive?.content} ${params.filterKeys { it in setOf("logged_in", "e", "client.name", "client.version") }}")
        }
        val sectionList = findObj(root["contents"], "sectionListRenderer") as? JsonObject
        val contents = sectionList?.get("contents") as? JsonArray
        println("home: sectionList contents=${contents?.map { (it as JsonObject).keys.joinToString() }}")
        println("home: sectionList keys=${sectionList?.keys}")
        println("home: header=${(findObj(root["contents"], "header") as? JsonObject)?.keys}")
        val grid = contents?.firstOrNull { (it as JsonObject).containsKey("musicGridCarouselShelfViewModel") } as? JsonObject
        fun skeleton(n: JsonElement?, depth: Int, itemsLeft: IntArray): String = when (n) {
            is JsonObject -> if (depth > 12) "{…}" else n.entries.filter { it.key != "clickTrackingParams" && it.key != "trackingParams" && it.key != "loggingDirectives" }
                .joinToString(",", "{", "}") { "${it.key}:${skeleton(it.value, depth + 1, itemsLeft)}" }
            is JsonArray -> if (n.isEmpty()) "[]" else "[" + n.take(if (depth > 3) 2 else 2).joinToString("|") { skeleton(it, depth + 1, itemsLeft) } + (if (n.size > 2) "…x${n.size}" else "") + "]"
            is kotlinx.serialization.json.JsonPrimitive -> "\"" + n.content.take(48).replace("\n", " ") + "\""
            else -> "null"
        }
        val parsed = cord.kasane.music.provider.CatalogJsonParser.page(root)
        parsed.shelves.forEach { sh -> println("home: parsed \"${sh.title}\" grid=${sh.grid} items=${sh.items.size} kinds=${sh.items.groupingBy { it.kind }.eachCount()}") }
        0
    }
}
