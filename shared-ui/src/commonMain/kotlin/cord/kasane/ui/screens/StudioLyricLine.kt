package cord.kasane.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cord.kasane.music.lyrics.LyricLine
import cord.kasane.music.lyrics.LyricsDocument
import cord.kasane.music.lyrics.LyricsSync
import cord.kasane.music.lyrics.joinedWords
import cord.kasane.studio.components.StudioText
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.ui.components.WordSyncedLyricText
import cord.kasane.ui.theme.KasaneMotion

@Composable
fun StudioLyricLine(
    document: LyricsDocument,
    line: LyricLine,
    isActive: Boolean,
    targetAlpha: Float,
    positionMsState: State<Long>,
    showTranslations: Boolean,
    onSeek: ((Long) -> Unit)?,
    stage: Boolean = false,
) {
    val colors = Studio.colors
    val scaleState = animateFloatAsState(
        targetValue = if (!document.hasTiming || isActive) 1f else 0.96f,
        animationSpec = KasaneMotion.spatialFast(),
        label = "lyricScale",
    )
    val opacity = animateFloatAsState(targetAlpha, KasaneMotion.effectsDefault(), label = "lyricEmphasis")
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
                alpha = opacity.value
                transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0.5f)
            }
            .clip(StudioShapes.round8)
            .clickable(enabled = onSeek != null && document.hasTiming, onClickLabel = "Seek to line") {
                onSeek?.invoke(LyricsSync.seekPosition(line, document.offsetMs))
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val type = if (stage) Studio.type.h1 else Studio.type.h2
        val lineWeight = if (document.hasTiming) FontWeight.Bold else FontWeight.SemiBold
        if (line.words.isNotEmpty() && isActive) {
            WordSyncedLyricText(
                line = line,
                positionMsState = positionMsState,
                offsetMs = document.offsetMs,
                style = type.copy(fontWeight = lineWeight),
            )
        } else {
            StudioText(
                text = line.text.ifBlank { joinedWords(line.words).ifBlank { "♪" } },
                style = type.copy(fontWeight = lineWeight),
                color = if (isActive && document.hasTiming) colors.sung else colors.inkPrimary,
            )
        }
        if (showTranslations) {
            line.romanizedText?.let { StudioText(it, style = Studio.type.small.copy(color = Studio.colors.inkSecondary)) }
            line.translatedText?.let { StudioText(it, style = Studio.type.body.copy(color = Studio.colors.inkSecondary)) }
        }
    }
}
