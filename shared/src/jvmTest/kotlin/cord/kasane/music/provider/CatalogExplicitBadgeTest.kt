package cord.kasane.music.provider

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertTrue

class CatalogExplicitBadgeTest {

    private fun loadFixture(name: String): JsonObject {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("captured/$name")) {
            "Missing fixture captured/$name"
        }
        val text = stream.bufferedReader().use { it.readText() }
        return Json.parseToJsonElement(text) as JsonObject
    }

    @Test fun albumApollinariyaContainsExplicitTracks() {
        val page = CatalogJsonParser.page(loadFixture("album_apollinariya_guest.json"))
        assertTrue(page.tracks.isNotEmpty(), "Expected album tracks")
        assertTrue(page.tracks.any { it.isExplicit }, "Expected at least one explicit track in album_apollinariya_guest.json")
    }

    @Test fun artistElektroslabostContainsExplicitItems() {
        val page = CatalogJsonParser.page(loadFixture("artist_elektroslabost_guest.json"))
        val items = page.shelves.flatMap { it.items }
        assertTrue(items.isNotEmpty(), "Expected artist items")
        assertTrue(items.any { it.isExplicit }, "Expected at least one explicit item in artist_elektroslabost_guest.json")
    }

    @Test fun radioMonsterContainsBothExplicitAndNonExplicitTracks() {
        val radio = CatalogJsonParser.radio(loadFixture("next_radio_monster_guest.json"))
        assertTrue(radio.tracks.any { it.isExplicit }, "Expected at least one explicit track in next_radio_monster_guest.json")
        assertTrue(radio.tracks.any { !it.isExplicit }, "Expected at least one non-explicit track in next_radio_monster_guest.json")
    }

    @Test fun albumKiraIntroductionHasNoExplicitTracks() {
        val page = CatalogJsonParser.page(loadFixture("album_kira_introduction_guest.json"))
        assertTrue(page.tracks.isNotEmpty(), "Expected album tracks")
        assertTrue(page.tracks.all { !it.isExplicit }, "Expected no explicit tracks in album_kira_introduction_guest.json")
    }
}
