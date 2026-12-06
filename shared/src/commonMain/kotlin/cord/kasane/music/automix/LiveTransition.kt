package cord.kasane.music.automix

import cord.kasane.music.model.Track

/** Live playback fact; independent of saved plans/history and of screen animations. */
data class LiveTransition(val outgoing: Track, val incoming: Track, val progress: Float)
