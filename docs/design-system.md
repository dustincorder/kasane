# Kasane Studio 2.0 — design system

**Status: approved 2026-12-21.** This document is the normative target for all Kasane UI. The code still
implements Studio 1.0 on top of Material 3; screens move to Studio 2.0 in the order given in
[`STUDIO_2_MIGRATION.md`](STUDIO_2_MIGRATION.md). Until a screen is migrated its current behaviour stands, but **new
UI must be written against this document and must not add Material 3 usage.**

Kasane Studio is a universal design system. It has three layers and the lower layers know nothing about the upper ones:

1. **Studio Core** — tokens, type, shape, motion, input model and generic components (button, chip, switch, slider,
   list row, menu, sheet, navigation, focus). No music concepts, no Kasane branding.
2. **Kasane brand layer** — Teto Red and Nightly Blue accents, the spiral logo, the **wipe**, state marks, the play
   morph, Kasane Teto in onboarding and About.
3. **Platform shells** — Android phone/tablet shell, Android TV shell, Linux desktop shell. They compose the same
   components into different layouts. A phone layout is never stretched onto a larger screen.

Studio is built on **Compose Foundation only** (`foundation`, `ui`, `animation`, `runtime`). It does not depend on
`androidx.compose.material3`, `material-icons`, or any Material type in a public API. Colour science (HCT) comes from
`material-color-utilities` (pure Kotlin); the `material-kolor` artifact is not used because it depends on Material 3.

Lineage: Cupertino calm (space, large titles, inset grouped lists), Material 2 flatness (no shadows, one hairline),
Material 3 usability (48 dp targets, explicit selected/focus states), Expressive physics (shape morphs, springs). Craft
references: Linear, Raycast, Geist. Icons follow the Lucide / Phosphor geometric grid.

Visual reference: the approved prototypes (all form factors, three themes) are kept in the design lab, see
[`design/studio-2.0/README.md`](design/studio-2.0/README.md). Where this text and a render disagree, this text wins and
the render is regenerated.

Sources of truth in code (target): module `:studio` (tokens, themes, components, icons, motion), `docs/design-tokens.json`
for platform-neutral values, `docs/UX_GUIDELINES.md` for principles, `docs/SCREEN_SPEC.md` for screens.

## 1. Themes and colour

Three themes. **Dark** is the default on Android phone, TV and desktop; **Light** and **AMOLED** are first-class, not
inversions. System follows the OS (AMOLED is chosen explicitly, or as the dark variant when "Pure black" is on).

### Neutral ramp

An 11-step ramp with stable *meaning* across themes. Code uses the role name, never a hex value or an index.

| Step | Role | Dark | Light | AMOLED | Use |
|---|---|---|---|---|---|
| z0 | `stage` | `#06060C` | `#FFFFFF` | `#000000` | Full-screen Now Playing, window title bar |
| z1 | `ground` | `#0A0A13` | `#F6F5F9` | `#000000` | App background |
| z2 | `raised` | `#10101C` | `#FFFFFF` | `#0A0A0F` | Grouped lists, side panels, player bar, menus, sheets |
| z3 | `control` | `#171726` | `#ECEBF2` | `#14141C` | Chips, mini-player, hover and selected fills, search field |
| z4 | `track` | `#1F1F31` | `#E1E0EA` | `#1C1C28` | Slider and progress tracks, switch off-track |
| z5 | `line` | `#2A2A40` | `#D0CFDC` | `#292938` | 1 dp hairlines, quiet button outline |
| z6 | `lineStrong` | `#3F3F58` | `#B4B3C4` | `#3F3F58` | Outline of focused field, key caps, dimmed lyric lines |
| z7 | `inkFaint` | `#5E5E78` | `#8D8CA0` | `#5E5E78` | Decorative only (placeholders icons, chevrons). **Never text that carries meaning** |
| z8 | `inkSecondary` | `#8A8AA2` | `#5E5D74` | `#8A8AA2` | Artists, metadata, idle icons, captions |
| z9 | `inkBody` | `#BDBDCC` | `#3B3A4E` | `#BDBDCC` | Descriptions, idle navigation, icon buttons |
| z10 | `inkPrimary` | `#F3F2F8` | `#14131C` | `#F3F2F8` | Titles, selected states, selected chip fill |

Contrast (WCAG 2.x): `inkPrimary` on `ground` 17:1 (dark) / 17:1 (light); `inkBody` 10:1; `inkSecondary` ≥ 5.9:1 on
`ground` and ≥ 5.3:1 on `control` in every theme. `inkFaint` is ≈ 3:1 and is used for non-text only. Text must use
`inkSecondary` or stronger.

Elevation is the ramp plus a hairline. There are no drop shadows. Menus, sheets and dialogs are `raised` with a 1 dp
`line`; the floating mini-player is `control` on `ground`.

### Brand colours

| Role | Dark | Light | Use |
|---|---|---|---|
| `sung` | `#FF4870` | `#C8203F` | Accent **text and glyphs**: the playing title, the wipe fill, the playing marker, the next-step value in Smart Mix |
| `fill` | `#D42A52` | `#D42A52` | Accent **surfaces**: the play button, switch on-track, seek and progress fill, destructive confirm. White on `fill` is 4.9:1 |
| `voice2` | `#5C9DFF` | `#2A62D8` | The second voice: the incoming Automix track, another Connect device, saving progress, links to devices |
| `paper` | `#F2EEE4` | `#15131C` | Primary action surface (Play, Resume, Sign in) and the focus ring |
| `paperInk` | `#15120F` | `#F6F5F9` | Text on `paper` (16:1) |
| `wipeTint` | `#2A1124` | `#FBE4EB` | Background behind the wiped part of the mini-player |

`sung` is 6.0:1 (dark) / 5.2:1 (light) on `ground`.

**Channels.** Stable uses Teto Red (seed `#DF2B52`); Nightly swaps the roles: Nightly Blue (seed `#4F8BE8`) becomes
`sung`/`fill` and a lightened Teto Red becomes `voice2`. User accent presets and Monet seeds are reduced to the same
three roles (`sung`, `fill`, `voice2`) by HCT with the contrast limits above enforced; a seed that cannot meet them is
adjusted in tone, never accepted as is.

### Where the accent may appear

Allowed: the play morph button, switch on-state, seek/progress fill, the playing title and marker, the wipe, focus
indication on TV and the search caret. **Primary actions use `paper`, not the accent.** Never: selected navigation,
selected tabs/chips/segments (those use `inkPrimary` fills), section headings, list-row backgrounds, icon tiles, banners,
links, status text. Status: `error` is `#FF6B7A` dark / `#B3261E` light on `ground`, always with an icon.

## 2. Typography

**Google Sans Flex** (bundled, OFL 1.1) with its axes: `wght` 1–1000, `wdth` 25–151, `opsz` 1–144, `ROND` 0–100.
Android sizes are `sp`, desktop sizes are logical px scaled by the interface-scale setting (0.8–1.5), TV multiplies by
1.22. Numbers use tabular figures. No monospace anywhere in user-facing text. No uppercase tracked labels.

| Role | Size / line | `wght` · `wdth` · `opsz` | Tracking | Use |
|---|---|---|---|---|
| `hero` | 34 / 38 | 800 · 116 · 144 | −0.02 em | Page titles on tablet/desktop, artist name in top result |
| `h1` | 26 / 30 | 800 · 114 · 96 | −0.015 em | Sub-page titles, artist name on phone |
| `stage` | 27 / 32 | 820 · 112 · 72 | −0.01 em | Current lyric line on phone |
| `h2` | 20 / 24 | 740 · 112 · 32 | −0.01 em | Section headings |
| `titleW` | 16 / 21 | 740 · 114 · 20 | 0 | Mini-player title, group titles |
| `title` | 16 / 21 | 620 · 103 · 18 | 0 | Track and card titles, row titles |
| `body` | 14 / 19 | 430 · 100 · 14 | 0 | Descriptions, artists |
| `small` | 13 / 17 | 450 · 100 · 12 · tnum | 0 | Durations, captions, romanised lyrics |
| `label` | 13 / 16 | 600 · 104 · 12 · tnum | 0 | Buttons, chips, segments |
| `tiny` | 11 / 14 | 560 · 104 · 10 · tnum | +0.01 em | Navigation labels |
| `code` | 11 / 13 | 700 · 72 · 12 · tnum | +0.05 em | Keyboard shortcuts (key caps) |

Rules: weights never exceed 1000 and display roles are the only ones above 800. Text never shrinks to fit; it wraps
(titles in detail views and lyrics, up to 4 lines) or ellipsizes (rows, captions, one line). Line height is part of the
role. Text containers never have fixed widths: they grow with the language (+40 % German/Russian headroom) and with the
system font scale up to 200 %.

## 3. Shape, space, borders

| Token | Value | Use |
|---|---|---|
| `rCover` | 10 dp | Artwork in rows and shelves (8 dp below 40 dp; 16–24 dp for hero artwork) |
| `rCard` | 16 dp | Grouped lists, cards, side panels, menus (14 dp), sheets (24 dp top corners) |
| `rButton` | 14 dp at 44 dp height, scales with height | Buttons, segmented container (12 dp) |
| `capsule` | 50 % | Chips, search field, mood pill, nav-bar indicator tick |
| `circle` | — | Avatars, switch track and thumb, drag handle, icon-button hover |

Spacing is a 4 dp grid. Page gutters: 20 dp phone, 28–32 dp tablet and desktop, 40 dp (overscan-safe) TV. A group inside
a screen is one surface; groups are separated by 1 dp hairlines, never by nested cards.

## 4. Artwork and state marks

**Artwork is clean.** Covers carry no overlays, strips, badges, gradients or text added by the app. The only things
drawn on artwork are the hover play glyph on desktop (a scrim and a 45 % play glyph) and the TV focus ring around it.

A **missing cover** is replaced by a placeholder of the same shape: `control` surface with a `Music` glyph in
`inkFaint` (artists: a circle with `User`). Layout never changes when art is missing or loads late.

**State marks** are compact indicators in the text line, never on the cover:

| State | Mark (16 dp in rows, 14 dp in captions) | Placement |
|---|---|---|
| Playing | three rising bars, `sung` | right of a row, left of the time; before the caption title in shelves |
| Saved on this device | `CheckCircle` outline, `inkBody` | same |
| Saving | 2 dp progress ring, `voice2` over `track` | same; the caption may also wipe the track title in `voice2` |
| Unavailable offline | row dimmed to `inkSecondary`, `CloudOff` glyph | row trailing |
| Error | `Warning` glyph and one line of text | row trailing / banner |

Marks are accompanied by text or an accessibility label; colour is never the only carrier.

## 5. The wipe

The wipe is Kasane's signature: progress is *sung*. A line of text is drawn twice, in `inkPrimary` and in `sung`, and the
`sung` copy is revealed in reading order in proportion to progress.

- **Where:** the playing row's title, the mini-player (the whole strip and its text change colour together to
  `wipeTint`/`sung`), the current lyric line, the saving caption, the Automix pair (outgoing `sung`, incoming `voice2`).
- **Timing:** linear in time, never eased, driven by the real playback position. Paused → static.
- **Wrapping text:** whole lines fill first, the current line fills left to right; nothing is ever clipped. Lyrics may use
  up to 4 lines per synced line.
- **Right-to-left:** the wipe runs right to left.
- **Reduce motion:** the wipe stays (it is state, not decoration); lyric scrolling becomes a cut.
- Never used for decoration, loading shimmer or non-time values.

## 6. Components

All visible controls live in `:studio` and exist on every platform. Sizes are phone/desktop; TV scales by 1.22 and every
interactive component has a **focus** state (§12).

| Component | Spec |
|---|---|
| Button | Height 40 / 44 / 48 (compact desktop 36), radius `rButton`, `label` +8 %. **Paper** (primary: `paper` fill, `paperInk` text, at most one per region), **Red** (`fill`, white text; destructive and the sign-in call to action), **Quiet** (`control` fill, 1 dp `line`). Optional 18 dp leading icon. Disabled 38 %. |
| IconButton | 48 dp hit area (desktop 36–40), 20–24 dp glyph, `inkBody`; hover adds a `control` circle; toggled = `inkPrimary` glyph. |
| PlayButton | 44–80 dp. Playing = rounded square (radius 30 % of size), paused = circle, `fill` with white glyph; the shape morphs on a spring (§9). The only accent-filled transport control. |
| Chip | Height 34 (desktop 30–32), capsule, `control` fill, `label`; selected = `inkPrimary` fill with `ground` text. Hit area 48 dp via padding. |
| Segmented | `control` container, radius 12, 3 dp inset, selected segment `inkPrimary` fill; labels use `tiny` +10 % when there are more than 4 options. |
| Search field | Capsule, 40 (desktop) / 52 (phone dock) dp, `control` fill; focus adds a 2 dp `lineStrong` outline; trailing key cap hint on desktop. |
| Switch | 50 × 30 dp, circle; on = `fill` track + white thumb, off = `track` + `inkSecondary` thumb. Whole-row hit target. |
| Slider / seek | 4 dp track (`track`), fill `sung`; thumb `inkPrimary` 7–8 dp radius, shown on touch, hover or focus. Settings sliders: `fill`. |
| List row | 56–72 dp, cover 48 + title (`title`) + artist (`body`, `inkSecondary`) + marks + time. Hover/focus: `control` surface, radius 12, play glyph over the cover (desktop). |
| Shelf item | Cover + caption (mark + `title`) + subtitle. |
| Group (inset grouped) | `raised` surface, radius `rCard`, rows 56 dp+ separated by inset 1 dp hairlines, optional `label` header. Used for Settings and Track details. |
| Key cap | `code` text, 1 dp `lineStrong`, radius 5. Shows shortcuts next to their actions. |
| Tooltip | `inkPrimary` fill, `ground` text (`label`), 8 dp radius, optional key cap; appears after 500 ms hover or on keyboard focus, to the side of the control; one at a time; never covers the control. |
| Menu | `raised`, 1 dp `line`, radius 14, rows 36 dp (desktop) / 48 dp (Android bottom sheet), check column, key caps; stays inside the window with an 8 dp margin and scrolls internally. |
| Sheet / dialog | `raised`, radius 24 top (sheet) / 16 (dialog), drag handle 36 × 4 dp, `h2` title, actions: Quiet dismiss + Paper (or Red) confirm. Used only when interruption is required. |
| Navigation bar (phone) | 64 dp + gesture inset, 3 destinations, selected = filled glyph + `inkPrimary` label + 18 × 3 dp `fill` tick above the icon; idle = outline glyph, `inkSecondary`. |
| Navigation rail | 64–88 dp, icon above `tiny` label (labels optional), 3 dp `fill` spine on the leading edge when selected. |
| Sidebar (desktop) | §10. Expanded 232 dp (260 dp ≥ 1700 dp), Compact 64 dp, Hidden. |
| Mini-player | Floating strip inset 8 dp, 64 dp high, radius 18, `control` surface, wipe across the strip, play/pause + next. 56 dp on short landscape. |
| Player bar (desktop) | 84 dp (62 dp compact): track · transport + seek · lyrics/queue/devices/volume. |
| TV tab bar | Top, destinations as capsules; selected = `inkPrimary`; legend of remote keys at the bottom. |
| Empty / no-content state | 44 dp `control` square with a glyph, `titleW` title, `body` explanation, one Quiet or Paper button. |
| Banner | `raised`, 1 dp `line`, radius 12, 16 dp icon, `body`, optional button. No tinted fills. |

## 7. Icons

24 × 24 grid, 1.75 px round strokes (2.0–2.25 for the selected state), Lucide/Phosphor geometry in `KasaneIcons`. Selected
navigation destinations use filled silhouettes with their counters cut out. Sizes: 16 inline, 18–20 desktop, 22–24 phone
and transport. Panel toggles: `PanelLeft`, `PanelRight`. **Mirroring:** directional glyphs (back, chevrons, panel
toggles) mirror in right-to-left; media transport glyphs (play, next, previous) never mirror.

## 8. Layout and adaptivity

Layouts are chosen by window class **and** platform, not by pixel count. Window classes (width): compact < 600 dp,
medium 600–839, expanded 840–1199, large ≥ 1200; a short-height guard applies below 480 dp. Platform shells:

| Form factor | Navigation | Panes | Now Playing |
|---|---|---|---|
| Phone portrait | bottom bar (3) + floating mini-player | 1 | full screen, cover inset 24 dp |
| Phone landscape | rail 72 dp; mini-player inside content | 1–2 columns | cover left, controls right |
| Tablet portrait | rail 88 dp | 1, wider grids, master–detail Settings | centred stage, queue strip below |
| Tablet landscape | rail + persistent Now Playing panel 340 dp | 2–3 | stage with large lyrics |
| Desktop wide (≥ 1700) | sidebar 260 + player bar + optional Now Playing panel 380 | 2–3 | full-window stage with Up next / Lyrics / Details |
| Desktop (1100–1699) | sidebar 232 + player bar + optional panel | 2 | same |
| Desktop narrow (< 900) | icon sidebar 64 + compact bar | 1 | stacked stage |
| Android TV | top tabs | 1–2 | stage with lyrics, focus on Play |

Rules: **artwork never inflates** (shelf covers stay 130–200 dp and wide windows fit more columns); transport and
navigation survive last on any forced resize (tiling compositors included); a controls row is never repeated (a
Now Playing side panel next to a player bar shows no transport or seek); sheets, drawers and overlays take over below the
widths where inline panes would squeeze content under 640 dp.

## 9. Motion

Springs, not tweens: spatial springs (panels, sheets, stage; stiffness 380, damping 0.82) and critically damped effects
springs (hover, press, selection, opacity, colour). Press = 2 % compression and a fill change. Shape morphs (play ↔ pause)
use the spatial spring. Stage opens from the mini-player cover in 260 ms emphasized-decelerate. **Panel width changes**
animate 220 ms (spring damping 0.9, stiffness 380); labels fade out over the first 40 % and fade in over the last 40 %
and live in a fixed-width inner layout so text never wraps mid-animation. **Reduce motion** replaces slides and morphs by
cuts or 120 ms fades; the wipe and real progress stay. No decorative loops.

## 10. Desktop panels

Two independent, collapsible panels. The user's **preference** is stored; the **effective** state is derived from the
window width and never overwrites the preference.

| Panel | States | Toggle |
|---|---|---|
| Sidebar (navigation) | **Expanded** (labels, shortcuts, playlists) · **Compact** (64 dp: icons, small playlist covers, tooltips) · **Hidden** | Toolbar button (left of back/forward) and `Ctrl+B` switch Expanded ⇄ Compact (from Hidden: Expanded); `Ctrl+Shift+B` hides or restores; the button's menu lists all three states with key caps |
| Now Playing panel | **Shown** · **Hidden** | Toolbar button (right end) and `Ctrl+J`; also a close button when it is a drawer |

- **Persistence.** `ui.sidebar = expanded | compact | hidden` and `ui.nowPlayingPanel = shown | hidden` are stored in the
  desktop settings file and restored at launch. "Reset layout" in the menu and in Settings → Window layout restores
  Expanded / Hidden. Layout is not synchronised between devices.
- **Width adaptation** (content minimum 640 dp; implemented by `adaptPanels` in `:studio`, a pure function of window
  width and preference; priority: content, then the Now Playing panel, then the sidebar width):
  1. The Now Playing panel is inline only if `window − icon sidebar (64, or 0 when hidden) − 380 ≥ 640`; otherwise it opens
     as a **drawer** over the content with a scrim (closes on Esc, outside click, or the toggle).
  2. The sidebar is Expanded only if `window − 232 (260 at ≥ 1700) − inline panel ≥ 640`; otherwise it renders Compact. A
     Compact preference never grows to Expanded.
  3. Hidden stays hidden. Below 560 dp navigation moves to the bottom bar (the sidebar is not drawn).
  4. Growing the window restores the preferred state with the same animation.
- **Animation.** Width changes use the panel spring (§9). Compact-mode transitions never reflow text mid-animation.
- **Tooltips.** In Compact each navigation item and the toolbar toggles show a tooltip (label + shortcut) after 500 ms of
  hover or on keyboard focus.
- **Accessibility.** Toggles are real buttons with labels ("Collapse sidebar, Ctrl B"), their state is exposed
  (expanded/collapsed), focus order is toolbar → sidebar → content → panel, and a hidden panel is removed from the focus
  order.
- **Window layout** (Settings → Appearance): sidebar segmented Expanded / Icons / Hidden, Now Playing panel switch,
  "Remember layout" switch.

## 11. Input

| Input | Rules |
|---|---|
| Touch | 48 dp hit areas (chips are 34 dp visually); search, transport and the mini-player sit in the thumb zone; gestures (swipe, drag handle, predictive back) accelerate but are never the only way. |
| Mouse | Hover: `control` surface, play glyph over the cover, row actions, seek thumb; right-click opens the track menu; cursors follow the control; tooltips (§6); wheel scrolls lists and, with Shift, shelves. |
| Keyboard | Every destination and panel has a shortcut shown in the UI: `Ctrl+1` Home, `Ctrl+K` Search, `Ctrl+3` Library, `Ctrl+,` Settings, `Ctrl+B` sidebar, `Ctrl+Shift+B` hide sidebar, `Ctrl+J` Now Playing panel, `Space` play/pause, arrows seek, `L` lyrics, `Q` queue, `I` track details, `M` mute, `Esc` close/back, `Ctrl±` interface scale. Focus ring 2 dp `inkPrimary`; Tab order follows reading order. |
| Remote (TV) | D-pad moves one focus; OK activates; Back closes the stage or the screen and never exits from level 1; Play/Pause works everywhere; a legend of keys is shown at the bottom; voice search on the Mic key. |

## 12. Focus

Focus is always visible and never colour-only. Phone/desktop: 2 dp `inkPrimary` ring (radius of the control + 2). TV:
3 dp `paper` ring around the focused item; focused tiles scale by 1.07 and their titles wipe to `sung`; the primary control
(Play) uses a `sung` ring. Exactly one element is focused. Focus never moves on its own.

## 13. Content robustness (required for every screen)

- **Localization.** All strings are resources. Layouts must survive +40 % text length, CJK and Arabic scripts (no
  letter-spacing on non-Latin scripts), mixed-script titles, and right-to-left layout direction (leading/trailing, not
  left/right; directional icons mirror; the wipe runs right to left).
- **Long text.** Rows: one line, ellipsis. Titles in headers, Now Playing and details: up to 2 lines. Lyrics: wrap up to
  4 lines, never clipped. Settings rows: up to 2 lines of supporting text. Text never overlaps controls.
- **Missing data.** No cover → placeholder (§4). No artist → the line is omitted, row height unchanged. No lyrics → the
  lyrics area shows the empty state ("No lyrics for this song", "Playback is not affected", Search other sources). No
  internet → offline states from `SCREEN_SPEC.md`; saved music stays playable.
- **Font scale.** Up to 200 % without clipping; rows grow; two-line titles replace ellipsis only in details.
- **Track details.** Technical musical facts (tempo in BPM, key, length, release, availability) live in *Track details*
  (track menu → Track details; `I` on desktop), not in the main player or lists. Queue rows may show a compact transition
  indicator (blend icon, "Smooth blend", % match); its disclosure explains tempo and key in plain language.

## 14. Accessibility

WCAG AA contrast in all three themes (§1), 48 dp targets on touch, visible focus, full keyboard operation on desktop and
full D-pad operation on TV, content descriptions on every icon-only control, state marks with accessible labels, text
scaling to 200 %, Reduce motion honoured, no information carried by colour alone.

## 15. Forbidden

Gradients, glows, glass, decorative backgrounds, drop shadows, coloured side strips or spines on artwork, vertical text,
badges over artwork, accent-tinted fills, coloured icon tiles, nested cards, ExtraBold-plus display outside the roles,
uppercase tracked labels, monospace text, emoji labels, pulsing or looping decoration, equaliser animations that convey
no state, Material 3 components, and any text that shrinks to fit. If an element does not encode information or
affordance, remove it.

## 16. Implementation notes

- Target module layout: `:studio` (tokens, themes, components, icons, motion; common code; no dependency on `:shared`),
  `:ui` (screens and presenters), `:app`, `:desktop`. See `STUDIO_2_MIGRATION.md`.
- Themes are values of one `StudioTheme` provided through composition locals; components read roles, never hex values.
- Deterministic screenshot tests (phone, tablet, desktop, TV × Dark/Light/AMOLED × key states) guard the system; the
  approved prototypes are the baseline for the first goldens.
- The desktop `--render` harness (`KASANE_RENDER_WIDTH`, `KASANE_RENDER_HEIGHT`) remains the way to produce deterministic
  desktop frames; it does not prove a live window.

## Appendix — legacy Rose palette (frozen Tauri client only)

The Rust/Svelte client is frozen (decision D1) and keeps its old palette; do not port it to the Kotlin clients:
`Kasane Rose #EF5C7D` · `Kasane Crimson #D52F58` · `Kasane Wine #790F32` · `Wine Subtle #2B121B` · `Background #0C0D10` ·
`Surface #14151B` · `Text Primary #FFFFFF` · `Text Secondary #9E9E9E`.
