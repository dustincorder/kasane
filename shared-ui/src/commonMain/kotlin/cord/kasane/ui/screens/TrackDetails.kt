package cord.kasane.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.Track
import cord.kasane.music.presentation.Availability
import cord.kasane.music.presentation.TrackFacts
import cord.kasane.studio.components.StudioCaption
import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.components.StudioGroup
import cord.kasane.studio.components.StudioText
import cord.kasane.studio.theme.Studio
import cord.kasane.ui.components.formatDuration

/** Musical facts for a track. The client supplies analysis already present on this device. */
@Composable
fun TrackDetails(
    track: Track,
    facts: TrackFacts,
    modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit,
) {
    val availability = when (facts.availability) {
        Availability.LocalFile -> "Local file"
        Availability.SavedOnDevice -> "Saved on this device"
        Availability.Saving -> "Saving for offline playback"
        Availability.SaveFailed -> "Offline save failed"
        Availability.Online -> "Available online"
    }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            artwork()
            Column(Modifier.weight(1f)) {
                StudioText(track.title, style = Studio.type.title, maxLines = 2)
                if (track.artist.isNotBlank()) StudioCaption(track.artist, maxLines = 1)
            }
        }
        StudioGroup(pad = 0.dp) {
            facts.album?.let { FactRow("Album", it); StudioDivider(inset = 16.dp) }
            facts.releaseYear?.let { FactRow("Released", it); StudioDivider(inset = 16.dp) }
            facts.lengthSeconds?.let { FactRow("Length", formatDuration(it.toDouble())); StudioDivider(inset = 16.dp) }
            FactRow("Tempo", facts.tempoBpm?.let { "$it BPM" } ?: "Unavailable")
            StudioDivider(inset = 16.dp)
            FactRow("Key", facts.key ?: "Unavailable")
            StudioDivider(inset = 16.dp)
            FactRow("Availability", availability)
        }
    }
}

@Composable
private fun FactRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StudioText(label, Modifier.weight(1f), Studio.type.label)
        StudioText(value, Modifier.weight(2f), Studio.type.body, Studio.colors.inkSecondary, textAlign = TextAlign.End)
    }
}
