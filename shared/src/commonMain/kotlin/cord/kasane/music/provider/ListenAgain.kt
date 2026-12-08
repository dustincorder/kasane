package cord.kasane.music.provider

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogPage
import cord.kasane.music.model.CatalogShelf

/**
 * "Listen again" built from the signed-in account's own YouTube Music history (FEmusic_history), newest
 * first. The web Home feed does not carry the app's opening cover grid, so this is how Kasane leads Home
 * with what the account actually played, on every device, instead of with this device's local counters.
 */
object ListenAgain {
    const val TITLE = "Listen again"
    const val SIZE = 16

    fun isListenAgain(shelf: CatalogShelf) = shelf.title.equals(TITLE, ignoreCase = true)

    /** The most recent distinct songs of [history]; null when the account has too little history to be worth a shelf. */
    fun fromHistory(history: CatalogPage?, size: Int = SIZE, minimum: Int = 3): CatalogShelf? {
        val items = history?.shelves.orEmpty().flatMap { it.items }
            .filter { it.kind == CatalogKind.SONG }
            .distinctBy(CatalogItem::id).take(size)
        return items.takeIf { it.size >= minimum }?.let { CatalogShelf(TITLE, it) }
    }
}
