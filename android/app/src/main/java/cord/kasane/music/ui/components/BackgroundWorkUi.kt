package cord.kasane.music.ui.components
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cord.kasane.music.backgroundwork.BackgroundWorkBus
import cord.kasane.music.backgroundwork.BackgroundWorkState
import cord.kasane.ui.components.BackgroundWorkContent
import cord.kasane.ui.components.formatBackgroundWorkSummary

@Composable
fun BackgroundWorkChip(bus: BackgroundWorkBus) {
    val state by bus.state.collectAsState()
    if (state.idle) return
    var details by remember { mutableStateOf(false) }
    TextButton(shape = KasaneButtonShape, onClick = { details = true }, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(KasaneIcons.GraphicEq, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(
            formatBackgroundWorkSummary(state),
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
        )
    }
    if (details) BackgroundWorkSheet(state) { details = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackgroundWorkSheet(state: BackgroundWorkState, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text("Background activity", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            BackgroundWorkContent(
                state = state,
                pauseHint = "Resumes automatically when the device is in the foreground and not in Battery Saver",
            )
        }
    }
}
