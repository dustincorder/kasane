package cord.kasane.music.provider

import cord.kasane.music.model.CatalogItem

data class TrackLinks(val artist: CatalogItem? = null, val album: CatalogItem? = null,
    val artists: List<CatalogItem> = listOfNotNull(artist))
