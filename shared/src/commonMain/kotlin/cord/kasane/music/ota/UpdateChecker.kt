package cord.kasane.music.ota

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Update checks against GitHub Releases (default repo: dustincorder/kasane).
 * The channel comes from the build variant: [UpdateChannel.STABLE] follows regular
 * releases, [UpdateChannel.NIGHTLY] follows pre-releases (including `nightly-<N>` tags).
 */
class UpdateChecker(
    private val http: UpdateHttpTransport,
    private val channel: UpdateChannel,
    private val current: SemVersion,
    private val repo: String = "dustincorder/kasane",
    private val nowMs: () -> Long,
    /** At most one automatic check per this window; the persisted instant is read
     *  through [readLastCheckMs] and written through [writeLastCheckMs]. */
    private val autoIntervalMs: Long = 24 * 3_600_000L,
    private val readLastCheckMs: () -> Long = { 0 },
    private val writeLastCheckMs: (Long) -> Unit = {},
    private val currentNightlyBuild: Int = 0,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Startup check: a no-op until [autoIntervalMs] has passed since the last recorded check. */
    suspend fun checkIfDue(assetMatchers: List<String> = emptyList()): UpdateOutcome {
        val last = readLastCheckMs()
        if (last > 0 && nowMs() - last < autoIntervalMs) return UpdateOutcome.Skipped
        return fetch(assetMatchers)
    }

    /** Manual "check for updates" — always queries the API and re-arms the auto timer. */
    suspend fun checkNow(assetMatchers: List<String> = emptyList()): UpdateOutcome =
        fetch(assetMatchers)

    private suspend fun fetch(assetMatchers: List<String>): UpdateOutcome {
        val headers = mapOf(
            "Accept" to "application/vnd.github+json",
            "User-Agent" to "kasane-update-checker",
        )
        if (channel == UpdateChannel.STABLE) {
            val latestBody = http.get(latestReleaseUrl(), headers)
            val latestSingle = latestBody?.let(::parseSingleRelease)?.takeIf { !it.prerelease }
            if (latestSingle != null) {
                writeLastCheckMs(nowMs())
                return if (latestSingle.version > current)
                    UpdateOutcome.Available(latestSingle, selectAsset(latestSingle, assetMatchers))
                else UpdateOutcome.UpToDate(latestSingle)
            }
        }
        val body = http.get(releasesUrl(), headers)
            ?: return UpdateOutcome.Failed("Could not reach the update server.")
        writeLastCheckMs(nowMs())
        val releases = parseReleases(body)
            ?: return UpdateOutcome.Failed("The update server returned an unreadable response.")
        val wantPrerelease = channel == UpdateChannel.NIGHTLY
        val latest = releases.filter { it.prerelease == wantPrerelease }
            .maxWithOrNull(
                if (wantPrerelease) compareBy<ReleaseInfo>(
                    { it.version },
                    { it.nightlyBuildNumber ?: 0 },
                    { it.publishedAt.orEmpty() },
                ) else compareBy { it.version }
            )
            ?: return UpdateOutcome.UpToDate(null)
        val isNewer = if (wantPrerelease) {
            latest.version > current ||
                (latest.version == current &&
                    latest.nightlyBuildNumber != null &&
                    latest.nightlyBuildNumber > currentNightlyBuild)
        } else {
            latest.version > current
        }
        return if (isNewer)
            UpdateOutcome.Available(latest, selectAsset(latest, assetMatchers))
        else UpdateOutcome.UpToDate(latest)
    }

    /** Best asset for this platform: the first whose name contains every matcher, case-insensitive;
     *  a `-name` matcher requires the substring to be absent (channel/product exclusion). */
    fun selectAsset(release: ReleaseInfo, matchers: List<String>): ReleaseAsset? =
        release.assets.firstOrNull { a ->
            matchers.all { m ->
                if (m.startsWith("-")) !a.name.contains(m.drop(1), ignoreCase = true)
                else a.name.contains(m, ignoreCase = true)
            }
        }

    /**
     * Expected SHA-256 for a download: the asset `digest` when GitHub published it, else a
     * checksum file — `<name>.sha256`/`.sha256sum`, or a shared `SHA256SUMS` listing where
     * the matching line names this asset. Null = unverifiable.
     */
    suspend fun resolveChecksum(asset: ReleaseAsset, release: ReleaseInfo): String? {
        asset.sha256?.let { return it }
        val siblings = listOfNotNull(
            release.assets.firstOrNull { it.name == "${asset.name}.sha256" || it.name == "${asset.name}.sha256sum" },
            release.assets.firstOrNull { it.name.equals("SHA256SUMS", ignoreCase = true) || it.name.equals("SHA256SUMS.txt", ignoreCase = true) },
        )
        for (sibling in siblings) {
            val body = http.get(sibling.downloadUrl) ?: continue
            val line = body.lineSequence().firstOrNull { it.contains(asset.name) } ?: body
            SHA256_HEX.find(line)?.let { return it.value.lowercase() }
        }
        return null
    }

    private fun latestReleaseUrl() = "https://api.github.com/repos/$repo/releases/latest"
    private fun releasesUrl() = "https://api.github.com/repos/$repo/releases?per_page=30"

    fun parseSingleRelease(body: String): ReleaseInfo? = runCatching {
        (json.parseToJsonElement(body) as? JsonObject)?.let(::parseReleaseObject)
    }.getOrNull()

    /** Newest-first list from `GET /repos/{repo}/releases`; drafts are skipped. */
    fun parseReleases(body: String): List<ReleaseInfo>? = runCatching {
        (json.parseToJsonElement(body) as? JsonArray)?.mapNotNull { el ->
            (el as? JsonObject)?.let(::parseReleaseObject)
        }
    }.getOrNull()

    private fun parseReleaseObject(o: JsonObject): ReleaseInfo? {
        if (o["draft"]?.jsonPrimitive?.booleanOrNull == true) return null
        val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
        val name = o["name"]?.jsonPrimitive?.contentOrNull ?: tag
        val nightlyMatch = NIGHTLY_TAG.matchEntire(tag.trim())
        val nightlyBuild = nightlyMatch?.groupValues?.get(1)?.toIntOrNull()
        val version = SemVersion.parse(tag) ?: if (nightlyBuild != null) {
            extractVersionFromName(name) ?: SemVersion(intArrayOf(0, 0, 0), listOf("nightly", nightlyBuild.toString()))
        } else {
            return null
        }
        return ReleaseInfo(
            tag = tag,
            version = version,
            name = name,
            changelog = o["body"]?.jsonPrimitive?.contentOrNull ?: "",
            htmlUrl = o["html_url"]?.jsonPrimitive?.contentOrNull ?: "",
            prerelease = o["prerelease"]?.jsonPrimitive?.booleanOrNull == true,
            assets = (o["assets"] as? JsonArray)?.mapNotNull(::parseAsset) ?: emptyList(),
            nightlyBuildNumber = nightlyBuild,
            publishedAt = o["published_at"]?.jsonPrimitive?.contentOrNull,
        )
    }

    private fun extractVersionFromName(name: String): SemVersion? =
        VERSION_IN_TEXT.find(name)?.value?.let(SemVersion::parse)

    private fun parseAsset(el: kotlinx.serialization.json.JsonElement): ReleaseAsset? {
        val o = el as? JsonObject ?: return null
        val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return null
        val url = o["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return null
        val digest = o["digest"]?.jsonPrimitive?.contentOrNull
            ?.removePrefix("sha256:")?.takeIf { SHA256_HEX.matches(it) }
        return ReleaseAsset(name, url, o["size"]?.jsonPrimitive?.longOrNull ?: -1L, digest)
    }

    private companion object {
        val SHA256_HEX = Regex("[0-9a-fA-F]{64}")
        val NIGHTLY_TAG = Regex("^nightly-(\\d+)$", RegexOption.IGNORE_CASE)
        val VERSION_IN_TEXT = Regex("\\d+\\.\\d+(?:\\.\\d+)?(?:-[A-Za-z0-9.]+)?")
    }
}
