package cord.kasane.ui.components
import cord.kasane.studio.icons.KasaneIcons

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind

const val COLLECTION_GROUP_PLAYBACK = 0
const val COLLECTION_GROUP_OFFLINE = 1
const val COLLECTION_GROUP_SHARE = 2

/** True when [item] represents a playlist or album that supports collection-level context actions. */
fun isCollectionMenuEligible(item: CatalogItem): Boolean =
    item.id.isNotBlank() && (item.kind == CatalogKind.PLAYLIST || item.kind == CatalogKind.ALBUM)

/**
 * Canonical YouTube Music share URL for a playlist or album, or `null` when the collection is
 * account-private (`Liked songs` = `VLLM` / `LM`) or unsupported.
 */
fun catalogShareUrl(item: CatalogItem): String? {
    val id = item.id.trim()
    if (id.isEmpty()) return null
    return when (item.kind) {
        CatalogKind.PLAYLIST -> {
            val raw = id.removePrefix("VL").trim()
            if (raw.isEmpty() || raw.equals("LM", ignoreCase = true)) null
            else "https://music.youtube.com/playlist?list=$raw"
        }
        CatalogKind.ALBUM -> "https://music.youtube.com/browse/$id"
        else -> null
    }
}

/**
 * Shared menu-entry builder for playlist and album cards/rows across Compose Desktop and Android.
 * Only genuinely supported backend operations are emitted; network-bound entries hide under
 * [offlineOnly], and `Share` hides for private `Liked songs` (`VLLM`).
 */
fun buildCollectionMenuEntries(
    item: CatalogItem,
    offlineOnly: Boolean,
    shareLabel: String = "Share",
    onPlay: (() -> Unit)?,
    onShuffle: (() -> Unit)?,
    onPlayNext: (() -> Unit)?,
    onAddToQueue: (() -> Unit)?,
    onStartRadio: (() -> Unit)?,
    onSaveOffline: (() -> Unit)?,
    onShare: ((String) -> Unit)?,
): List<MenuEntry> {
    if (!isCollectionMenuEligible(item)) return emptyList()
    val shareUrl = catalogShareUrl(item)
    return buildList {
        if (!offlineOnly) {
            onPlay?.let {
                add(MenuEntry("Play", icon = KasaneIcons.PlayOutline, group = COLLECTION_GROUP_PLAYBACK, action = it))
            }
            onShuffle?.let {
                add(MenuEntry("Shuffle", icon = KasaneIcons.Shuffle, group = COLLECTION_GROUP_PLAYBACK, action = it))
            }
            onPlayNext?.let {
                add(MenuEntry("Play next", icon = KasaneIcons.SkipNext, group = COLLECTION_GROUP_PLAYBACK, action = it))
            }
            onAddToQueue?.let {
                add(MenuEntry("Add to queue", icon = KasaneIcons.QueueMusic, group = COLLECTION_GROUP_PLAYBACK, action = it))
            }
            onStartRadio?.let {
                add(MenuEntry("Start radio", icon = KasaneIcons.Radio, group = COLLECTION_GROUP_PLAYBACK, action = it))
            }
            onSaveOffline?.let {
                add(MenuEntry("Save offline", icon = KasaneIcons.Download, group = COLLECTION_GROUP_OFFLINE, action = it))
            }
        }
        if (shareUrl != null && onShare != null) {
            add(MenuEntry(shareLabel, icon = KasaneIcons.Share, group = COLLECTION_GROUP_SHARE) { onShare(shareUrl) })
        }
    }
}
