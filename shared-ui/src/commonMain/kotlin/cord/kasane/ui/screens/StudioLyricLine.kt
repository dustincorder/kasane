package cord.kasane.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cord.kasane.music.lyrics.LyricBackgroundVocals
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
    val displayLine = remember(line) { LyricBackgroundVocals.splitLine(line) }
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
                onSeek?.invoke(LyricsSync.seekPosition(displayLine, document.offsetMs))
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val mainType = when {
            displayLine.isBackground -> if (stage) Studio.type.title else Studio.type.body
            stage -> Studio.type.h1
            else -> Studio.type.h2
        }
        val mainWeight = when {
            displayLine.isBackground -> FontWeight.Normal
            document.hasTiming -> FontWeight.Bold
            else -> FontWeight.SemiBold
        }
        val mainStyle = mainType.copy(fontWeight = mainWeight)
        if (displayLine.words.isNotEmpty() && isActive) {
            WordSyncedLyricText(
                line = displayLine,
                positionMsState = positionMsState,
                offsetMs = document.offsetMs,
                style = mainStyle,
                modifier = if (displayLine.isBackground) Modifier.graphicsLayer { alpha = 0.80f } else Modifier,
            )
        } else {
            val mainColor = when {
                displayLine.isBackground && isActive && document.hasTiming -> colors.sung.copy(alpha = 0.82f)
                displayLine.isBackground -> colors.inkSecondary
                isActive && document.hasTiming -> colors.sung
                else -> colors.inkPrimary
            }
            StudioText(
                text = displayLine.text.ifBlank { joinedWords(displayLine.words).ifBlank { "♪" } },
                style = mainStyle,
                color = mainColor,
            )
        }
        val hasBackground = !displayLine.backgroundText.isNullOrBlank() || displayLine.backgroundWords.isNotEmpty()
        if (hasBackground) {
            val bgStyle = (if (stage) Studio.type.title else Studio.type.body).copy(fontWeight = FontWeight.Normal)
            if (displayLine.backgroundWords.isNotEmpty() && isActive) {
                WordSyncedLyricText(
                    line = displayLine,
                    words = displayLine.backgroundWords,
                    positionMsState = positionMsState,
                    offsetMs = document.offsetMs,
                    style = bgStyle,
                    modifier = Modifier.padding(top = 2.dp).graphicsLayer { alpha = 0.78f },
                )
            } else {
                val bgText = displayLine.backgroundText?.takeIf { it.isNotBlank() }
                    ?: joinedWords(displayLine.backgroundWords)
                StudioText(
                    text = bgText,
                    style = bgStyle,
                    color = if (isActive && document.hasTiming) {
                        colors.sung.copy(alpha = 0.78f)
                    } else {
                        colors.inkSecondary.copy(alpha = 0.85f)
                    },
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (showTranslations) {
            displayLine.romanizedText?.let { StudioText(it, style = Studio.type.small.copy(color = Studio.colors.inkSecondary)) }
            displayLine.translatedText?.let { StudioText(it, style = Studio.type.body.copy(color = Studio.colors.inkSecondary)) }
        }
    }
}
