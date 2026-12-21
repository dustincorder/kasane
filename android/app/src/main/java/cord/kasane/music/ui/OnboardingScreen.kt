package cord.kasane.music.ui

import cord.kasane.studio.components.StudioText

import cord.kasane.studio.theme.Studio

import cord.kasane.ui.components.KasaneButton as Button

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import cord.kasane.studio.compat.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cord.kasane.music.R
import cord.kasane.music.auth.AccountState
import cord.kasane.music.settings.AppSettings
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.components.KasaneBrandSplash
import cord.kasane.ui.components.KasaneChoiceChip
import cord.kasane.ui.components.KasaneOnboardingScaffold
import cord.kasane.ui.components.KasaneOnboardingToggle
import cord.kasane.ui.theme.*

/**
 * First-run flow: welcome (sign-in or guest, paired with channel-matched Kasane Teto art:
 * red Teto on main/stable, blue Teto on `nightlyRelease` via `src/nightly/res`) →
 * dedicated setup screen (offline mode, autocache + limit, Wi-Fi downloads, metadata, history).
 */
@Composable
fun OnboardingScreen(
    state: AccountState,
    settings: AppSettings,
    signInPhase: cord.kasane.music.auth.SignInPhase? = null,
    onSignIn: () -> Unit,
    onDone: () -> Unit,
) {
    var step by remember { mutableIntStateOf(0) }
    val cacheOn by settings.cacheEnabled.collectAsState()
    val cacheLimit by settings.cacheLimitMb.collectAsState()
    val wifiOnly by settings.wifiOnlyDownloads.collectAsState()
    val enrich by settings.enrichMetadata.collectAsState()
    val offlineOnly by settings.offlineOnly.collectAsState()
    val signedIn = state is AccountState.SignedIn
    val historyOn by (if (signedIn) settings.saveListeningHistory else settings.guestSaveHistory).collectAsState()

    KasaneOnboardingScaffold(
        step = step,
        onBackToWelcome = { step = 0 },
        heroPainter = painterResource(R.drawable.onboarding_teto),
        modifier = Modifier.systemBarsPadding(),
        welcomeActions = {
            WelcomeStepActions(
                state = state,
                phase = signInPhase,
                onSignIn = onSignIn,
                onContinue = {
                    if (state !is AccountState.SignedIn) {
                        settings.setSessionMode(cord.kasane.music.auth.SessionMode.GUEST)
                    }
                    step = 1
                },
            )
        },
        setupControls = {
            KasaneOnboardingToggle(
                title = "Work offline",
                subtitle = "No requests to YouTube Music; saved music and history stay available",
                checked = offlineOnly,
                showDivider = false,
                onChange = settings::setOfflineOnly,
            )
            KasaneOnboardingToggle(
                title = "Cache songs you play",
                subtitle = "Replayed tracks stay available offline",
                checked = cacheOn,
                showDivider = true,
                onChange = settings::setCacheEnabled,
            )
            if (cacheOn) {
                val limits = listOf(512, 1024, 2048, 4096)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    limits.forEach { mb ->
                        KasaneChoiceChip(
                            label = if (mb >= 1024) "${mb / 1024} GB" else "$mb MB",
                            selected = cacheLimit == mb,
                            onClick = { settings.setCacheLimitMb(mb) },
                        )
                    }
                }
            }
            KasaneOnboardingToggle(
                title = "Download over Wi-Fi only",
                subtitle = "Mobile data is never used for saving music",
                checked = wifiOnly,
                showDivider = true,
                onChange = settings::setWifiOnlyDownloads,
            )
            KasaneOnboardingToggle(
                title = "Save release details and covers",
                subtitle = "Release date, genre and official artwork via MusicBrainz",
                checked = enrich,
                showDivider = true,
                onChange = settings::setEnrichMetadata,
            )
            KasaneOnboardingToggle(
                title = "Save listening history",
                subtitle = if (signedIn) "Feeds History and Home picks" else "Guests keep history off unless they opt in",
                checked = historyOn,
                showDivider = true,
            ) {
                if (signedIn) settings.setSaveListeningHistory(it) else settings.setGuestSaveHistory(it)
            }
        },
        onFinish = onDone,
    )
}

@Composable
private fun ColumnScope.WelcomeStepActions(
    state: AccountState,
    phase: cord.kasane.music.auth.SignInPhase?,
    onSignIn: () -> Unit,
    onContinue: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.Start, modifier = Modifier.fillMaxWidth()) {
        when (state) {
            AccountState.SigningIn -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                StudioText(
                    when (phase) {
                        cord.kasane.music.auth.SignInPhase.STARTING -> "Preparing the sign-in window…"
                        cord.kasane.music.auth.SignInPhase.VALIDATING -> "Checking your YouTube Music account…"
                        else -> "Finish sign-in in the YouTube Music window…"
                    },
                    style = Studio.type.small,
                    color = Studio.colors.inkSecondary,
                    modifier = Modifier.padding(top = 12.dp),
                )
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
                StudioText(
                    "You can connect or switch accounts anytime in Profile.",
                    style = Studio.type.small.copy(color = Studio.colors.inkSecondary),
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

/** Neutral hold while a stored session is validated — onboarding must not flash for a valid session. */
@Composable
fun OnboardingSplash() {
    KasaneBrandSplash()
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
fun OnboardingPreview() {
    KasaneTheme(dynamicColor = false) {
        KasaneOnboardingScaffold(
            step = 0,
            onBackToWelcome = null,
            heroPainter = painterResource(R.drawable.onboarding_teto),
            welcomeActions = { WelcomeStepActions(AccountState.Guest, null, {}, {}) },
            setupControls = {},
            onFinish = {},
        )
    }
}
