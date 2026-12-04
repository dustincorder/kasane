package cord.kasane.music.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.music.lyrics.LyricLine
import cord.kasane.music.lyrics.LyricsCandidate
import cord.kasane.music.lyrics.LyricsContentRating
import cord.kasane.music.lyrics.LyricsDocument
import cord.kasane.music.lyrics.LyricsRepository
import cord.kasane.music.lyrics.LyricsSync
import cord.kasane.music.lyrics.durationLabel
import cord.kasane.music.lyrics.joinedWords
import cord.kasane.music.lyrics.syncLabel
import cord.kasane.music.model.Track
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.components.KasaneEmptyState
import cord.kasane.ui.components.WordSyncedLyricText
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
@OptIn(ExperimentalMaterial3Api::class)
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

    val ready = (state as? LyricsState.Ready)?.let { r ->
        if (introOffsetMs == 0L) r
        else r.copy(document = r.document.copy(offsetMs = r.document.offsetMs + introOffsetMs))
    }
    val hasTranslations = ready != null && ready.document.lines.any {
        it.translatedText != null || it.romanizedText != null
    }

    fun reloadSources() {
        sourcesLoading = true
        scope.launch {
            sources = runCatching { lyrics.candidatesFor(track, searchTitle.trim(), searchArtist.trim()) }
                .getOrDefault(emptyList())
            sourcesLoading = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Lyrics are a reading surface — open expanded, never collapsed halfway.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Lyrics", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (hasTranslations) {
                    IconButton(onClick = { showTranslations = !showTranslations }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.Translate, "Show translations",
                            modifier = Modifier.size(20.dp),
                            tint = if (showTranslations) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                FilledTonalButton(
                    onClick = {
                        sourcesOpen = !sourcesOpen
                        if (sourcesOpen) {
                            searchTitle = track.title; searchArtist = track.artist
                            if (!sourcesLoading) reloadSources()
                        }
                    },
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Sources", style = MaterialTheme.typography.labelMedium) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                }
                state is LyricsState.Absent -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    KasaneEmptyState(
                        icon = Icons.Outlined.MusicNote,
                        title = "No lyrics available",
                        subtitle = "Try Sources to search another lyrics provider manually.",
                        actionLabel = "Open Sources",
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
                        icon = Icons.Outlined.MusicNote,
                        title = "Lyrics could not be loaded",
                        subtitle = "Check your connection and reopen this panel to retry.",
                        compact = true,
                    )
                }
                state is LyricsState.Ready -> SyncedLyricsList(
                    state.document, positionMs,
                    isPlaying = isPlaying,
                    showTranslations = state.document.showTranslations || showTranslations,
                    onSeek = onSeek)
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
                OutlinedTextField(
                    value = searchTitle, onValueChange = onTitleChange, singleLine = true,
                    label = { Text("Title", style = MaterialTheme.typography.bodySmall) },
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = searchArtist, onValueChange = onArtistChange, singleLine = true,
                    label = { Text("Artist", style = MaterialTheme.typography.bodySmall) },
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            IconButton(onClick = onSearch, enabled = !loading, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Search, "Search lyrics sources", modifier = Modifier.size(20.dp))
            }
        }
        if (loading) {
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text("Checking sources…", style = MaterialTheme.typography.bodySmallMuted)
            }
        } else if (sources.isEmpty()) {
            Text("No sources found — try editing the search.", style = MaterialTheme.typography.bodySmallMuted,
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
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = "Preview source", onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(candidate.providerLabel + candidate.mergedSources.size.let { if (it > 0) " (+$it)" else "" },
                    style = MaterialTheme.typography.bodyMedium)
                Text(
                    listOfNotNull(
                        (doc?.syncKind ?: candidate.syncHint)?.let(::syncLabel),
                        candidate.durationMs?.takeIf { it > 0 }?.let(::durationLabel),
                        candidate.language?.uppercase(),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmallMuted)
            }
            when (candidate.contentRating) {
                LyricsContentRating.EXPLICIT -> RatingBadge("Explicit")
                LyricsContentRating.CLEAN -> RatingBadge("Clean")
                LyricsContentRating.UNKNOWN -> {}
            }
            if (candidate.uncertain) RatingBadge("Possible match")
            if (isCurrent) {
                Text("Current", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp))
            }
        }
        candidate.attribution?.let {
            Text(it, style = MaterialTheme.typography.bodySmallMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (expanded) {
            if (candidate.mergedSources.isNotEmpty()) {
                Text("Identical record also found on ${candidate.mergedSources.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmallMuted, modifier = Modifier.padding(top = 6.dp))
            }
            if (doc == null || !doc.usable) {
                Text("Couldn't read this record.", style = MaterialTheme.typography.bodySmallMuted,
                    modifier = Modifier.padding(top = 6.dp))
            } else {
                Text(
                    doc.lines.filter { it.text.isNotBlank() }.take(6).joinToString("\n") { it.text },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onChoose,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp)) {
                        Text("Use this source", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun RatingBadge(label: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.extraSmall) {
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    val hasWordSync = remember(document) { document.lines.any { it.words.isNotEmpty() } }
    val smoothPosState = rememberSmoothLyricPositionMs(positionMs, enabled = isPlaying && hasWordSync)
    // BR-2 fix: the line-only path must read a snapshot State — plain `positionMs` captured in
    // a remember()ed derivedStateOf freezes the FIRST position forever (the remember keys never
    // change), which is exactly why line-sync only refreshed on panel re-entry while word-sync
    // (reading smoothPosState, a real State) kept working.
    val livePosition by rememberUpdatedState(positionMs)
    val active by remember(document, hasWordSync) {
        derivedStateOf {
            val evalPosMs = if (hasWordSync) smoothPosState.value - 45L else livePosition
            if (document.hasTiming) LyricsSync.activeLine(document, evalPosMs) else -1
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
                    animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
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
            val isActive = i == active
            val targetAlpha = when {
                !document.hasTiming -> 1f
                isActive -> 1f
                i < active -> 0.38f
                else -> 0.58f
            }
            when {
                // A blank timed line is an instrumental break — one marker, not a row plus a marker.
                line.isInstrumentalBreak -> if (document.hasTiming) InstrumentalBreakRow(targetAlpha)
                    else Spacer(Modifier.height(20.dp))
                else -> LyricLineRow(document, line, isActive, targetAlpha, smoothPosState, showTranslations, onSeek)
            }
        }
    }
}

@Composable
private fun InstrumentalBreakRow(targetAlpha: Float) {
    val alphaState = animateFloatAsState(targetAlpha, tween(280, easing = FastOutSlowInEasing), label = "breakAlpha")
    Text(
        "• • •",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .graphicsLayer { alpha = alphaState.value }
            .padding(horizontal = 10.dp, vertical = 14.dp),
    )
}

@Composable
private fun LyricLineRow(
    document: LyricsDocument,
    line: LyricLine,
    isActive: Boolean,
    targetAlpha: Float,
    positionMsState: State<Long>,
    showTranslations: Boolean,
    onSeek: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val alphaState = animateFloatAsState(targetAlpha, tween(300, easing = FastOutSlowInEasing), label = "lyricAlpha")
    val scaleState = animateFloatAsState(
        targetValue = if (!document.hasTiming || isActive) 1f else 0.96f,
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "lyricScale",
    )
    val bgAlphaState = animateFloatAsState(
        targetValue = if (isActive && document.hasTiming) 0.24f else 0f,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "lyricBg",
    )
    val pillBase = colors.secondaryContainer
    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
                alpha = alphaState.value
                transformOrigin = TransformOrigin(0f, 0.5f)
            }
            .drawBehind {
                val bg = bgAlphaState.value
                if (bg > 0.004f) {
                    val r = 10.dp.toPx()
                    drawRoundRect(
                        color = pillBase.copy(alpha = bg),
                        cornerRadius = CornerRadius(r, r),
                    )
                }
            }
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = document.hasTiming, onClickLabel = "Seek to line") {
                onSeek(LyricsSync.seekPosition(line, document.offsetMs))
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Keep a constant Bold weight on timed lyrics so activating a line never changes glyph
        // widths or reflows word wrapping mid-scroll; scale + alpha carry the active hierarchy.
        val lineWeight = if (document.hasTiming) FontWeight.Bold else FontWeight.SemiBold
        if (line.words.isNotEmpty() && isActive) {
            WordSyncedLyricText(
                line = line,
                positionMsState = positionMsState,
                offsetMs = document.offsetMs,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = lineWeight),
            )
        } else {
            Text(
                text = line.text.ifBlank { joinedWords(line.words).ifBlank { "♪" } },
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = lineWeight),
                color = if (isActive || !document.hasTiming) colors.onSurface else colors.onSurfaceVariant,
            )
        }
        if (showTranslations) {
            line.romanizedText?.let { Text(it, style = MaterialTheme.typography.bodySmallMuted) }
            line.translatedText?.let { Text(it, style = MaterialTheme.typography.bodyMediumMuted) }
        }
    }
}
