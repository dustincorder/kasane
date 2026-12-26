package cord.kasane.desktop.ui

import cord.kasane.studio.components.StudioTextField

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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.desktop.DesktopApp
import cord.kasane.desktop.playback.PlayerState
import cord.kasane.music.model.Track
import cord.kasane.music.lyrics.LyricLine
import cord.kasane.music.lyrics.LyricsCandidate
import cord.kasane.music.lyrics.LyricsContentRating
import cord.kasane.music.lyrics.LyricsDocument
import cord.kasane.music.lyrics.LyricsSync
import cord.kasane.music.lyrics.durationLabel
import cord.kasane.music.lyrics.syncLabel
import cord.kasane.ui.components.KasaneEmptyState
import cord.kasane.ui.components.rememberSmoothLyricPositionMs
import kotlinx.coroutines.launch

private sealed interface PanelState {
    data object Loading : PanelState
    /** Every reachable provider answered empty — the song genuinely has no lyrics. */
    data object Absent : PanelState
    /** At least one provider failed (network, rate limit) — a retry is worthwhile. */
    data class Unavailable(val detail: String?) : PanelState
    data class Ready(val document: LyricsDocument) : PanelState
}

/**
 * Synced-lyrics side panel — the desktop counterpart of Android's LyricsSheet: scrolls to the
 * active line, highlights the active word, tap a line to seek, a translation toggle, and a
 * Sources view with a manual search and text previews.
 */
@Composable
fun LyricsPanel(app: DesktopApp, state: PlayerState, controls: PlayerControls, track: Track? = null, stage: Boolean = false, onClose: () -> Unit) {
    // An explicit track (opened from a track menu) shows its lyrics; sync/seek stay bound to the playing one.
    val shown = track ?: state.current
    val synced = shown != null && shown.id == state.current?.id
    val scope = rememberCoroutineScope()
    var refreshTick by remember { mutableIntStateOf(0) }
    var sourcesOpen by remember(shown?.id) { mutableStateOf(false) }
    var sources by remember(shown?.id) { mutableStateOf<List<Pair<LyricsCandidate, LyricsDocument?>>>(emptyList()) }
    var sourcesLoading by remember(shown?.id) { mutableStateOf(false) }
    // Manual search fields — seeded from the track every time the view opens.
    var searchTitle by remember(shown?.id) { mutableStateOf("") }
    var searchArtist by remember(shown?.id) { mutableStateOf("") }
    // Translation lines are hidden until the user asks for them (LyricsDocument.showTranslations).
    var showTranslations by remember(shown?.id) { mutableStateOf(false) }

    val panel by produceState<PanelState>(PanelState.Loading, shown?.id, refreshTick) {
        value = PanelState.Loading
        value = if (shown == null) PanelState.Absent else when (val r = app.lyrics.lyricsStateFor(shown)) {
            is cord.kasane.music.lyrics.LyricsResolution.Found ->
                if (r.document.usable) PanelState.Ready(r.document) else PanelState.Absent
            cord.kasane.music.lyrics.LyricsResolution.Absent -> PanelState.Absent
            is cord.kasane.music.lyrics.LyricsResolution.Unavailable -> PanelState.Unavailable(r.detail)
        }
    }
    val positionMs = if (synced) (state.positionSec * 1000).toLong() else -1L
    // Only apply leading-silence compensation on video uploads (OMV/UGC/official-source clips);
    // studio art tracks (ATV) with quiet intros must not get shifted late.
    val introOffsetMs = if (synced && shown?.needsVideoMargin == true) state.introOffsetMs else 0L
    val ready = (panel as? PanelState.Ready)?.let { r ->
        if (introOffsetMs == 0L) r
        else r.copy(document = r.document.copy(offsetMs = r.document.offsetMs + introOffsetMs))
    }
    val hasTranslations = ready != null && ready.document.lines.any {
        it.translatedText != null || it.romanizedText != null
    }

    fun reloadSources() {
        val t = shown ?: return
        sourcesLoading = true
        scope.launch {
            sources = runCatching { app.lyrics.candidatesFor(t, searchTitle.trim(), searchArtist.trim()) }
                .getOrDefault(emptyList())
            sourcesLoading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        StudioText("Lyrics", style = Studio.type.label, color = Studio.colors.inkSecondary)
                        StudioText(shown?.let { "${it.title} — ${it.artist}" } ?: "", style = Studio.type.title,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (hasTranslations) {
                        StudioIconButton(KasaneIcons.Translate, "Show translations", { showTranslations = !showTranslations }, modifier = Modifier.size(36.dp), tint = if (showTranslations) Studio.colors.inkPrimary
                                    else Studio.colors.inkSecondary)
                    }
                    StudioButton("Sources", {
                        val t = shown ?: return@StudioButton
                        sourcesOpen = !sourcesOpen
                        if (sourcesOpen) {
                            searchTitle = t.title; searchArtist = t.artist
                            if (!sourcesLoading) reloadSources()
                        }
                    }, kind = StudioButtonKind.Quiet)
                    StudioIconButton(KasaneIcons.Close, "Close lyrics", onClose, modifier = Modifier.size(36.dp), tint = Studio.colors.inkSecondary)
                }
                StudioDivider()
                val mixProgress = if (synced) state.transitionProgress else null
                if (mixProgress != null) {
                    val nextTrack = state.transitionNext
                    val clamped = mixProgress.coerceIn(0f, 1f)
                    val animatedProgress by animateFloatAsState(
                        targetValue = clamped,
                        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                        label = "lyricsMixProgress",
                    )
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            StudioText(
                                text = if (nextTrack != null) "Mixing into ${nextTrack.title}" else "Transitioning…",
                                style = Studio.type.label,
                                color = Studio.colors.sung,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (nextTrack != null) {
                                StudioText(
                                    text = nextTrack.artist,
                                    style = Studio.type.small,
                                    color = Studio.colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                        Box(
                            Modifier.fillMaxWidth().height(2.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(Studio.colors.track),
                        ) {
                            Box(
                                Modifier.fillMaxWidth(animatedProgress).fillMaxHeight()
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(Studio.colors.sung),
                            )
                        }
                    }
                    StudioDivider()
                }
                if (sourcesOpen) {
                    SourcesView(
                        shown = shown,
                        sources = sources,
                        loading = sourcesLoading,
                        current = ready?.document,
                        searchTitle = searchTitle, onTitleChange = { searchTitle = it },
                        searchArtist = searchArtist, onArtistChange = { searchArtist = it },
                        onSearch = ::reloadSources,
                        onChoose = { candidate ->
                            val t = shown ?: return@SourcesView
                            scope.launch { app.lyrics.choose(t.id, candidate); sourcesOpen = false; refreshTick++ }
                        },
                    )
                    StudioDivider()
                }
                val lyricsAlpha by animateFloatAsState(
                    targetValue = if (mixProgress != null) (1f - mixProgress.coerceIn(0f, 1f) * 0.5f) else 1f,
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                    label = "lyricsMixAlpha",
                )
                Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = lyricsAlpha }) {
                    when (val s = panel) {
                        PanelState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            StudioSpinner(Studio.colors.sung, Modifier.size(28.dp))
                        }
                        PanelState.Absent -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            KasaneEmptyState(
                                icon = KasaneIcons.MusicNote,
                                title = "No lyrics for this song",
                                subtitle = "Playback is not affected.",
                                actionLabel = if (shown != null && !sourcesOpen) "Search other sources" else null,
                                onAction = if (shown != null && !sourcesOpen) ({
                                    sourcesOpen = true
                                    searchTitle = shown.title; searchArtist = shown.artist
                                    if (!sourcesLoading) reloadSources()
                                }) else null,
                                compact = true,
                            )
                        }
                        is PanelState.Unavailable -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            KasaneEmptyState(
                                icon = KasaneIcons.MusicNote,
                                title = if (app.offline.offlineOnly) "No lyrics saved for this song" else "Lyrics unavailable",
                                subtitle = if (app.offline.offlineOnly) "Turn off Offline Only to search for lyrics." else "Check your connection and try again.",
                                actionLabel = if (app.offline.offlineOnly) null else "Retry",
                                onAction = { refreshTick++ },
                                compact = true,
                            )
                        }
                        is PanelState.Ready -> {
                            val doc = ready?.document ?: s.document
                            SyncedList(
                                doc, positionMs, stage,
                                isPlaying = synced && state.isPlaying && !state.isLoading,
                                showTranslations = doc.showTranslations || showTranslations,
                                onSeek = if (synced) ({ targetMs -> controls.seek(targetMs / 1000.0) }) else null,
                            )
                        }
                    }
                }
    }
}

/** Candidate list plus the manual search — technical detail lives here, not in the main lyrics view. */
@Composable
private fun SourcesView(
    shown: Track?,
    sources: List<Pair<LyricsCandidate, LyricsDocument?>>,
    loading: Boolean,
    current: LyricsDocument?,
    searchTitle: String, onTitleChange: (String) -> Unit,
    searchArtist: String, onArtistChange: (String) -> Unit,
    onSearch: () -> Unit,
    onChoose: (LyricsCandidate) -> Unit,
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
            StudioIconButton(KasaneIcons.Search, "Search lyrics sources", onSearch, modifier = Modifier.size(36.dp), tint = Studio.colors.inkSecondary, enabled = shown != null && !loading)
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
            LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(sources, key = { i, (c, _) -> "$i|${c.providerId}|${c.sourceRef}" }) { i, (candidate, doc) ->
                    SourceRow(
                        candidate = candidate, doc = doc,
                        isCurrent = current != null && current.providerId == candidate.providerId
                            && current.sourceRef == candidate.sourceRef,
                        expanded = previewKey == "$i",
                        onToggle = { previewKey = if (previewKey == "$i") null else "$i" },
                        onChoose = { onChoose(candidate) },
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
private fun SyncedList(
    document: LyricsDocument,
    positionMs: Long,
    stage: Boolean,
    isPlaying: Boolean,
    showTranslations: Boolean,
    onSeek: ((Long) -> Unit)?,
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
        val targetOffset = if (viewportH > 0) (viewportH * (if (stage) 0.40f else 0.24f)).toInt() else 160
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
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = if (stage) 20.dp else 140.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, if (stage) Alignment.CenterVertically else Alignment.Top),
    ) {
        itemsIndexed(document.lines, key = { i, line -> "$i|${line.startMs}" }) { i, line ->
            val isActive = i in activeSet
            val targetAlpha = when {
                !document.hasTiming -> 1f
                isActive -> 1f
                i < active -> 0.55f
                else -> 0.70f
            }
            val tightBottom = document.lines.getOrNull(i + 1)?.isBackground == true
            when {
                // A blank timed line is an instrumental break — one marker, not a row plus a marker.
                line.isInstrumentalBreak -> if (document.hasTiming) BreakRow(targetAlpha) else Spacer(Modifier.height(20.dp))
                else -> cord.kasane.ui.screens.StudioLyricLine(document, line, isActive, targetAlpha, smoothPosState, showTranslations, onSeek, stage, tightBottom = tightBottom)
            }
        }
    }
}

@Composable
private fun BreakRow(targetAlpha: Float) {
    val alphaState = animateFloatAsState(targetAlpha, KasaneMotion.effectsDefault(), label = "breakAlpha")
    StudioText(
        "• • •",
        style = Studio.type.h2,
        color = Studio.colors.sung,
        modifier = Modifier
            .graphicsLayer { alpha = alphaState.value }
            .padding(horizontal = 10.dp, vertical = 12.dp),
    )
}
