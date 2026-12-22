package cord.kasane.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import cord.kasane.music.presentation.LibraryTab
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioGroup
import cord.kasane.studio.components.StudioIcon
import cord.kasane.studio.components.StudioRow
import cord.kasane.studio.components.StudioText
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio

/** Entry points to the collections available to this listener. */
@Composable
fun LibraryOverview(
    saved: Int,
    local: Int,
    signedIn: Boolean,
    onTab: (LibraryTab) -> Unit,
    modifier: Modifier = Modifier,
    onSignIn: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
        StudioGroup(pad = 16.dp) {
            @Composable fun Destination(title: String, summary: String, icon: ImageVector, tab: LibraryTab, last: Boolean = false) {
                StudioRow(title, summary = summary, leading = icon, onClick = { onTab(tab) }, divider = !last) {
                    StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary)
                }
            }

            val savedSummary = when (saved) {
                0 -> "Nothing saved yet"
                1 -> "1 song available offline"
                else -> "$saved songs available offline"
            }
            Destination("Saved music", savedSummary, KasaneIcons.DownloadDone, LibraryTab.Saved)
            Destination("History", "Songs you played recently", KasaneIcons.History, LibraryTab.History)
            if (signedIn) {
                Destination("Playlists", "From YouTube Music", KasaneIcons.QueueMusic, LibraryTab.Playlists)
                Destination("Albums", "From YouTube Music", KasaneIcons.Album, LibraryTab.Albums)
                Destination("Artists", "From YouTube Music", KasaneIcons.Person, LibraryTab.Artists)
            }
            val localSummary = when (local) {
                0 -> "Import a folder, ZIP or audio files"
                1 -> "1 track on this device"
                else -> "$local tracks on this device"
            }
            Destination("Local files", localSummary, KasaneIcons.Folder, LibraryTab.LocalFiles, last = true)
        }
        if (!signedIn) {
            StudioText(
                "Sign in to see your YouTube Music playlists, albums and artists here.",
                Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
                color = Studio.colors.inkSecondary,
            )
            if (onSignIn != null) StudioButton("Sign in", onSignIn, Modifier.padding(16.dp))
        }
    }
}
