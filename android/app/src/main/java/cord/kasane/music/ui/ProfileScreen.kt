package cord.kasane.music.ui

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.components.StudioProgressBar
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.studio.icons.KasaneIcons

import cord.kasane.ui.components.KasaneButton as Button

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import cord.kasane.studio.compat.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cord.kasane.music.auth.AccountIdentity
import cord.kasane.music.auth.AccountState
import cord.kasane.music.ui.components.TrackArtwork
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.theme.*

/** The signed-in identity or the guest mark, drawn at any size. Used by the profile header and the Home bar. */
@Composable
fun AccountAvatar(avatar: String?, size: androidx.compose.ui.unit.Dp) {
    if (avatar != null) TrackArtwork(avatar, Modifier.size(size), shape = CircleShape)
    else Box(Modifier.size(size).studioSurface(Studio.colors.control, CircleShape), propagateMinConstraints = true) {
        Box(contentAlignment = Alignment.Center) {
            StudioIcon(KasaneIcons.Person, Studio.colors.inkSecondary, modifier = Modifier.size(size * 0.58f))
        }
    }
}

/** Name and session status, plus the sign-in flow's progress and actions. Shared by Profile and Settings→General. */
@Composable
fun AccountBlock(state: AccountState, onSignIn: () -> Unit, onSignOut: () -> Unit, onRetry: () -> Unit, onCancel: () -> Unit,
    avatarSize: androidx.compose.ui.unit.Dp = 48.dp) {
    val account = (state as? AccountState.SignedIn)?.identity
    Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        AccountAvatar(account?.avatar, avatarSize)
        Column {
            Text(account?.name ?: "Listening as a guest", style = Studio.type.title)
            Text(if (account == null) "Search, explore and play without an account." else "YouTube Music channel connected",
                style = Studio.type.small)
        }
    }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            AccountState.Checking -> StudioProgressBar(null, Modifier.fillMaxWidth())
            AccountState.SigningIn -> {
                StudioProgressBar(null, Modifier.fillMaxWidth())
                Text("Finish sign-in in the YouTube Music window…", style = Studio.type.small)
                StudioButton("Cancel", onCancel, kind = StudioButtonKind.Quiet)
            }
            AccountState.Expired -> StudioText("Your YouTube Music session expired. Sign in again to reconnect this channel.",
                color = Studio.colors.error, style = Studio.type.body)
            is AccountState.Unavailable -> {
                Text(state.message, style = Studio.type.body)
                StudioButton("Check saved session", onRetry, kind = StudioButtonKind.Quiet)
            }
            else -> Unit
        }
        if (account == null) {
            if (state != AccountState.SigningIn) StudioButton("Sign in to YouTube Music", onSignIn, kind = StudioButtonKind.Paper)
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioButton("Switch account", onSignIn, kind = StudioButtonKind.Quiet)
            StudioButton("Sign out", onSignOut, kind = StudioButtonKind.Quiet)
        }
    }
}

@Composable
fun ProfileScreen(
    state: AccountState,
    connectOn: Boolean,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenConnect: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Profile") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(KasaneIcons.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Studio.colors.ground))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Spacer(Modifier.height(8.dp))
            AccountBlock(state, onSignIn, onSignOut, onRetry, onCancel, avatarSize = 64.dp)
            StudioDivider(Modifier.padding(top = 16.dp))
            val row: @Composable (String, androidx.compose.ui.graphics.vector.ImageVector, () -> Unit) -> Unit =
                { label, icon, open ->
                    ListItem(
                        headlineContent = { Text(label, style = Studio.type.title) },
                        leadingContent = { StudioIcon(icon, Studio.colors.inkSecondary) },
                        trailingContent = { StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary) },
                        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                        modifier = Modifier.heightIn(min = 56.dp).clickable(onClickLabel = "Open $label", onClick = open))
                }
            row("Downloaded music", KasaneIcons.DownloadDone, onOpenDownloads)
            row("History", KasaneIcons.History, onOpenHistory)
            ListItem(
                headlineContent = { Text("Kasane Connect", style = Studio.type.title) },
                supportingContent = { StudioText(if (connectOn) "On" else "Off", style = Studio.type.small.copy(color = Studio.colors.inkSecondary)) },
                leadingContent = { StudioIcon(KasaneIcons.Devices, Studio.colors.inkSecondary) },
                trailingContent = { StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary) },
                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                modifier = Modifier.heightIn(min = 56.dp).clickable(onClickLabel = "Open devices", onClick = onOpenConnect))
            row("Settings", KasaneIcons.Settings, onOpenSettings)
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
fun ProfileGuestPreview() {
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            ProfileScreen(AccountState.Guest, false, {}, {}, {}, {}, {}, {}, {}, {}, {})
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
fun ProfileSignedInPreview() {
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            ProfileScreen(AccountState.SignedIn(AccountIdentity("Kasane Listener", null, "UCpreview")), true, {}, {}, {}, {}, {}, {}, {}, {}, {})
        }
    }
}
