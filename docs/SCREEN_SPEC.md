# Kasane — Screen Specifications

Normative per-screen contract. Rules: `docs/UX_GUIDELINES.md` · tokens:
`docs/design-system.md`. Any UI change must match this spec; deviations require
updating the spec first. "States" = loading · empty · error · offline · denied · cancel.

## Global navigation model

| | Android | Desktop |
|---|---|---|
| Level 1 | Bottom nav: **Home · Search · Library** | NavigationRail: **Home · Search · Library · Settings** |
| Level 2 | Detail screens push over tabs (shared back stack), sheets over content | Detail pages inside the content pane; rail selection stays lit |
| Overlays | Now Playing (bottom sheet) > Queue sheet > Settings/Connect/Downloads | Now Playing overlay > Queue panel (right) > Connect |
| Account | Avatar → Home top bar → Profile | Avatar → top of rail → Profile |
| Back | Gesture/button pops detail → sheet → tab; never exits to launcher from level 1 | Esc / Alt+← / back button; never closes the window |

---

## 1. Home

**Purpose.** Land the user back in their listening in ≤2 taps.

**Scenarios.** Resume recent listening · pick a recommendation · browse a mood/genre chip ·
open a shelf's full page · reach search/profile.

**Hierarchy.** Top bar (app identity + session mood chip + avatar → Profile; Android also
offline banner slot) → filter chips → "Listen again" / Quick picks 2-row cover grid →
local & remote shelves, continuously paginated via `FEmusic_home` continuation tokens as
the user scrolls so the feed does not stop at the initial 3-shelf batch.

**Actions.** Primary: play a shelf item / open detail. Secondary: chip filter, refresh,
open shelf page ("See all"), desktop `<` / `>` carousel paging buttons on every
horizontal shelf (Quick picks 2-row grid, 4-row paged track columns, card shelves, radio
seeds), avatar → Profile. Search lives on its own nav destination — no search icon
duplicating it in the top bar.

**States.** Loading: shelf placeholders. Empty: "Play something — your picks appear
here". Error: message + Retry. Offline: offline banner + unified playlist view of saved
and imported tracks (Play/Shuffle + inline filter), chips hidden. Guest: works fully; no sign-in wall.

**Android vs Desktop.** Identical content; desktop lays shelves in a wider content pane
(max ~1400 dp), scrolls vertically, hover reveals shelf item actions.

**Forbidden.** Ads-like promo cards · resolver/source labels · "powered by" strings ·
arbitrary shelf count as layout filler · duplicate search entry points.

## 2. Search

**Purpose.** Find music on YouTube Music (online) or saved music (offline).

**Scenarios.** Type → results grouped by relevance · filter by kind · open song/album/
artist/playlist · replay a recent search · offline: find saved songs.

**Hierarchy.** Search field (focused on open, debounced suggestions) → recent searches
(empty state until first query) → kind chips (*Songs · Albums · Artists · Playlists ·
Videos* — plain labels, never enum names) → results: "Top result" card then grouped lists.

**Actions.** Primary: play track / open item. Secondary: save recent, remove/clear
recent, kind filter, per-item menu (play next, queue, like, save offline).

**States.** Loading: list skeleton. No results: `"No results for 'x'"` + hint. Offline:
switch to saved-music search automatically, banner explains; don't show dead online UI.
Error: message + Retry.

**Android vs Desktop.** Android: field in top area, keyboard-driven. Desktop: field top,
Ctrl+F global shortcut, right-click menus; identical result grouping.

**Forbidden.** Showing filter chips for backend types with raw enum labels · technical
query syntax in UI · results as raw JSON-esque rows (videoId, type badges) · blocking
the keyboard with suggestions that can't be dismissed.

## 3. Library

**Purpose.** Everything the user owns or did: liked songs, history, playlists, albums,
artists, saved/offline music.

**Scenarios.** Play liked songs (incl. shuffle) · find a saved playlist · browse history ·
open downloaded music · sign in to unlock cloud collections.

**Hierarchy.** Header → segmented row/tabs: **History · Saved**; when signed in add
**Playlists · Albums · Artists** (cloud collections). **Liked songs** is a pinned system
playlist inside Playlists (opens its own detail like any playlist), not a standalone tab.
Content = flat track list or artwork grid. "Saved" (offline files) is a first-class entry,
not buried in settings.

**Actions.** Primary: play item / play-all + shuffle on lists. Secondary: like/unlike,
queue, save offline, open detail, sign-in prompt row for guest (dismissable, once per
session at list end — not a blocking wall).

**States.** Loading per tab. Empty: per-collection message ("Songs you like appear here").
Offline: cloud tabs show cached content or a clear "needs connection" state — not stale
errors. Error: message + Retry.

**Android vs Desktop.** Android: tabs row under top bar. Desktop: same tabs in content
pane; Play/Shuffle buttons inline above lists; counts in tab labels allowed
("Liked songs · 137").

**Forbidden.** Mixing cloud and local items with no provenance marker · technical IDs ·
per-collection "sync status" internals · hiding Saved behind Settings.

**History merge (normative).** The client's own play log is the primary source and is never
overwritten or hidden by the YouTube Music history feed. Remote entries only supplement days
the client did not see; deduplication key is (track, calendar day) — remote has no honest
timestamps. Remote day-shelf titles are aligned to calendar days best-effort (Today/Yesterday
+ locale date parsing); unalignable shelves keep YouTube's own label after the aligned days.
No flash-of-local-then-remote: the merged list renders once, local rows always present.

## 4. Now Playing

**Purpose.** Control and understand current playback; one glance = all needed.

**Scenarios.** Pause/skip/seek · like · see what's next · jump to artist/album · switch
output device (Connect) · lyrics-related actions where supported.

**Hierarchy.** Artwork (dominant, centered) → title + artist (tappable → detail) →
progress slider with times → transport row (**prev · play/pause · next**) → secondary row
(shuffle · repeat · like · device · queue) → bottom: "Up next" peek / full-width queue
button (Android) or inline queue (desktop).

**Actions.** Primary: play/pause, next/prev, seek. Secondary: shuffle, repeat, like,
device picker, queue, overflow (radio, save, share, artist, album).

**States.** Loading/buffering: artwork + indeterminate progress, controls stay live.
Error: strip above controls ("Can't play · Retry/Dismiss") — never a modal that steals
the transport. Remote (Connect): "Playing on <name>" chip replacing device icon;
same controls routed to the target. No track: sheet doesn't open; PlayerBar shows
"Nothing playing" state without dead controls.
Background activity: while analysis or offline saves run, a small chip in the bottom
row (left of the queue button) shows counts only ("Analyzing 3 of 12 · Saving 2") —
no internals. Tap opens a sheet listing real work: analysis progress, per-download
progress with percent. Empty background = chip fully hidden, never a zero-state.
Words stay user-level: music is "analyzed", songs are "saved".

**Android vs Desktop.** Android: modal bottom sheet, swipe-down dismiss, queue as
separate sheet. Desktop: full-window expanded stage with a balanced horizontal 2-column
hero (large square artwork up to ~436 dp on the left + metadata/mood/seek/full-size
transport/volume deck on the right, collapsing to a centered vertical stack on narrow
viewports) and an independent toggleable right-side Queue / Lyrics panel — opening or
hiding Queue or Lyrics never collapses Now Playing; dragging the header/stage downward,
clicking the top-left chevron, or pressing Esc closes Now Playing, all shortcuts active.

**Forbidden.** Codec/format/bitrate labels · stream URLs · resolver names · "audio
session" internals · queue displayed as cards · decorative visualizer that adds noise
without state.

## 5. Mini-player / Player bar

**Purpose.** Persistent playback presence: see + control without losing context.

**Scenarios.** Pause from any screen · see current track · tap → Now Playing · swipe
away to stop (Android).

**Hierarchy (Android).** Strip above bottom nav: artwork · title/artist · play/pause ·
close/next; thin progress line on top edge. Swipe-down = stop & clear.

**Hierarchy (Desktop).** Full-width bottom bar: artwork+title+artist (left) · transport
center (prev · play/pause · next + shuffle/repeat compact) · right: device · volume ·
queue toggle · expand.

**States.** Hidden when queue empty. Buffering: spinner on play button. Remote:
"Playing on <name>" label instead of device icon. Offline: same (saved music plays).

**Forbidden.** Progress bar occupying a second row · more than 3 actions inside the
Android strip · auto-hiding it while something plays.

## 6. Playlists

**Purpose.** Browse saved playlists and work inside one.

**Scenarios.** Open playlist → play/shuffle · add tracks via picker · reorder/remove ·
create/rename/delete (account scope permitting) · save playlist offline.

**Hierarchy — list.** Library → Playlists tab: rows (artwork, name, count, owner).
"Liked songs" pinned first for signed-in users (matches YTM model).

**Hierarchy — detail.** Header (artwork 112–168 dp Android / 220 desktop, name, owner,
count/duration) → action row (**Play** primary, Shuffle, overflow) → numbered track list
→ footer "Add tracks" entry point.

**Actions.** Primary: Play, row tap plays from that index. Secondary: shuffle, add tracks,
per-track menu, save-all-offline, edit metadata (owner scope).

**States.** Loading header+list. Empty playlist: message + "Add tracks" action. Error:
Retry. Partial offline: saved badge per track (existing `OfflineBadges`), unavailable
tracks dimmed, not removed. Large lists: virtualized — no arbitrary cap.

**Android vs Desktop.** Same structure; desktop detail is two-pane at ≥760 dp content
width (static pinned header card on the left, scrollable track list on the right) and
pins a compact static header bar above the track list in narrower windows so cover,
title, and Play/Shuffle/Radio/Save actions never scroll off screen; Android collapses
the hero into a pinned top app bar on scroll. Reorder: long-press drag (Android), drag
handle (desktop).

**Forbidden.** Showing playlist IDs · per-track sync internals · delete without confirm ·
hiding "Add tracks" behind overflow only.

## 7. Profile / Account

**Purpose.** Who am I, what state is my account, sign in/out/switch.

**Scenarios.** Glance at account · sign in · session expired → re-auth · switch account ·
sign out · guest → understand what sign-in unlocks.

**Hierarchy.** Avatar + name + channel line → state block (checking/signing-in/expired/
unavailable each with its one action) → primary action (Sign in / Switch + Sign out).

**Entry points.** Android: avatar on Home top bar → this screen (or Settings→Account
while Profile screen is thin). Desktop: avatar atop rail → Profile; Settings mirrors it.

**States.** Checking: progress + non-interactive actions. Signing-in: progress + what
the user must do ("finish in the window that opened") + **Cancel**. Expired: error text +
Sign in again. Unavailable: message + Retry. Guest: short value line + Sign in.

**Forbidden.** Cookie/token/session-key strings · "identity UUID" rows · Secret Service /
keystore internals · auto-retry spinners with no cancel.

## 8. Settings

**Purpose.** Rare, durable choices. If a user opens it monthly, it doesn't belong here.

**Structure (flat M3 list, section headers + dividers — no card walls):**

1. **Account** — mirrors Profile: avatar row, sign-in state and actions.
2. **Appearance** — Theme (System/Light/Dark) · Accent (Auto / channel default / presets /
   custom Hue + Chroma) · Monet palette style (`Vibrant` / `Tonal` / `Expressive` /
   `Fidelity` / `Neutral`) + neutral-charcoal vs tinted surfaces toggle · *desktop only:*
   Interface scale slider + Reset + Ctrl±/Ctrl0 hint.
3. **Playback & Automix** — Autoplay; Automix mode selector (`Off` / `Gapless` /
   `Crossfade` / `Automix` / `Smart Mix`) with plain-language 1-line descriptions,
   contextual fade-duration slider (`2–12 s`), **Smart Mix vibe** selector (`Auto`
   delegating to Session Mood · `High energy` · `Chill` · `Instrumental` · `Night drive`),
   Smart Mix matching style (`Smooth` / `Balanced` / `Experimental`), manual mood
   strength, and `Offline library only` candidate-source toggle; quality/network choices
   *only if* they map to a user-visible outcome ("Download over Wi-Fi only" — never
   codec names). Active non-`Off` modes show a compact status pill in Now Playing
   (including the chosen vibe when set, tappable to switch or turn off). In the queue,
   auto-picked and actively transitioning tracks show compact, jargon-free explainability
   badges: measured `BPM` (only when analyzed), `% match` compatibility, and human-language
   transition tool (`Smooth blend` / `Beat cut` / `Echo fade` — never raw enum names), or
   `Simple blend` when Automix/Smart Mix is active and analysis has not completed yet.
   Tapping/clicking the badge opens a concise plain-language disclosure: one summary line
   plus why the song fits (tempo match, musical key compatibility, energy/vibe) and how the
   handoff will play (or an honest note that analysis is still pending so a timed volume
   blend will be used). The **Background activity** dialog/sheet displays the currently
   analyzed track (`Title — Artist`, single-line ellipsized; never raw track IDs), handles
   between-track transitions (`Preparing next track…`) and paused states cleanly without
   showing a stale active track, and shows a calm completion line if work finishes while open.
4. **Library & storage** — Saved music (manage/downloads) · cache size limit ·
   export local data.
5. **Devices** — Kasane Connect row → sub-screen (pairing, online devices, on/off lives
   on that screen, not duplicated as a switch here).
6. **About** — version · platform · links; opt-in collapsed **Diagnostics** for technical
   detail (never in main flow).

**Actions.** Navigable rows open real screens; switches have immediate visible effect.

**States.** Each sub-screen carries its own loading/error/offline. Settings itself must
work fully offline.

**Android vs Desktop.** Android: full-screen overlay over tabs, pinned `TopAppBar`, back
to previous. Desktop: content in the Settings rail destination with pinned static header
row (`Settings` / `← Group`); max ~720 dp column width, centered in wide windows.

**Forbidden.** mpv/engine version strings · absolute data paths · "prototype" wording ·
Secret Service/keystore details · per-resolver/per-endpoint toggles · raw enum or
protocol names · a setting that changes nothing visible · cards around every row.

---

## Adaptivity & Tiling Degradation (Android & Desktop, normative)

Layout density follows the width, never the pixel count — reference is tablet YouTube
Music, where covers stay small and wide screens fit more columns. Both platforms share the
same three width classes (`< 600 dp` compact, `600–840 dp` medium, `≥ 840 dp` expanded)
plus a `< 440 dp` short-height guard so tiling compositors (`niri`, Sway, Hyprland) that
force arbitrary window geometry never produce crashes or unreachable controls.

- **Artwork never inflates with the screen.** Cards sized from `screenWidthDp` must cap:
  hero/wide cards ≤ 480 dp, shelf tiles stay at their phone size and wide screens fit
  more columns instead (Quick picks: 3 columns on phones, `width / 176 dp` beyond).
  Row-list paging columns cap at 460 dp.
- **Player.** Cover cap by width class: < 600 dp — width-driven (phone feel),
  600–840 — 340 dp, ≥ 840 — 380 dp (up to 436 dp on wide desktop). Controls live in a
  centered column ≤ 620 dp; the freed width is margin, never stretched buttons.
- **Detail heroes** keep the existing caps (cover ≤ 168 dp, actions ≤ 520 dp).
- **Phone layouts are the baseline:** caps must not engage below tablet widths, so narrow
  screens are pixel-identical to the pre-adaptive layout.
- **Priority survival on forced desktop resize (tiling WMs):**
  1. *Primary navigation & core transport (`Play/Pause`, `Queue`, `Expand/Minimize`, `Back`)
     survive last* and must never clip off-screen at any size.
  2. *Secondary status chrome yields first:* in `PlayerBar`, inline background-work/automix
     text pills yield below `1140–1320 dp`, inline volume slider yields below `920 dp`, and
     below `560 dp` `PlayerBar` compacts into a `62 dp` mini-player (`Cover + Title` +
     `Play/Pause` + `Next` + `Queue` + `Expand`). All yielded controls remain reachable
     inside `Now Playing`.
  3. *Shell navigation:* `< 600 dp` window width switches Desktop's left `NavigationRail`
     to a `56 dp` bottom `NavigationBar` (freeing `80 dp` width); at `≥ 600 dp` with
     `< 460 dp` height, `NavigationRail` scrolls vertically and hides item labels so
     `Settings` never clips off the bottom.
  4. *Side panels (`Queue` / `Lyrics`):* below `840 dp` window width (in both the main
     shell and `Now Playing`), `Queue` and `Lyrics` present as a bounded overlay drawer
     instead of squeezing the primary pane toward zero width.
  5. *Short-height tiles (`< 440 dp` height):* `Now Playing` keeps side-by-side layout
     whenever width ≥ `540 dp` and scrolls its control deck vertically; pinned collection
     headers (`BrowseContent`, `OfflineHome`) compact to a single-row bar so track lists
     always retain scrollable height. Floating WMs receive an advisory `480×360 dp`
     minimum window size.

## Cross-screen requirements

- **Track row menu** (everywhere): Play next · Add to queue · Like · Go to artist ·
  Go to album · Add to playlist · Save offline · (Radio). Order stable across screens.
- **Playlist / Album collection menu** (Home shelves & Quick picks, Search results,
  Library Playlists/Albums, Artist detail carousels — long-press/overflow on Android
  bottom sheet, right-click/hover overflow on Desktop dropdown): Play · Shuffle ·
  Play next · Add to queue · Start radio · Save offline · Share/Copy link (omitted for
  the private `Liked songs` system playlist and hidden when `Offline Only` blocks
  cloud fetches). Only backend-supported actions appear; zero stubs.
- **Context menu viewport & scroll contract (both platforms):** Every context menu must
  render as **one unified, solid surface** (grouped internally by subtle dividers — never
  split into separate floating islands with background content bleeding between groups)
  and stay **100% inside the visible window**:
  - *Desktop*: smart positioning keeps an `8 dp` margin from all window edges, flips
    upward when opening downward would clip, and shifts left near the right edge; height
    caps dynamically to the live viewport (`windowHeight - 16 dp`, never a static cap that
    truncates menus in tall windows), and when items exceed a short window's height the
    menu scrolls internally with a visible scrollbar and top/bottom scroll indicators.
  - *Android*: `TrackContextMenu` and `CollectionContextMenu` open as `ModalBottomSheet`
    with `skipPartiallyExpanded = true` and internal `verticalScroll` so the full action
    set is reachable without half-collapsed truncation.
- **Offline:** global banner once (not per-screen popups); unavailable online-only
  actions hide or disable with a tooltip — never error on tap.
- **Undo:** destructive local actions (remove from playlist, unlike, delete saved)
  confirm only when irreversible; reversible ones offer snackbar Undo.
- **Counts** are informative ("Liked songs · 137"), never fake limits.
- **Provenance:** cloud vs local vs saved items stay visually distinguishable
  (badge/subtitle), per `OfflineBadges` — provenance ≠ internals.

## Shared expressive foundation

Tab content uses critically damped `KasaneMotion.effectsDefault`; desktop queue/panel
and Now Playing overlay movement uses `spatialDefault`. Both lyric views use shared
spatial springs for geometry and effects springs for opacity. Preserve all existing
window degradation and tablet breakpoints. Expressive shapes must not increase the
minimum width needed by player controls.

Collection header playback actions use connected shared controls: primary Play,
tonal Shuffle/Mix. Android retains the separate More action and 48 dp targets.
Main transport uses the same shared pause/play morph on both clients.

Now Playing: primary transport is visibly dominant (72 dp on roomy layouts), expanded
seek is wavy; compact-height layouts retain reduced controls. Desktop persistent bar
centres transport/timeline on the window at >=1080 dp using equal side regions.

### Ergonomic refinement (2026-12-06)

Concept images are direction boards, not pixel specifications. Preserve existing navigation
and playback workflows. Expanded transport is 72 dp (46 dp in short Desktop layouts),
not an oversized standalone showcase. Now Playing side pane is bounded to 280–360 dp.
Volume is a compact centred utility row (maximum 280 dp), not a full-width bordered card.
Lyrics, queue and device actions must remain explicit and accessible; secondary status
chrome must yield before transport on narrow windows.

Short portrait Desktop Now Playing reserves height for transport before sizing artwork;
under 620 dp stage height in single-column mode it uses the compact control deck. Artwork
may shrink before transport scrolls out of view. This complements the <440 dp short-window
and <560 dp mini-player degradation rules; it does not change navigation breakpoints.


### Native Expressive integration (2026-12-06)

Both clients use the common MaterialExpressiveTheme, bundled Google Sans Flex and
MotionScheme.expressive. Android compact navigation uses ShortNavigationBar; Desktop
retains its rail/bottom-navigation degradation, keyboard shortcuts and persistent player.
The Android gesture-driven player settles with spatialSlow; Desktop overlays/panels use
spatialDefault. Native controls own press/selection state motion rather than per-screen tweens.

Settings and onboarding use whole-row switch targets; Appearance uses connected native
ToggleButtons, stacking theme choices at narrow widths / large font scales. Desktop category
navigation stays visible at content widths >=1000 dp (224 dp pane). Context menu groups
are native shaped groups; the menu scrolls within a bounded 520 dp height. Track rows stay
flowing rows, not a wall of cards. Offline Home's empty state offers “Browse music” to leave
Offline Only through the existing setting, alongside explicit explanation of saved music.

Android expanded Now Playing places Lyrics and Queue beside the output-device button at the
bottom. All remain >=48 dp targets; activity/Automix status occupies its own row, never
reducing those targets. The focal title uses headlineLargeEmphasized; Desktop roomy titles
use displaySmallEmphasized. Android previous/next use native tonal morphing icon controls; Desktop retains lower-emphasis
native IconButtons for those secondary actions.
Shuffle/repeat stay lower-emphasis controls and Play remains the single primary action.


### Sound and live mixing (2026-12-06)

Playback settings includes one shared device Equalizer section: whole-row enable switch,
wrapping preset choices, five labelled horizontal sliders (±12dB) and Reset. It remains
scrollable on phones and short windows. Boosting bands reserves gain headroom automatically;
turning EQ off preserves the saved curve. This controls the local device's audio only.

During AutoMix, artwork blends the actual outgoing/incoming pair according to live audio
progress. Preload incoming art during prepare. Do not wait for the outgoing natural EOF to
show the incoming identity after a completed fade. Seeking cancels/re-arms the active run.
AUTOMIX/SMART_MIX may reorder the upcoming queue (explicit owner decision); current/history
stay fixed. Display match percentage only when both analyses exist; unknown is not 50% match.

Desktop's fixed side regions (`332 dp` symmetric on `>= 1220 dp`, elastic `wrapContentWidth`
below) must reserve the entire utility row for controls, and `PlayerBar` scopes desktop
`LocalMinimumInteractiveComponentSize` to `32 dp` (`design-system.md` desktop norm) so M3's
`48 dp` mobile floor never pushes `Expand` or the volume slider off-screen. Compact sliders
(`PlayerBar` seek/volume) use a continuous `4.5–6 dp` pill track with a circular thumb
rather than M3's `16 dp` gapped track, which slices short inline volume bars in two.
Secondary activity/Automix/device text occupies a bounded `32 dp` horizontally scrollable
row above the utility controls; in `< 560 dp` mini-player mode a `2 dp` progress line runs
along the top edge and `Previous` (`>= 380 dp`), `Play/Pause`, `Next`, `Queue`, and `Expand`
remain visible.


### Portable sound presets and automatic trimming

Playback settings keeps custom presets next to the factory choices: select a saved name to
apply it, Save preset names the current curve, Delete confirms removal, Import uses the OS
file picker, Export writes a portable JSON document. Import errors preserve all existing
curves and the current sound. Existing names are never silently overwritten. The whole
section scrolls; actions wrap on phones and short desktop tiles.

Skip silence and Skip non-music sections are separate, effective switches. The latter's
supporting text names SponsorBlock and offline marker availability. Both are automatic once
enabled; everyday playback needs no per-track trimming workflow. Do not claim unmarked
spoken scenes have been recognized by the energy/vocal heuristic.
