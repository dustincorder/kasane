package cord.kasane.music.ui.components

import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Per-track offline availability shown beside the artist line. */
enum class OfflineBadge(val label: String) {
    SAVED("Saved offline"), DOWNLOADING("Downloading"), FAILED("Download failed"), CACHED("Cached from playback")
}

val LocalOfflineBadges = staticCompositionLocalOf<Map<String, OfflineBadge>> { emptyMap() }

/** Actions the UI may request from the offline library. Absent (null) in previews and tests. */
class OfflineActions(
    val save: (List<cord.kasane.music.model.Track>) -> Unit,
    val remove: (String) -> Unit,
    val retry: (String) -> Unit,
)

val LocalOfflineActions = staticCompositionLocalOf<OfflineActions?> { null }

@Composable
fun OfflineBadgeIcon(badge: OfflineBadge) {
    val colors = Studio.colors
    when (badge) {
        OfflineBadge.SAVED -> StudioIcon(KasaneIcons.DownloadDone, colors.inkSecondary, modifier = Modifier.size(14.dp), contentDescription = badge.label)
        OfflineBadge.DOWNLOADING -> StudioIcon(KasaneIcons.Downloading, colors.inkSecondary, modifier = Modifier.size(14.dp), contentDescription = badge.label)
        OfflineBadge.FAILED -> StudioIcon(KasaneIcons.ErrorOutline, colors.error, modifier = Modifier.size(14.dp), contentDescription = badge.label)
        OfflineBadge.CACHED -> StudioIcon(KasaneIcons.CloudOff, colors.inkSecondary, modifier = Modifier.size(14.dp), contentDescription = badge.label)
    }
}
