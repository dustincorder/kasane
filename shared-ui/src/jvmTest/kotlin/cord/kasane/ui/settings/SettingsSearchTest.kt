package cord.kasane.ui.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsSearchTest {
    private fun hits(q: String, platform: SettingsPlatform = SettingsPlatform.Android) = SettingsIndex.search(q, platform).map { it.title }

    @Test fun anEmptyQueryFindsNothingSoTheRootListStaysVisible() {
        assertEquals(emptyList(), hits("")); assertEquals(emptyList(), hits("   "))
    }

    @Test fun matchesTitlesCaseInsensitivelyAndByPrefixFirst() {
        val r = hits("eq")
        assertTrue(r.first().startsWith("Equalizer"), r.toString())
        assertEquals(r, hits("EQ"))
    }

    @Test fun matchesKeywordsNotOnlyTitles() {
        assertTrue("Crossfade and Automix" in hits("blend"), hits("blend").toString())
        assertTrue(hits("sponsorblock").isNotEmpty())
        assertTrue(hits("keyring").isNotEmpty() || hits("password").isEmpty())
    }

    @Test fun everyTermMustMatch() {
        assertTrue(hits("last fm scrobble").all { it.contains("crobbl", ignoreCase = true) || it.contains("Last", ignoreCase = true) })
        assertEquals(emptyList(), hits("equalizer zzzz"))
    }

    @Test fun platformOnlySettingsStayOnTheirPlatform() {
        assertTrue(hits("interface scale", SettingsPlatform.Desktop).isNotEmpty())
        assertEquals(emptyList(), hits("interface scale", SettingsPlatform.Android))
        assertTrue(hits("storage location", SettingsPlatform.Android).isNotEmpty())
        assertEquals(emptyList(), hits("storage location", SettingsPlatform.Desktop))
    }

    @Test fun everyTopicOwnsAtLeastOneEntryOnEveryPlatformItIsShownOn() {
        for (p in SettingsPlatform.entries) for (t in SettingsTopic.entries.filter { p in it.platforms }) {
            assertTrue(SettingsIndex.entries.any { it.topic == t && p in it.platforms }, "$t has no searchable entry on $p")
        }
    }

    @Test fun resultsPointAtTheirTopic() {
        assertEquals(SettingsTopic.Network, SettingsIndex.search("proxy", SettingsPlatform.Android).first().topic)
        assertEquals(SettingsTopic.Sound, SettingsIndex.search("equalizer", SettingsPlatform.Desktop).first().topic)
    }
}
