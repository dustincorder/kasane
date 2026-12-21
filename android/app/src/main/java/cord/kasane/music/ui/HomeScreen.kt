package cord.kasane.music.ui

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.Track

class HomeActions(
    val playTrack: (Track) -> Unit,
    val playList: (List<Track>, Int) -> Unit,
    val startRadio: (Track) -> Unit,
    val open: (CatalogItem) -> Unit,
    val openSearch: () -> Unit,
    val openProfile: () -> Unit,
    val openSaved: () -> Unit,
    val refresh: () -> Unit,
    val openShelf: (title: String, browseId: String) -> Unit = { _, _ -> },
    val goOnline: (() -> Unit)? = null,
)
