# Kasane UX Guidelines

Normative UX rules for the Kotlin clients: Android phone and tablet (`:app`), Android TV (planned, same app) and Linux
desktop (`:desktop`). Consulted **before** any UI change. Screen-level requirements live in `docs/SCREEN_SPEC.md`; tokens,
components, themes and input in `docs/design-system.md` (**Kasane Studio 2.0**, approved 2026-12-21; migration order in
`docs/STUDIO_2_MIGRATION.md`).

References used: YouTube Music, Spotify, Apple Music, Metrolist, InnerTune, SimpMusic — as patterns, not layouts to
copy. Kasane has its own visual identity (the wipe, clean artwork, state marks); craft references are Linear, Raycast and
Geist, not their look.

## 1. Design from user scenarios, not from the API

The user wants to *listen to music*: find something, play it, manage what's playing, keep
their library. Screens are organized around those jobs.

- **Do**: "Liked songs", "Play", "Save for offline", "Play next".
- **Don't**: expose backend entities — `CatalogKind` filter chips labelled `SONG`/`ALBUM`,
  per-resolver toggles, per-endpoint screens. If a control maps 1:1 to an API parameter,
  it probably doesn't belong in the main UI.
- One feature = one place in the UI. Playback mode, stream format, cache internals are
  implementation details; the app picks sane defaults.

## 2. No technical detail in the main UI

Never surface internals in user-facing copy: codec/container names, bitrates, `itag`,
stream URLs, resolver/source names (SABR, HLS, InnerTube), mpv version, file paths,
session/token state, request diagnostics, internal IDs.

- **Do**: "Can't play this song. Retry" / "Offline — playing saved music".
- **Don't**: "Decoded by mpv (0.38.0)", absolute `~/.local/share/...` paths, "Secret Service
  unavailable" (current desktop violations — fix on next pass).
- Diagnostics belong in logs or an opt-in "Diagnostics" block at the bottom of About —
  collapsed, plainly labelled, excluded from everyday copy.

## 3. Everyday actions stay close

Play, pause, next, queue, like, save, search — reachable in one tap/click from wherever the
user is. Rare actions move deeper (progressive disclosure: menu → sheet → sub-screen).

- Persistent surfaces: bottom nav (Android) / rail (desktop), mini-player on Android,
  player bar on desktop.
- **Don't** bury daily actions in Settings or three-level menus. **Don't** strip useful
  features for minimalism — depth ≠ deletion.

## 4. Plain, short names

Use the user's words: "Liked songs", "Saved", "History", "Devices", "Appearance".
No explaining the obvious: a Play button needs no caption; a Search field needs no
"Enter text here, then press Search". Supporting text exists to remove doubt, not to
fill space — max one line where used.

## 5. Settings: flat, grouped, honest

- Compact **inset grouped list** (one `raised` surface per section, rows separated by hairlines) — not a
  wall of cards, not a dashboard. Tablet and desktop use master–detail (groups on the left, the selected group on the right).
- Sections (in order): **Account**, **Appearance**, **Playback**, **Library & storage**,
  **Devices**, **About**. Every row must answer "what does the user get".
- **No setting per technical parameter.** Ask: does a normal user need this choice?
  If not — pick a default and delete the row. Real offenders today: backend internals,
  diagnostic toggles, per-resolver switches.
- A switch needs a visible effect; a navigable row opens a real screen (never a stub).
- Account/profile is reachable from the main UI — avatar on Home top bar (Android) and in
  the rail header (desktop), not only inside Settings.

## 6. States are part of the design

Every screen ships all of: **loading** (skeleton/progress, not a blank), **empty**
(what appears here + how to add the first item), **error** (what happened + one primary
recovery action), **offline** (what still works — saved/cached music first), **denied**
(permission/feature off — how to enable), **cancel** (predictable back-out; destructive
actions undoable via snackbar where possible).

- Errors tell the user what to do, not what failed internally.
- Pull-to-refresh on content feeds (Android); Refresh affordance on desktop.

## 7. One design system, platform compositions

Same Kasane Studio 2.0 (tokens, components, marks), but every form factor gets its own composition. **A phone layout is
never stretched onto a larger screen.**

- Phone: bottom navigation (3), floating mini-player, bottom sheets, thumb-zone search and transport, 48 dp targets.
- Tablet: navigation rail, multi-pane (persistent Now Playing panel in landscape), master–detail Settings.
- Desktop: collapsible sidebar and Now Playing panel (see §8), player bar, hover states, right-click menus, shortcuts
  shown in the UI, window-adaptive panes, tiling-safe degradation.
- TV: top tabs, large type, safe margins, one visible focus, D-pad only; every action reachable without a pointer.
- Shared everywhere: track rows, clean artwork, state marks, shelves, inset grouped lists, the wipe.

## 8. Restraint and identity

- No decorative gradients, glows, glass, shadows, oversized cards, scrims or background art that fights content.
- **Artwork stays clean.** Never draw strips, spines, badges or text over covers. State is shown by compact marks in the
  text line (playing bars, saved check, saving ring), always with a label for assistive technology.
- Colour: one accent family. The accent signals playback and progress (the wipe, the play button, seek, switch on);
  primary actions are `paper` buttons; selection is neutral. Full rules: `design-system.md` §1.
- Technical musical facts (BPM, key) belong to **Track details**, not to lists or the main player.
- Panels the user can hide (desktop sidebar, Now Playing panel) are hidden by choice, remembered between launches, and
  adapt to the window without losing the preference.
- No arbitrary count caps ("show 5 items") as UX — content flows by scenario; shelves scroll horizontally, lists vertically.

## 9. Motion & feedback

- Physics-driven springs (`StudioMotion`), never linear/bezier `tween` for spatial movement; the only linear animation is
  the **wipe**, because it is bound to real time.
- Spatial springs for panels, Now Playing, sheets and shape morphs (play ↔ pause); critically damped effects springs for
  hover, press, selection, opacity and colour. Panel width changes animate 220 ms.
- Press feedback is a small compression plus a fill change.
- Every action acknowledges immediately — disabled-looking dead buttons are a defect.
- Loading that blocks interaction gets a cancel path. Reduce motion replaces slides and morphs by cuts or short fades.

## 10. Accessibility is required, not polish

- Contrast ≥ WCAG AA on all text (verified against `design-system.md` tokens).
- Icon-only actions have content descriptions; desktop actions have visible equivalents
  (hover is not the only path).
- Full keyboard operability on desktop; focus order follows reading order.
- Respect text scaling up to 200 %; rows grow, nothing clips or overlaps.

## 11. Content must survive reality

Every screen and component is designed and checked with: long titles (wrap or ellipsize by role, never overlap controls),
other scripts and languages (+40 % length, CJK, Arabic, right-to-left layout and a right-to-left wipe), missing covers
(placeholder of the same shape), missing artists, **missing lyrics** (a calm empty state that says playback is not
affected), offline, and large font scales. Strings are resources; layouts use leading/trailing, not left/right.

## 12. Themes

Dark, Light and AMOLED are all first-class and tested. Colour comes from roles, never from hex values; text meets WCAG AA in
every theme; Pure black (AMOLED) keeps surfaces and selection visible through the ramp.

## 13. Input models

Design for the input the platform has: touch (thumb zone, 48 dp), mouse (hover, right-click, tooltips), keyboard (shortcuts
shown in the UI, visible focus, Tab order), remote (D-pad, one focus, key legend). A feature that exists on a platform must
be fully operable with that platform's input.

## What these guidelines are not

Not a component library, not a mock gallery. `SCREEN_SPEC.md` defines each screen;
`design-system.md` defines how it looks. If a change can't be traced to a user scenario,
it doesn't ship.
