package cord.kasane.music.ui

import cord.kasane.studio.components.StudioRow

import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.components.StudioProgressBar
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioTopBar
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons


import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import cord.kasane.studio.components.StudioGroup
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountBlock(state: AccountState, onSignIn: () -> Unit, onSignOut: () -> Unit, onRetry: () -> Unit, onCancel: () -> Unit,
    avatarSize: androidx.compose.ui.unit.Dp = 48.dp) {
    val account = (state as? AccountState.SignedIn)?.identity
    Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        AccountAvatar(account?.avatar, avatarSize)
        Column(Modifier.weight(1f)) {
            val name = account?.name ?: if (state == AccountState.Guest) "Listening as a guest" else "YouTube Music"
            val detail = when (state) {
                AccountState.Guest -> "Sign in to sync liked songs, playlists and history."
                AccountState.Checking -> "Checking your account…"
                is AccountState.SignedIn -> "YouTube Music channel connected"
                AccountState.SigningIn, AccountState.Expired, is AccountState.Unavailable -> null
            }
            StudioText(name, style = Studio.type.title, maxLines = 2)
            if (detail != null) StudioText(detail, style = Studio.type.small, color = Studio.colors.inkSecondary)
        }
    }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            AccountState.Checking -> StudioProgressBar(null, Modifier.fillMaxWidth())
            AccountState.SigningIn -> {
                StudioProgressBar(null, Modifier.fillMaxWidth())
                StudioText("Finish sign-in in the YouTube Music window…", style = Studio.type.small)
                StudioButton("Cancel", onCancel, kind = StudioButtonKind.Quiet)
            }
            AccountState.Expired -> StudioText("Your YouTube Music session expired. Sign in again to reconnect this channel.",
                color = Studio.colors.error, style = Studio.type.body)
            is AccountState.Unavailable -> {
                StudioText(state.message, style = Studio.type.body)
                StudioButton("Check saved session", onRetry, kind = StudioButtonKind.Quiet)
            }
            else -> Unit
        }
        if (account == null) {
            if (state == AccountState.Guest || state == AccountState.Expired || state is AccountState.Unavailable) {
                StudioButton(if (state == AccountState.Expired) "Sign in again" else "Sign in to YouTube Music", onSignIn, kind = StudioButtonKind.Paper)
            }
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        StudioTopBar("Profile", onBack = onBack)
        Column(
            Modifier.widthIn(max = 680.dp).weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StudioGroup(pad = 16.dp) {
                Spacer(Modifier.height(12.dp))
                AccountBlock(state, onSignIn, onSignOut, onRetry, onCancel, avatarSize = 64.dp)
                Spacer(Modifier.height(8.dp))
            }
            StudioGroup(pad = 16.dp) {
                StudioRow("Downloaded music", leading = KasaneIcons.DownloadDone, onClick = onOpenDownloads) {
                    StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary)
                }
                StudioRow("History", leading = KasaneIcons.History, onClick = onOpenHistory) {
                    StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary)
                }
                StudioRow("Kasane Connect", summary = if (connectOn) "On" else "Off", leading = KasaneIcons.Devices, onClick = onOpenConnect) {
                    StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary)
                }
                StudioRow("Settings", leading = KasaneIcons.Settings, onClick = onOpenSettings, divider = false) {
                    StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary)
                }
            }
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
