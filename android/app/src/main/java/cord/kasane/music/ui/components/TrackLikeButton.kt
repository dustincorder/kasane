package cord.kasane.music.ui.components

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.theme.StudioShapes

import androidx.compose.ui.Alignment

import androidx.compose.foundation.layout.Box

import cord.kasane.studio.components.studioInteractive

import cord.kasane.studio.brand.StudioSpinner

import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.Track
import cord.kasane.music.provider.CloudLikes
import cord.kasane.music.provider.CloudLikeState
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.theme.*

internal val EmptyCloudLikes: kotlinx.coroutines.flow.StateFlow<Map<String, CloudLikeState>> = kotlinx.coroutines.flow.MutableStateFlow(emptyMap())
internal val EmptyPendingLikes: kotlinx.coroutines.flow.StateFlow<Set<String>> = kotlinx.coroutines.flow.MutableStateFlow(emptySet())
val LocalCloudLikes = staticCompositionLocalOf<CloudLikes?> { null }

@Composable
fun TrackLikeButton(track: Track, localFavorite: Boolean, onLocalToggle: () -> Unit, useCloud: Boolean = true, refreshOnEnter: Boolean = false) {
    val cloud = LocalCloudLikes.current?.takeIf { useCloud && !track.isLocal && track.sourceProvider == "youtube" }
    val states by key(cloud) { (cloud?.states ?: EmptyCloudLikes).collectAsState() }
    val pending by key(cloud) { (cloud?.pending ?: EmptyPendingLikes).collectAsState() }
    val state = states[track.id] ?: CloudLikeState.UNKNOWN
    LaunchedEffect(cloud, track.id) { cloud?.refresh(track.id, force = refreshOnEnter) }
    val liked = if (cloud == null) localFavorite else state == CloudLikeState.LIKED
    val unknown = cloud != null && state in setOf(CloudLikeState.UNKNOWN, CloudLikeState.LOADING)
    // Likes exist only as YouTube Music ratings — without a signed-in online session the action is unavailable.
    val label = if (cloud == null) "Likes need a signed-in YouTube Music session" else if (unknown) "YouTube Music like status unknown; like this track"
        else if (liked) "Remove YouTube Music like" else "Like on YouTube Music"
    Box(
        Modifier.size(Studio.metrics.iconButtonHit).studioInteractive(
            { if (cloud != null) cloud.toggle(track.id) else onLocalToggle() },
            StudioShapes.circle,
            enabled = cloud != null && track.id !in pending,
            label = label,
            hoverFill = Studio.colors.control,
        ).semantics { stateDescription = if (cloud == null) "Unavailable" else state.name },
        contentAlignment = Alignment.Center,
    ) {
        if (cloud != null && state == CloudLikeState.LOADING) StudioSpinner(Studio.colors.sung, Modifier.size(20.dp))
        else StudioIcon(if (unknown) KasaneIcons.QuestionMark else if (cloud != null && state == CloudLikeState.DISLIKED) KasaneIcons.ThumbDownFilled
            else if (liked) KasaneIcons.FavoriteFilled else KasaneIcons.Favorite, if (liked) Studio.colors.inkPrimary else Studio.colors.inkSecondary)
    }
}

@androidx.compose.ui.tooling.preview.Preview(showBackground = true, widthDp = 390, heightDp = 88)
@Composable
fun UnknownCloudLikePreview() {
    val cloud = remember { CloudLikes({ CloudLikeState.UNKNOWN }, { _, _ -> }, dispatcher = kotlinx.coroutines.Dispatchers.Unconfined) }
    DisposableEffect(cloud) { onDispose { cloud.close() } }
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            CompositionLocalProvider(LocalCloudLikes provides cloud) {
                TrackRow(Track("preview", "Unknown cloud like", "YouTube Music"), onClick = {}, onToggleFavorite = {})
            }
        }
    }
}
