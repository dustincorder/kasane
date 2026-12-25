package cord.kasane.desktop.ui

import cord.kasane.studio.components.studioInteractive

import cord.kasane.studio.components.StudioMenuEntry

import cord.kasane.studio.components.StudioMenu

import cord.kasane.studio.components.StudioRow


import cord.kasane.studio.brand.StudioSpinner
import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.brand.StudioSpinner
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind



import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import cord.kasane.studio.components.StudioTopBar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.desktop.DesktopApp
import cord.kasane.music.auth.AccountState
import cord.kasane.ui.components.SharedAccountAvatar
import kotlinx.coroutines.launch

@Composable
internal fun AccountAvatar(state: AccountState, size: Dp, selected: Boolean = false) {
    val avatar = (state as? AccountState.SignedIn)?.identity?.avatar?.takeIf(String::isNotBlank)
    SharedAccountAvatar(avatarUrl = avatar, size = size, selected = selected)
}

/** Account avatar and shortcuts to personal sections. */
@Composable
fun ProfileMenu(
    app: DesktopApp,
    selected: Boolean = false,
    compact: Boolean = true,
    forceOpen: Boolean = false,
    onAccount: () -> Unit,
    onHistory: () -> Unit,
    onDownloads: () -> Unit,
    onConnect: () -> Unit,
    onSettings: () -> Unit,
) {
    val state by app.account.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    val expanded = open || forceOpen
    val signedIn = state as? AccountState.SignedIn
    val accountName = signedIn?.identity?.name
        ?: if (app.account.session() != null) "Account" else "Guest"
    val accountSubtitle = if (signedIn != null) "YouTube Music" else "Sign in to sync"
    Box(Modifier.padding(top = 4.dp, bottom = 2.dp)) {
        if (compact) {
            Box(
                Modifier.size(44.dp).studioInteractive({ open = true }, StudioShapes.circle, label = "Account menu",
                    hoverFill = Studio.colors.control),
                contentAlignment = Alignment.Center,
            ) {
                AccountAvatar(state, 32.dp, selected = selected)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().studioInteractive({ open = true }, StudioShapes.round12, label = "Account menu",
                    hoverFill = Studio.colors.control, restFill = if (selected) Studio.colors.control else androidx.compose.ui.graphics.Color.Transparent)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AccountAvatar(state, 32.dp, selected = selected)
                Column(Modifier.weight(1f)) {
                    StudioText(accountName, style = Studio.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    StudioText(accountSubtitle, style = Studio.type.tiny, color = Studio.colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val connect by app.connectState.collectAsState()
        if (expanded) StudioMenu(
            entries = buildList {
                add(StudioMenuEntry("Account", onAccount, icon = KasaneIcons.AccountCircle))
                add(StudioMenuEntry("History", onHistory, icon = KasaneIcons.History))
                add(StudioMenuEntry("Downloads", onDownloads, icon = KasaneIcons.Download))
                if (connect != null) add(StudioMenuEntry("Kasane Connect", onConnect, icon = KasaneIcons.Devices))
                add(StudioMenuEntry("Settings", onSettings, icon = KasaneIcons.Settings))
            },
            onDismiss = { open = false },
            modifier = Modifier.width(252.dp),
            header = {
                val signedIn = state as? AccountState.SignedIn
                val name = signedIn?.identity?.name
                    ?: if (app.account.session() != null) "Account" else "Guest"
                val subtitle = if (signedIn != null) "YouTube Music" else "Not signed in"
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { open = false; onAccount() }
                        .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AccountAvatar(state, 32.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        StudioText(
                            name,
                            style = Studio.type.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        StudioText(
                            subtitle,
                            style = Studio.type.small,
                            color = Studio.colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                StudioDivider(Modifier.padding(vertical = 4.dp))
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    app: DesktopApp,
    onBack: (() -> Unit)? = null,
    onOpenLikes: (() -> Unit)? = null,
    onOpenHistory: (() -> Unit)? = null,
    onOpenDownloads: (() -> Unit)? = null,
    onOpenConnect: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
) {
    val state by app.account.state.collectAsState()
    val prefs by app.settings.prefs.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        StudioTopBar("Account", onBack = onBack)

        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier
                    .fillMaxWidth()
                    .border(1.dp, Studio.colors.line, StudioShapes.round16).studioSurface(Studio.colors.raised, StudioShapes.round16), propagateMinConstraints = true) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AccountAvatar(state, 60.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            StudioText(
                                (state as? AccountState.SignedIn)?.identity?.name
                                    ?: if (app.account.session() != null) "Account" else "Listening as a guest",
                                style = Studio.type.h2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val detail = when (state) {
                                is AccountState.SignedIn ->
                                    if (!app.account.persisted) "Connected for this session · sign in again next launch."
                                    else "YouTube Music channel connected"
                                AccountState.Guest -> "Sign in to sync your liked songs, playlists, albums, and history."
                                AccountState.Checking -> "Checking your account…"
                                AccountState.SigningIn -> "Finish signing in in the window that opened."
                                AccountState.Expired -> "Your session expired. Sign in again to reconnect."
                                is AccountState.Unavailable -> "Couldn't sign in. Check your connection and try again."
                            }
                            StudioText(
                                detail,
                                style = Studio.type.body,
                                color = if (state is AccountState.Expired) Studio.colors.error
                                else Studio.colors.inkSecondary,
                            )
                        }
                    }

                    when (state) {
                        AccountState.Checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StudioSpinner(Studio.colors.sung, Modifier.size(20.dp))
                            StudioText("Verifying session…", style = Studio.type.small, color = Studio.colors.inkSecondary)
                        }
                        AccountState.SigningIn -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StudioSpinner(Studio.colors.sung, Modifier.size(20.dp))
                            StudioButton("Cancel", app.account::cancelSignIn, kind = StudioButtonKind.Quiet)
                        }
                        is AccountState.SignedIn -> FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            StudioButton("Switch account", { app.account.signIn() }, kind = StudioButtonKind.Quiet)
                            StudioButton("Sign out", { app.scope.launch { app.account.signOut() } }, kind = StudioButtonKind.Quiet)
                        }
                        else -> Row {
                            StudioButton(if (state is AccountState.Expired) "Sign in again" else "Sign in to YouTube Music", { app.account.signIn() }, kind = StudioButtonKind.Paper)
                        }
                    }
                }
            }

            val connect by app.connectState.collectAsState()
            val quickRows = buildList<Triple<String, String, Pair<ImageVector, () -> Unit>>> {
                onOpenLikes?.let { add(Triple("Liked songs", "Your YouTube Music likes", KasaneIcons.Favorite to it)) }
                onOpenHistory?.let { add(Triple("History", "Recently played songs and mixes", KasaneIcons.History to it)) }
                onOpenDownloads?.let { add(Triple("Downloads", "Music saved for offline listening", KasaneIcons.Download to it)) }
                if (connect != null && onOpenConnect != null) {
                    add(
                        Triple(
                            "Kasane Connect",
                            if (prefs.connectEnabled) "On · ${connect?.identity?.deviceName}" else "Off",
                            KasaneIcons.Devices to onOpenConnect,
                        ),
                    )
                }
                onOpenSettings?.let { add(Triple("Settings", "Appearance, interface scale, and devices", KasaneIcons.Settings to it)) }
            }
            if (quickRows.isNotEmpty()) {
                Box(Modifier
                        .fillMaxWidth()
                        .border(1.dp, Studio.colors.line, StudioShapes.round16).studioSurface(Studio.colors.raised, StudioShapes.round16), propagateMinConstraints = true) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        quickRows.forEachIndexed { idx, (title, supporting, iconAndAction) ->
                            if (idx > 0) {
                                StudioDivider(Modifier.padding(horizontal = 16.dp))
                            }
                            ProfileQuickRow(title, supporting, iconAndAction.first, iconAndAction.second)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ProfileQuickRow(title: String, supporting: String, icon: ImageVector, onClick: () -> Unit) {
    StudioRow(title, onClick = onClick, summary = supporting, divider = false, leading = icon) { StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary) }
}
