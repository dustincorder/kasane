package cord.kasane.music.provider

import cord.kasane.music.model.Track

/** A radio tuner filter chip returned by YouTube Music `next` (`All`, `Familiar`, `Discover`, etc.). */
data class RadioChip(
    val label: String,
    val playlistId: String,
    val params: String,
    val selected: Boolean = false,
)

data class RadioPage(
    val tracks: List<Track>,
    val continuation: String?,
    val chips: List<RadioChip> = emptyList(),
)
