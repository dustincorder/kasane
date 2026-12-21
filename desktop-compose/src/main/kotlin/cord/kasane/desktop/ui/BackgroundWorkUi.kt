package cord.kasane.desktop.ui

import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.compat.Icon

import cord.kasane.studio.compat.Text

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import cord.kasane.studio.compat.AlertDialog
import cord.kasane.studio.compat.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.music.backgroundwork.BackgroundWorkBus
import cord.kasane.music.backgroundwork.BackgroundWorkState
import cord.kasane.ui.components.BackgroundWorkContent
import cord.kasane.ui.components.formatBackgroundWorkSummary

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun BackgroundWorkChip(bus: BackgroundWorkBus) {
    val state by bus.state.collectAsState()
    if (state.idle) return
    var details by remember { mutableStateOf(false) }
    BoxWithConstraints {
    if (maxWidth < 112.dp) {
        androidx.compose.foundation.TooltipArea(tooltip = {
            cord.kasane.studio.compat.Surface { Text(workSummary(state)) }
        }) {
            cord.kasane.studio.compat.IconButton(onClick = { details = true }, modifier = Modifier.size(32.dp)) {
                Icon(KasaneIcons.GraphicEq, workSummary(state), Modifier.size(16.dp))
            }
        }
    } else TextButton(shape = KasaneButtonShape, onClick = { details = true }, modifier = Modifier.heightIn(max = 36.dp)) {
        StudioIcon(KasaneIcons.GraphicEq, Studio.colors.inkSecondary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        StudioText(
            workSummary(state),
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            color = Studio.colors.inkSecondary,
            style = Studio.type.label,
        )
    }
    }
    if (details) BackgroundWorkDialog(state) { details = false }
}

internal fun workSummary(s: BackgroundWorkState): String = formatBackgroundWorkSummary(s)

@Composable
internal fun BackgroundWorkDialog(state: BackgroundWorkState, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { StudioButton("Close", onDismiss, kind = StudioButtonKind.Quiet) },
        title = { Text("Background activity", style = Studio.type.h2) },
        text = {
            BackgroundWorkContent(
                state = state,
                pauseHint = "Resumes automatically when CPU load drops and AC power is connected",
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            )
        },
        containerColor = Studio.colors.raised,
    )
}
