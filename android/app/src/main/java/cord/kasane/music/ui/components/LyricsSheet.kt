package cord.kasane.music.ui.components

import cord.kasane.studio.components.StudioTextField

import cord.kasane.studio.components.StudioSheet

import cord.kasane.studio.brand.StudioSpinner

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.brand.StudioSpinner
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind
import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import cord.kasane.ui.theme.KasaneMotion
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.music.lyrics.LyricLine
import cord.kasane.music.lyrics.LyricsCandidate
import cord.kasane.music.lyrics.LyricsContentRating
import cord.kasane.music.lyrics.LyricsDocument
import cord.kasane.music.lyrics.LyricsRepository
import cord.kasane.music.lyrics.LyricsSync
import cord.kasane.music.lyrics.durationLabel
import cord.kasane.music.lyrics.syncLabel
import cord.kasane.music.model.Track
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.components.KasaneEmptyState
import cord.kasane.ui.components.rememberSmoothLyricPositionMs
import cord.kasane.ui.theme.*
import kotlinx.coroutines.launch

sealed interface LyricsState {
    data object Loading : LyricsState
    /** Every provider answered empty — the track genuinely has no lyrics. */
    data object Absent : LyricsState
    /** Providers could not be reached — an error, not "no lyrics". */
    data object Unavailable : LyricsState
    data class Ready(val document: LyricsDocument) : LyricsState
}

/**
 * Synced-lyrics sheet — the Android counterpart of the desktop LyricsPanel: scrolls to the
 * active line, highlights the active word, tap a line to seek, ±250 ms offset correction, a
 * translation toggle, and a Sources view with a manual search and text previews.
 */
@Composable
fun LyricsSheet(
    track: Track,
    state: LyricsState,
    positionMs: Long,
    lyrics: LyricsRepository,
    onDismiss: () -> Unit,
    onSeek: (Long) -> Unit = {},
    onSourceChosen: (LyricsCandidate, LyricsDocument?) -> Unit = { _, _ -> },
    /** Leading-silence of the playing file — folded into the sync offset (music-video intros). */
    introOffsetMs: Long = 0,
    isPlaying: Boolean = true,
    offlineOnly: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var sourcesOpen by remember(track.id) { mutableStateOf(false) }
    var sources by remember(track.id) { mutableStateOf<List<Pair<LyricsCandidate, LyricsDocument?>>>(emptyList()) }
    var sourcesLoading by remember(track.id) { mutableStateOf(false) }
    // Manual search fields — seeded from the track every time the view opens.
    var searchTitle by remember(track.id) { mutableStateOf("") }
    var searchArtist by remember(track.id) { mutableStateOf("") }
    // Translation lines are hidden until the user asks for them (LyricsDocument.showTranslations).
    var showTranslations by remember(track.id) { mutableStateOf(false) }

    val effectiveIntroMs = if (track.needsVideoMargin) introOffsetMs else 0L
    var userOffsetDeltaMs by remember(track.id) { mutableStateOf(0L) }
    val ready = (state as? LyricsState.Ready)?.let { r ->
        val totalOffset = r.document.offsetMs + effectiveIntroMs + userOffsetDeltaMs
        if (totalOffset == r.document.offsetMs) r
        else r.copy(document = r.document.copy(offsetMs = totalOffset))
    }
    val hasTranslations = ready != null && ready.document.lines.any {
        it.translatedText != null || it.romanizedText != null
    }
    fun nudgeOffset(deltaMs: Long) {
        userOffsetDeltaMs += deltaMs
        scope.launch { lyrics.adjustOffset(track.id, deltaMs) }
    }

    fun reloadSources() {
        sourcesLoading = true
        scope.launch {
            sources = runCatching { lyrics.candidatesFor(track, searchTitle.trim(), searchArtist.trim()) }
                .getOrDefault(emptyList())
            sourcesLoading = false
        }
    }

    StudioSheet(onDismiss = onDismiss, // Lyrics are a reading surface — open expanded, never collapsed halfway.
        containerColor = Studio.colors.raised) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    StudioText("Lyrics", style = Studio.type.label, color = Studio.colors.inkSecondary)
                    StudioText(track.title, style = Studio.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (hasTranslations) {
                    StudioIconButton(KasaneIcons.Translate, "Show translations", { showTranslations = !showTranslations }, modifier = Modifier.size(36.dp), tint = if (showTranslations) Studio.colors.inkPrimary
                                else Studio.colors.inkSecondary)
                }
                StudioButton("Sources", {
                        sourcesOpen = !sourcesOpen
                        if (sourcesOpen) {
                            searchTitle = track.title; searchArtist = track.artist
                            if (!sourcesLoading) reloadSources()
                        }
                    }, kind = StudioButtonKind.Quiet)
            }
            StudioDivider()
            when {
                // The Sources view takes over the sheet body — on a phone there is no
                // room to show it above the lyrics list like the desktop panel does.
                sourcesOpen -> SourcesView(
                    sources = sources,
                    loading = sourcesLoading,
                    current = ready?.document,
                    searchTitle = searchTitle, onTitleChange = { searchTitle = it },
                    searchArtist = searchArtist, onArtistChange = { searchArtist = it },
                    onSearch = ::reloadSources,
                    onChoose = { candidate, doc ->
                        scope.launch {
                            lyrics.choose(track.id, candidate)
                            sourcesOpen = false
                            onSourceChosen(candidate, doc)
                        }
                    },
                )
                state is LyricsState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    StudioSpinner(Studio.colors.sung, Modifier.size(28.dp))
                }
                state is LyricsState.Absent -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    KasaneEmptyState(
                        icon = KasaneIcons.MusicNote,
                        title = "No lyrics for this song",
                        subtitle = "Playback is not affected.",
                        actionLabel = "Search other sources",
                        onAction = {
                            sourcesOpen = true
                            searchTitle = track.title; searchArtist = track.artist
                            if (!sourcesLoading) reloadSources()
                        },
                        compact = true,
                    )
                }
                state is LyricsState.Unavailable -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    KasaneEmptyState(
                        icon = KasaneIcons.MusicNote,
                        title = if (offlineOnly) "No lyrics saved for this song" else "Lyrics could not be loaded",
                        subtitle = if (offlineOnly) "Turn off Offline Only to search for lyrics." else "Check your connection and reopen this panel to retry.",
                        compact = true,
                    )
                }
                state is LyricsState.Ready -> {
                    val doc = ready?.document ?: state.document
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        SyncedLyricsList(
                            doc, positionMs,
                            isPlaying = isPlaying,
                            showTranslations = doc.showTranslations || showTranslations,
                            onSeek = onSeek,
                        )
                    }
                    if (doc.hasTiming) {
                        StudioDivider()
                        LyricsSyncBar(
                            offsetMs = state.document.offsetMs + userOffsetDeltaMs,
                            onNudge = ::nudgeOffset,
                            onReset = {
                                val total = state.document.offsetMs + userOffsetDeltaMs
                                if (total != 0L) nudgeOffset(-total)
                            },
                        )
                    }
                }
                else -> {}
            }
        }
    }
}

/** Candidate list plus the manual search — technical detail lives here, not in the main lyrics view. */
@Composable
private fun SourcesView(
    sources: List<Pair<LyricsCandidate, LyricsDocument?>>,
    loading: Boolean,
    current: LyricsDocument?,
    searchTitle: String, onTitleChange: (String) -> Unit,
    searchArtist: String, onArtistChange: (String) -> Unit,
    onSearch: () -> Unit,
    onChoose: (LyricsCandidate, LyricsDocument?) -> Unit,
) {
    var previewKey by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Manual search: title + artist edits, album/duration still come from the track.
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioTextField(searchTitle, onTitleChange, "Title", modifier = Modifier.fillMaxWidth())
                StudioTextField(searchArtist, onArtistChange, "Artist", modifier = Modifier.fillMaxWidth())
            }
            StudioIconButton(KasaneIcons.Search, "Search lyrics sources", onSearch, modifier = Modifier.size(36.dp), tint = Studio.colors.inkSecondary, enabled = !loading)
        }
        if (loading) {
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioSpinner(Studio.colors.sung, Modifier.size(16.dp))
                StudioText("Checking sources…", style = Studio.type.small.copy(color = Studio.colors.inkSecondary))
            }
        } else if (sources.isEmpty()) {
            StudioText("No sources found — try editing the search.", style = Studio.type.small.copy(color = Studio.colors.inkSecondary),
                modifier = Modifier.padding(vertical = 6.dp))
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(sources, key = { i, (c, _) -> "$i|${c.providerId}|${c.sourceRef}" }) { i, (candidate, doc) ->
                    SourceRow(
                        candidate = candidate, doc = doc,
                        isCurrent = current != null && current.providerId == candidate.providerId
                            && current.sourceRef == candidate.sourceRef,
                        expanded = previewKey == "$i",
                        onToggle = { previewKey = if (previewKey == "$i") null else "$i" },
                        onChoose = { onChoose(candidate, doc) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceRow(
    candidate: LyricsCandidate,
    doc: LyricsDocument?,
    isCurrent: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onChoose: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(StudioShapes.round8)
            .clickable(onClickLabel = "Preview source", onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                StudioText(candidate.providerLabel + candidate.mergedSources.size.let { if (it > 0) " (+$it)" else "" },
                    style = Studio.type.body)
                StudioText(
                    listOfNotNull(
                        (doc?.syncKind ?: candidate.syncHint)?.let(::syncLabel),
                        candidate.durationMs?.takeIf { it > 0 }?.let(::durationLabel),
                        candidate.language?.uppercase(),
                    ).joinToString(" · "),
                    style = Studio.type.small.copy(color = Studio.colors.inkSecondary))
            }
            when (candidate.contentRating) {
                LyricsContentRating.EXPLICIT -> RatingBadge("Explicit")
                LyricsContentRating.CLEAN -> RatingBadge("Clean")
                LyricsContentRating.UNKNOWN -> {}
            }
            if (candidate.uncertain) RatingBadge("Possible match")
            if (isCurrent) {
                StudioText("Current", style = Studio.type.label,
                    color = Studio.colors.inkPrimary, modifier = Modifier.padding(start = 8.dp))
            }
        }
        candidate.attribution?.let {
            StudioText(it, style = Studio.type.small.copy(color = Studio.colors.inkSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (expanded) {
            if (candidate.mergedSources.isNotEmpty()) {
                StudioText("Identical record also found on ${candidate.mergedSources.joinToString(", ")}",
                    style = Studio.type.small.copy(color = Studio.colors.inkSecondary), modifier = Modifier.padding(top = 6.dp))
            }
            if (doc == null || !doc.usable) {
                StudioText("Couldn't read this record.", style = Studio.type.small.copy(color = Studio.colors.inkSecondary),
                    modifier = Modifier.padding(top = 6.dp))
            } else {
                StudioText(
                    doc.lines.filter { it.text.isNotBlank() }.take(6).joinToString("\n") {
                        if (it.backgroundText.isNullOrBlank()) it.text else "${it.text} (${it.backgroundText})"
                    },
                    style = Studio.type.small,
                    color = Studio.colors.inkSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    StudioButton("Use this source", onChoose, kind = StudioButtonKind.Quiet)
                }
            }
        }
    }
}

@Composable
private fun RatingBadge(label: String) {
    Box(Modifier.studioSurface(Studio.colors.track, StudioShapes.round4), propagateMinConstraints = true) {
        StudioText(label, style = Studio.type.tiny,
            color = Studio.colors.inkSecondary,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

@Composable
private fun SyncedLyricsList(
    document: LyricsDocument,
    positionMs: Long,
    isPlaying: Boolean,
    showTranslations: Boolean,
    onSeek: (Long) -> Unit,
) {
    val listState = rememberLazyListState()
    val hasSmoothSync = remember(document) {
        document.hasTiming && document.lines.any {
            it.words.isNotEmpty() || it.backgroundWords.isNotEmpty() || !it.backgroundText.isNullOrBlank()
        }
    }
    val smoothPosState = rememberSmoothLyricPositionMs(positionMs, enabled = isPlaying && hasSmoothSync)
    // BR-2 fix: the line-only path must read a snapshot State — plain `positionMs` captured in
    // a remember()ed derivedStateOf freezes the FIRST position forever (the remember keys never
    // change), which is exactly why line-sync only refreshed on panel re-entry while word-sync
    // (reading smoothPosState, a real State) kept working.
    val livePosition by rememberUpdatedState(positionMs)
    val active by remember(document, hasSmoothSync) {
        derivedStateOf {
            val evalPosMs = if (hasSmoothSync) smoothPosState.value else livePosition
            if (document.hasTiming) LyricsSync.activeLine(document, evalPosMs) else -1
        }
    }
    val activeSet by remember(document, hasSmoothSync) {
        derivedStateOf {
            val evalPosMs = if (hasSmoothSync) smoothPosState.value else livePosition
            if (document.hasTiming) LyricsSync.activeLines(document, evalPosMs) else emptySet()
        }
    }

    LaunchedEffect(active) {
        if (active < 0) return@LaunchedEffect
        val layoutInfo = listState.layoutInfo
        val viewportH = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
        val targetOffset = if (viewportH > 0) (viewportH * 0.24f).toInt() else 220
        val visible = layoutInfo.visibleItemsInfo.firstOrNull { it.index == active }
        if (visible != null) {
            val delta = (visible.offset - targetOffset).toFloat()
            if (kotlin.math.abs(delta) > 4f) {
                listState.animateScrollBy(
                    value = delta,
                    animationSpec = KasaneMotion.spatialDefault(),
                )
            }
        } else {
            listState.animateScrollToItem(active, scrollOffset = -targetOffset)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 220.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(document.lines, key = { i, line -> "$i|${line.startMs}" }) { i, line ->
            val isActive = i in activeSet
            val targetAlpha = when {
                !document.hasTiming -> 1f
                isActive -> 1f
                i < active -> 0.55f
                else -> 0.70f
            }
            when {
                // A blank timed line is an instrumental break — one marker, not a row plus a marker.
                line.isInstrumentalBreak -> if (document.hasTiming) InstrumentalBreakRow(targetAlpha)
                    else Spacer(Modifier.height(20.dp))
                else -> cord.kasane.ui.screens.StudioLyricLine(document, line, isActive, targetAlpha, smoothPosState, showTranslations, onSeek)
            }
        }
    }
}

@Composable
private fun LyricsSyncBar(
    offsetMs: Long,
    onNudge: (Long) -> Unit,
    onReset: () -> Unit,
) {
    val label = if (offsetMs == 0L) "0.00s" else String.format(java.util.Locale.ROOT, "%+.2fs", offsetMs / 1000.0)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StudioText("Sync", style = Studio.type.small, color = Studio.colors.inkSecondary, modifier = Modifier.weight(1f))
        StudioButton("−0.25s", { onNudge(-250L) }, kind = StudioButtonKind.Quiet)
        StudioText(
            label,
            style = Studio.type.small,
            color = if (offsetMs != 0L) Studio.colors.sung else Studio.colors.inkSecondary,
            modifier = Modifier
                .clip(StudioShapes.round4)
                .clickable(enabled = offsetMs != 0L, onClickLabel = "Reset sync offset", onClick = onReset)
                .padding(horizontal = 6.dp, vertical = 4.dp),
        )
        StudioButton("+0.25s", { onNudge(250L) }, kind = StudioButtonKind.Quiet)
    }
}

@Composable
private fun InstrumentalBreakRow(targetAlpha: Float) {
    val alphaState = animateFloatAsState(targetAlpha, KasaneMotion.effectsDefault(), label = "breakAlpha")
    StudioText(
        "• • •",
        style = Studio.type.h2,
        color = Studio.colors.sung,
        modifier = Modifier
            .graphicsLayer { alpha = alphaState.value }
            .padding(horizontal = 10.dp, vertical = 14.dp),
    )
}
