package cord.kasane.music

import androidx.compose.ui.Modifier

import cord.kasane.studio.components.studioSurface
import androidx.compose.foundation.layout.Box

import cord.kasane.studio.theme.Studio

import androidx.compose.ui.test.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import cord.kasane.music.auth.AccountState
import cord.kasane.music.home.HomeComposer
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.Track
import cord.kasane.music.playback.PlaybackUiState
import cord.kasane.music.settings.AccentSource
import cord.kasane.music.settings.ThemeMode
import cord.kasane.music.ui.*
import cord.kasane.music.ui.components.QueueContent
import cord.kasane.ui.theme.FallbackSeed
import cord.kasane.music.ui.theme.KasaneTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Renders the main screens with awkward real-world data (duplicates, empty states) to catch runtime layout crashes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ScreensSmokeTest {
    @get:Rule val compose = createComposeRule()
    private fun t(i: Int) = Track("id$i", "Track $i", "Artist ${i % 3}", durationSeconds = 200.0)
    private val actions = HomeActions({}, { _, _ -> }, {}, {}, {}, {}, {}, {})

    @Test fun homeRendersEverySectionKindAndScrolls() {
        val sections = HomeComposer.build(
            remote = listOf(
                cord.kasane.music.model.CatalogShelf("Quick picks", (1..9).map { CatalogItem("id$it", CatalogKind.SONG, "Track $it", "Artist") }),
                cord.kasane.music.model.CatalogShelf("Mixed for you", listOf(CatalogItem("p1", CatalogKind.PLAYLIST, "Mix"), CatalogItem("p2", CatalogKind.PLAYLIST, "Mix 2"), CatalogItem("a1", CatalogKind.ALBUM, "Album"))),
                cord.kasane.music.model.CatalogShelf("Artists", listOf(CatalogItem("u1", CatalogKind.ARTIST, "A"), CatalogItem("u2", CatalogKind.ARTIST, "B"))),
                cord.kasane.music.model.CatalogShelf("Videos", listOf(CatalogItem("v1", CatalogKind.VIDEO, "V1"), CatalogItem("v2", CatalogKind.VIDEO, "V2")))),
            saved = listOf(t(50), t(51)), offlineOnly = false)
        compose.setContent { KasaneTheme(dynamicColor = false) { Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) { HomeScreen(sections, false, false, null, false, "id2", actions) } } }
        compose.onNodeWithText("Quick picks").assertExists()
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
    }

    @Test fun homeEmptyLoadingAndErrorStatesRender() {
        var state by androidx.compose.runtime.mutableStateOf(0)
        compose.setContent {
            KasaneTheme(dynamicColor = false) { Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
                HomeScreen(emptyList(), loading = state == 0, refreshing = false, error = if (state == 1) "Network unavailable" else null,
                    offlineOnly = state == 2, currentTrackId = null, actions = actions)
            } }
        }
        compose.onNodeWithContentDescription("Loading Home").assertExists()
        state = 1; compose.waitForIdle(); compose.onNodeWithText("Home couldn't load").assertExists()
        state = 2; compose.waitForIdle(); compose.onNodeWithText("Nothing saved yet").assertExists()
        state = 3; compose.waitForIdle(); compose.onNodeWithText("Start listening").assertExists()
    }

    @Test fun queueWithDuplicateEntriesDoesNotCrash() {
        val queue = listOf(t(1), t(2), t(2), t(3))
        compose.setContent { KasaneTheme(dynamicColor = false) { Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            QueueContent(PlaybackUiState(currentTrack = queue[1], queue = queue, queueIndex = 1, upcomingOrder = listOf(2, 3)), {}, { _, _ -> }, {})
        } } }
        compose.onNodeWithText("Up next").assertExists()
    }

    @Test fun settingsRootListsEveryCategoryAndOpensThem() {
        var opened: SettingsDestination? = null
        compose.setContent { KasaneTheme(dynamicColor = false) { Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            SettingsRoot(null, "Dark · automatic accent", "21 songs saved · 340 MB", {}, { opened = it })
        } } }
        listOf("Account", "Appearance", "Playback", "Sound", "Personalization", "Downloads & storage", "Devices", "Integrations", "Data & privacy", "Network", "About").forEach {
            compose.onNodeWithText(it).assertExists()
        }
        compose.onNodeWithText("Guest").assertExists()
        compose.onNodeWithText("Appearance").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(SettingsDestination.Appearance, opened)
    }

    @Test fun settingsSearchFindsASettingAndOpensItsTopic() {
        var opened: SettingsDestination? = null
        compose.setContent { KasaneTheme(dynamicColor = false) { Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            SettingsRoot(null, "Dark", "0 songs", {}, { opened = it })
        } } }
        compose.onNode(hasSetTextAction()).performTextInput("equal")
        compose.waitForIdle()
        compose.onNodeWithText("Equalizer").assertExists()
        compose.onNodeWithText("Appearance").assertDoesNotExist()
        compose.onNodeWithText("Equalizer").performClick()
        org.junit.Assert.assertEquals(SettingsDestination.Sound, opened)
        compose.onNode(hasSetTextAction()).performTextInput(" zzzz")
        compose.waitForIdle()
        compose.onNodeWithText("No settings match", substring = true).assertExists()
    }

    @Test fun onboardingShowsGuestPath() {
        var guest = false
        val settings = cord.kasane.music.settings.AppSettings(
            androidx.test.core.app.ApplicationProvider.getApplicationContext())
        compose.setContent { KasaneTheme(dynamicColor = false) { Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            OnboardingScreen(AccountState.Guest, settings, onSignIn = {}, onDone = { guest = true })
        } } }
        compose.onNodeWithText("Kasane").assertExists()
        compose.onNodeWithText("Sign in to YouTube Music").assertExists()
        compose.onNodeWithText("Continue as a guest").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Set up Kasane").assertExists()
        compose.onNodeWithText("Cache songs you play").assertExists()
        compose.runOnIdle { settings.setCacheEnabled(true) }
        compose.onNodeWithText("Cache limit").assertExists()
        compose.onNodeWithText("512 MB").performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(512, settings.cacheLimitMb.value) }
        compose.onNodeWithText("Start listening").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertTrue(guest)
    }

    @Test fun profileShowsGuestState() {
        compose.setContent { KasaneTheme(dynamicColor = false) { Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            ProfileScreen(AccountState.Guest, false, {}, {}, {}, {}, {}, {}, {}, {}, {})
        } } }
        compose.onNodeWithText("Listening as a guest").assertExists()
        compose.onNodeWithText("Sign in to YouTube Music").assertExists()
    }

    @Test fun profileShowsSignedInState() {
        compose.setContent { KasaneTheme(dynamicColor = false) { Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            ProfileScreen(AccountState.SignedIn(cord.kasane.music.auth.AccountIdentity("Kasane Listener", null, "UCx")), true, {}, {}, {}, {}, {}, {}, {}, {}, {})
        } } }
        compose.onNodeWithText("Kasane Listener").assertExists()
        compose.onNodeWithText("Downloaded music").assertExists()
        compose.onNodeWithText("Kasane Connect").assertExists()
    }

    @Config(qualifiers = "w412dp-h915dp")
    @Test fun playlistLongPressOnHomeAndLibraryOpensCollectionContextMenu() {
        var savedId: String? = null
        val collectionActions = cord.kasane.music.ui.components.CollectionActions(
            offlineOnly = false,
            play = {},
            shuffle = {},
            playNext = {},
            addToQueue = {},
            startRadio = {},
            saveOffline = { savedId = it.id },
        )
        val sections = HomeComposer.build(
            remote = listOf(
                cord.kasane.music.model.CatalogShelf(
                    "Featured playlists",
                    listOf(
                        CatalogItem("VLPLtest1", CatalogKind.PLAYLIST, "Evening Synth", "Kasane"),
                        CatalogItem("MPREb_test2", CatalogKind.ALBUM, "Night Drive LP", "Artist"),
                    ),
                ),
            ),
            saved = emptyList(), offlineOnly = false,
        )
        compose.setContent {
            KasaneTheme(dynamicColor = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    cord.kasane.music.ui.components.LocalCollectionActions provides collectionActions,
                ) {
                    Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) { HomeScreen(sections, false, false, null, false, null, actions) }
                }
            }
        }
        compose.onNodeWithText("Evening Synth").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Play").assertExists()
        compose.onNodeWithText("Shuffle").assertExists()
        compose.onNodeWithText("Play next").assertExists()
        compose.onNodeWithText("Add to queue").assertExists()
        compose.onNodeWithText("Share").assertExists()
        compose.onNodeWithText("Save offline").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        org.junit.Assert.assertEquals("VLPLtest1", savedId)
    }
}
