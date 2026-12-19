package cord.kasane.desktop.ui

import cord.kasane.ui.components.KasaneButtonShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import cord.kasane.ui.components.KasaneButton as Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import cord.kasane.desktop.BuildInfo
import cord.kasane.desktop.DesktopApp
import cord.kasane.music.auth.AccountState
import cord.kasane.ui.components.KasaneBrandSplash
import cord.kasane.ui.components.KasaneChoiceChip
import cord.kasane.ui.components.KasaneOnboardingScaffold
import cord.kasane.ui.components.KasaneOnboardingToggle
import cord.kasane.ui.theme.bodySmallMuted

/**
 * First-run flow: welcome (sign-in or guest, paired with channel-matched Kasane Teto art) →
 * dedicated setup screen (offline mode, autocache + limit, MusicBrainz metadata enrichment).
 */
@Composable
fun OnboardingScreen(app: DesktopApp, onDone: () -> Unit) {
    var step by remember { mutableIntStateOf(0) }
    val accountState by app.account.state.collectAsState()
    val signInPhase by app.account.signInPhase.collectAsState()
    val prefs by app.settings.prefs.collectAsState()
    val heroRes = if (BuildInfo.isNightly) "onboarding-teto-nightly.png" else "onboarding-teto.png"

    KasaneOnboardingScaffold(
        step = step,
        onBackToWelcome = { step = 0 },
        heroPainter = painterResource(heroRes),
        welcomeActions = {
            WelcomeActions(
                state = accountState,
                phase = signInPhase,
                onSignIn = { app.account.signIn() },
                onCancelSignIn = { app.account.cancelSignIn() },
                onContinue = {
                    if (accountState !is AccountState.SignedIn) app.account.chooseGuest()
                    step = 1
                },
            )
        },
        setupControls = {
            KasaneOnboardingToggle(
                title = "Work offline",
                subtitle = "No requests to YouTube Music; saved music and history stay available",
                checked = prefs.offlineOnly,
                showDivider = false,
            ) { app.settings.update { p -> p.copy(offlineOnly = it) } }

            KasaneOnboardingToggle(
                title = "Cache songs you play",
                subtitle = "Replayed tracks stay available offline",
                checked = prefs.cacheEnabled,
                showDivider = true,
            ) { app.settings.update { p -> p.copy(cacheEnabled = it) } }

            if (prefs.cacheEnabled) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(512, 1024, 2048, 4096).forEach { mb ->
                        KasaneChoiceChip(
                            label = if (mb >= 1024) "${mb / 1024} GB" else "$mb MB",
                            selected = prefs.cacheLimitMb == mb,
                            onClick = { app.settings.update { p -> p.copy(cacheLimitMb = mb) } },
                        )
                    }
                }
            }

            KasaneOnboardingToggle(
                title = "Save release details and covers",
                subtitle = "Release date, genre and official artwork via MusicBrainz",
                checked = prefs.enrichMetadata,
                showDivider = true,
            ) { app.settings.update { p -> p.copy(enrichMetadata = it) } }
        },
        onFinish = {
            app.settings.update { it.copy(onboardingDone = true) }
            onDone()
        },
    )
}

/** Neutral hold while a stored session is validated — the first-run flow must not flash for it. */
@Composable
fun OnboardingSplash() {
    KasaneBrandSplash()
}

@Composable
private fun ColumnScope.WelcomeActions(
    state: AccountState,
    phase: cord.kasane.music.auth.SignInPhase?,
    onSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    onContinue: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.Start, modifier = Modifier.fillMaxWidth()) {
        when (state) {
            AccountState.SigningIn -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    when (phase) {
                        cord.kasane.music.auth.SignInPhase.STARTING -> "Preparing the sign-in window…"
                        cord.kasane.music.auth.SignInPhase.VALIDATING -> "Checking your YouTube Music account…"
                        else -> "Finish sign-in in the YouTube Music window…"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
                TextButton(shape = KasaneButtonShape, onClick = onCancelSignIn, modifier = Modifier.padding(top = 4.dp)) {
                    Text("Cancel")
                }
            }
            else -> {
                Button(
                    onClick = onSignIn,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text("Sign in to YouTube Music")
                }
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = onContinue,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                ) {
                    Text(if (state is AccountState.SignedIn) "Continue" else "Continue as a guest")
                }
                Text(
                    "You can connect or switch accounts anytime in Profile.",
                    style = MaterialTheme.typography.bodySmallMuted,
                    modifier = Modifier.padding(top = 12.dp),
                )
                if (state is AccountState.Unavailable) {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}
