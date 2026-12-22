# Kasane — Screen Specifications

Normative per-screen contract. Rules: `docs/UX_GUIDELINES.md` · tokens, components, themes, input:
`docs/design-system.md` (**Kasane Studio 2.0**, approved 2026-12-21). Any UI change must match this spec; deviations
require updating the spec first. "States" = loading · empty · error · offline · denied · cancel. Every screen is also
specified for the content cases in `design-system.md` §13 (long and localized text, missing cover, missing lyrics, offline,
font scale) and for Dark, Light and AMOLED themes. Visual layout per form factor is fixed by the approved prototypes
(`docs/design/studio-2.0/README.md`); functional rules below stay in force.

## Global navigation model

| | Android phone | Android tablet | Desktop | Android TV |
|---|---|---|---|---|
| Level 1 | Bottom bar: **Home · Search · Library** (Settings from the Library header) | Rail: **Home · Search · Library**, Settings at the bottom | Sidebar (expanded / compact / hidden): **Home · Search · Library · Settings**, plus playlists | Top tabs: **Home · Search · Library · Settings** |
| Level 2 | Detail screens push over tabs (shared back stack), sheets over content | Detail inside the content pane; list–detail where it fits | Detail pages inside the content pane; sidebar selection stays lit | Detail screens push; Back pops |
| Overlays | Now Playing (full screen) > Queue / Details sheets > Settings/Connect/Downloads | Now Playing stage; persistent Now Playing panel in landscape | Now Playing stage > Up next / Lyrics / Details; Now Playing panel (inline or drawer) | Now Playing stage; Up next on D-pad down |
| Account | Avatar in the Home top bar → Profile | Avatar at the bottom of the rail | Account row at the bottom of the sidebar | Avatar in the tab bar |
| Back | Gesture/button pops detail → sheet → tab; never exits to launcher from level 1 | same | Esc / Alt+← / back button; never closes the window | Back pops; never exits from level 1 |

Desktop panels (sidebar, Now Playing panel): preference stored between launches, effective state adapts to the window;
rules in "Desktop panels" below and `design-system.md` §10.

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

**Android vs Desktop.** Android: bottom search dock above the player and navigation. Desktop: window toolbar field,
with an inline field in narrow windows. Ctrl+K and Ctrl+F focus search. Right-click opens item actions.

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

**By platform.** *Phone:* full-screen stage, swipe-down or chevron dismiss; clean cover inset 24 dp, lyrics block with the
current line wiped (wraps, never clipped), title, seek, transport, bottom row (device · Smart Mix next-step · queue); queue
and Track details are sheets. *Phone landscape:* cover left, controls right. *Tablet:* centred stage (portrait, queue strip
below) or cover + large lyrics (landscape). *Desktop:* full-window stage — cover and transport left, lyrics centre, a
switchable side (Up next · Lyrics · Details) right; opening or hiding a side never collapses Now Playing; the chevron, Esc
or dragging the header closes it; all shortcuts stay active. *TV:* cover left, lyrics and transport right, focus on Play,
Up next on D-pad down.

**Track details** (track menu → Track details; `I` on desktop): album, release, length, **tempo (BPM)**, **key**,
availability on this device. BPM and key appear nowhere else in the main player. No lyrics: the lyrics area shows "No lyrics
for this song / Playback is not affected / Search other sources". No cover: placeholder of the same shape.

**Forbidden.** Codec/format/bitrate labels · stream URLs · resolver names · "audio
session" internals · queue displayed as cards · decorative visualizer that adds noise
without state.

## 5. Mini-player / Player bar

**Purpose.** Persistent playback presence: see + control without losing context.

**Scenarios.** Pause from any screen · see current track · tap → Now Playing · swipe
away to stop (Android).

**Hierarchy (Android).** Floating strip (inset 8 dp) above the bottom nav: artwork · title/artist · play/pause ·
next. Progress is the **wipe**: the strip and its text change colour together up to the playback position; no separate
progress line. Swipe-down = stop & clear.

**Hierarchy (Desktop).** Full-width bottom bar: artwork + title (wiped) + artist + like (left) · transport center (shuffle ·
prev · play/pause · next · repeat) with seek and times below · right: lyrics · queue · devices · volume. A Now Playing side
panel next to the bar never repeats transport or seek.

**States.** Hidden when queue empty. Buffering: spinner on play button. Remote:
"Playing on <name>" label instead of device icon. Offline: same (saved music plays).

**Forbidden.** Progress bar occupying a second row on Android · more than 3 actions inside the
Android strip · auto-hiding it while something plays · duplicated transport controls on one screen.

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

**Structure (inset grouped lists, one surface per section — no card walls; tablet and desktop: master–detail):**

1. **Account** — mirrors Profile: avatar row, sign-in state and actions.
2. **Appearance** — Theme (System/Light/Dark) · Accent (Auto / channel default / presets /
   custom Hue + Chroma) · Monet palette style (`Vibrant` / `Tonal` / `Expressive` /
   `Fidelity` / `Neutral`) + neutral vs tinted surfaces toggle · Theme **System / Light / Dark / AMOLED** · *desktop only:*
   Interface scale slider + Reset + Ctrl±/Ctrl0 hint, **Window layout** (Sidebar: Expanded / Icons / Hidden · Now Playing
   panel switch · Remember layout switch · Reset layout).
3. **Playback & Automix** — Autoplay; Automix mode selector (`Off` / `Gapless` /
   `Crossfade` / `Automix` / `Smart Mix`) with plain-language 1-line descriptions,
   contextual fade-duration slider (`2–12 s`), **Smart Mix vibe** selector (`Auto`
   delegating to Session Mood · `High energy` · `Chill` · `Instrumental` · `Night drive`),
   Smart Mix matching style (`Smooth` / `Balanced` / `Experimental`), manual mood
   strength, and `Offline library only` candidate-source toggle; quality/network choices
   *only if* they map to a user-visible outcome ("Download over Wi-Fi only" — never
   codec names). Active non-`Off` modes show a compact status pill in Now Playing
   (including the chosen vibe when set, tappable to switch or turn off). In the queue,
   auto-picked and actively transitioning tracks show a compact, jargon-free transition
   indicator: `% match` compatibility and the human-language transition tool (`Smooth blend` / `Beat cut` / `Echo fade` —
   never raw enum names), or `Simple blend` when Automix/Smart Mix is active and analysis has not completed yet. Measured
   `BPM` and key are not shown in the list; they appear in the disclosure and in Track details (only when analyzed).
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

**By platform.** Phone: full-screen overlay, pinned top bar, back to previous. Tablet and desktop: master–detail — the group
list (260–300 dp) on the left, the selected group on the right; at ≥ 1100 dp content width the detail uses two columns.
Narrow desktop: the detail with a back arrow to the group list. TV: group list left, large rows right, focus on rows.

**Forbidden.** mpv/engine version strings · absolute data paths · "prototype" wording ·
Secret Service/keystore details · per-resolver/per-endpoint toggles · raw enum or
protocol names · a setting that changes nothing visible · cards around every row.

---

## Adaptivity & Tiling Degradation (all platforms, normative)

Layout follows the window class **and** the platform, never the pixel count. Width classes: compact `< 600 dp`, medium
`600–839`, expanded `840–1199`, large `≥ 1200`; a short-height guard applies below `480 dp`. Tiling compositors (`niri`,
Sway, Hyprland) force arbitrary window geometry and must never produce crashes or unreachable controls. Composition per
form factor is fixed in `design-system.md` §8 and shown by the approved prototypes.

- **Artwork never inflates with the screen.** Shelf and grid covers stay 130–200 dp; wider windows fit more columns
  (`content width / (cover + 16 dp)`). Hero artwork in Now Playing is capped (phone width − 48 dp, tablet 460–500 dp, desktop
  400–560 dp). Controls live in a bounded column; freed width is margin, never stretched buttons.
- **Phone layouts are the baseline** and are not stretched: tablet, desktop and TV have their own compositions.
- **No repeated controls.** Transport and seek appear once per screen: a Now Playing panel beside a player bar shows
  artwork, title, lyrics and Up next only.
- **Priority survival on forced desktop resize (tiling WMs):**
  1. *Primary navigation and core transport (`Play/Pause`, `Queue`, `Expand/Minimize`, `Back`) survive last* and never clip
     off-screen at any size.
  2. *Secondary status chrome yields first:* in the player bar, status pills yield below `1140–1320 dp`, the inline volume
     slider yields below `920 dp`, and below `560 dp` the bar compacts to a `62 dp` mini-player (artwork + title, previous,
     play/pause, next, queue, expand). Yielded controls stay reachable inside Now Playing.
  3. *Sidebar:* follows the Desktop panels rules below; below `560 dp` it is replaced by the bottom navigation bar; at
     `≥ 560 dp` with `< 460 dp` height the compact sidebar scrolls vertically so Settings never clips.
  4. *Side panels (`Now Playing`, `Queue`, `Lyrics`, `Details`):* below the widths in "Desktop panels" they open as a bounded
     overlay drawer instead of squeezing the primary pane.
  5. *Short-height tiles (`< 440 dp`):* Now Playing keeps cover-left / controls-right whenever width ≥ `540 dp` and scrolls
     its control deck; pinned collection headers compact to one row. Floating WMs receive an advisory `480×360 dp` minimum.

### Desktop panels (sidebar and Now Playing panel)

- **Sidebar states:** Expanded (232 dp; 260 dp at `≥ 1700 dp`; labels, shortcuts, playlists) · Compact (64 dp; icons, small
  playlist covers, tooltips with label and shortcut) · Hidden.
- **Now Playing panel:** Shown (380 dp) · Hidden; independent of the sidebar.
- **Controls:** toolbar button for the sidebar (left of back/forward) and for the panel (right end); `Ctrl+B` switches
  Expanded ⇄ Compact (from Hidden: Expanded); `Ctrl+Shift+B` hides/restores the sidebar; `Ctrl+J` toggles the panel. The
  sidebar button's menu lists Expanded / Icons only / Hidden and the panel, with key caps, plus Reset layout.
- **Persistence:** `ui.sidebar` and `ui.nowPlayingPanel` are saved in the desktop settings and restored at launch. They hold
  the *preference*; width adaptation changes only the *effective* state and never rewrites the preference.
- **Adaptation** (`adaptPanels`, pure; content minimum `640 dp`; priority content → Now Playing panel → sidebar width): the
  panel is inline only if `window − icon sidebar − 380 ≥ 640`, otherwise a drawer with a scrim (Esc or outside click closes);
  the sidebar is Expanded only if `window − 232 (260 at ≥ 1700) − inline panel ≥ 640`, otherwise Compact; Hidden stays hidden;
  below `560 dp` navigation moves to the bottom bar; growing the window restores the preferred state.
- **Animation:** width changes use the panel spring (220 ms); labels fade in a fixed-width inner layout; Reduce motion → cut.
- **Accessibility:** toggles have labels and expose expanded/collapsed state; a hidden panel leaves the focus order.

### Android TV

Top tab bar, 40 dp overscan-safe margins, text ×1.22, one visible focus (3 dp ring; focused tiles scale 1.07), a remote-key
legend at the bottom, on-screen keyboard in Search, Now Playing with focus on Play. Every action is reachable with the
D-pad; Back pops the screen and never exits from level 1; Play/Pause works everywhere. TV runs the same playback service as
the phone app; it adds no TV-only business logic.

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

## Studio 2.0 foundation

Tab content uses critically damped effects springs; panels, Now Playing and sheets use spatial springs; the wipe is linear and
bound to real playback time. Preserve all window degradation and breakpoints above. Shapes must not increase the minimum
width needed by player controls.

Collection header playback actions: primary **Play** (paper) with **Shuffle**/**Mix** as Quiet buttons; Android keeps the
separate More action and 48 dp targets. Main transport uses the shared play/pause morph on every platform; Play is the single
accent-filled control, previous/next are low emphasis. Expanded transport is 72–84 dp on roomy layouts (46 dp in short
desktop layouts); shuffle/repeat stay lower emphasis. Volume is a compact utility row (≤ 280 dp). Lyrics, queue and device
actions stay explicit, accessible and ≥ 48 dp on touch; activity/Automix status occupies its own row and never reduces
them. Short portrait desktop Now Playing reserves height for transport before sizing artwork.

Settings and onboarding use whole-row switch targets; theme choices stack at narrow widths and large font scales. Context
menus are one solid grouped surface. Track rows stay flowing rows, not a wall of cards. Offline Home's empty state offers
"Browse music" to leave Offline Only through the existing setting, alongside an explanation of saved music. Android expanded
Now Playing places Lyrics and Queue beside the output-device button at the bottom. Visual specifics (type, colour, shape, marks,
themes, input) are in `design-system.md`.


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

Desktop's fixed side regions (`332 dp` symmetric on `>= 1220 dp`, elastic below) must reserve the entire utility row for
controls, and desktop controls use the compact 36–40 dp sizes so a mobile 48 dp floor never pushes `Expand` or the volume
slider off-screen. Compact sliders (`PlayerBar` seek/volume) use a continuous `4 dp` rounded track with a circular thumb.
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
