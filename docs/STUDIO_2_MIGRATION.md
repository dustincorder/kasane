# Kasane Studio 2.0 — migration plan

**Status (2026-12-21): Material 3 is removed from the code and the build; screens are being restyled one by one.** Material 3,
material-icons and material-kolor are gone from every module (a repository-wide test fails if they return). To get there in
one step, screens written against Material names run on a transitional layer in `:studio` (`cord.kasane.studio.compat`:
`LegacyTheme`, `Text`, `Button`, `Surface`, `TextField`, `ModalBottomSheet`, `DropdownMenu`, `AlertDialog`, ... implemented
on Foundation with Studio tokens). Each screen leaves that layer when it is redesigned onto the Studio components, as Home
already has; the layer is deleted when the last screen has moved. Earlier status follows.
 Done: Stage 0 (`:studio` with themes, type, motion, icons, 25+
components, goldens, Material-import ban, contrast and token-drift gates), Stage 1 (shared `HomeComposer`, shared track and
collection menu model), Stage 2 (`PlayerUiState` with Android and Desktop adapters, `NavState`/`Route`, `TrackFacts`,
`LayoutPrefs` persistence, `adaptPanels`), the paging part of Stage 3 (`ShelfPager` used by both clients). Started: Android
shell (navigation bar and mini-player behind `AppSettings.studio2Shell`) and the Desktop panel system (sidebar and Now Playing
panel, persisted, animated). Presenters for the individual screens are written together with the screen that uses them (Stage 4 and
5) instead of up front, so old code that is about to be deleted is not refactored twice. Everything else below is still planned. Target design: `design-system.md`,
`UX_GUIDELINES.md`, `SCREEN_SPEC.md`. Evidence base: the redesign survey (screens, states, UI-to-logic bindings,
rewrite boundaries) and the approved prototypes (`design/studio-2.0/README.md`).

Android secondary screens use Studio top bars. Track and device action menus and the Desktop account and sort menus use
Studio overlays. Android's account-related overlays use the shared Back stack. Remaining compatibility callers and
visual verification are tracked by the stages below.

Goals, in priority order: (1) no loss of functionality or platform parity, (2) UI and business logic separated by explicit
contracts, (3) every screen migrated in small, shippable, reversible steps, (4) Material 3 removed completely, (5) Android
phone/tablet, Desktop and Android TV delivered as separate, verifiable stages.

Non-goals: new product features, provider or playback changes, Room schema changes, Connect protocol changes, the frozen
Tauri client.

## 1. Principles

1. **Strangler, not big bang.** Old and new UI coexist behind one switch per screen until the old one is deleted.
2. **Contracts first.** No screen is rewritten until its state and actions are expressed as pure Kotlin (§3).
3. **Behaviour is frozen by tests before it moves.** Anything moved out of a UI file gets or keeps a test first (AGENTS §7).
4. **One platform stage at a time**, each ending with live verification on the platform (emulator / real window / TV
   emulator), not only render harnesses.
5. **Parity.** A screen is done when it works on Android and Linux (and TV where it applies) or has a documented
   limitation in `KNOWN_ISSUES.md`.
6. **Playback never depends on UI migration.** Playback engines, queue policy, persistence, providers, Connect, analysis and
   platform integrations are not touched (§2).
7. **Every stage keeps the app releasable.** Feature flags are internal (`ui.studio2.<screen>` debug setting), not a user
   option, and are deleted in the cleanup stage.

## 2. What changes and what must not

| Changes (UI layer) | Stays (contracts and engines) |
|---|---|
| All Composables, themes, tokens, icons, motion; navigation shells; sheets, menus, dialogs; UI state holders | `:shared` models, InnerTube catalog, parsers, `QueuePolicy`, `HomeComposer` logic, lyrics, analysis, Automix/Smart Mix planning, offline policy, Connect protocol |
| Screen layouts per form factor; window-class logic; panels | `PlaybackManager` + Media3 service, `DesktopPlayer` + mpv, `RemoteController`, MediaSession/MPRIS |
| `KasaneApp.kt`, `ui/App.kt`, `Screens.kt` orchestration | Room schema and migrations, Keystore/Secret Service, session capture, offline manager, downloads |
| Material 3 dependencies | Coil/Skia artwork loaders, `reorderable`, `compose-resources` font and licence files |

Invariants to verify at every stage: play/pause/seek/skip/queue reorder; local vs remote routing (`remoteActive && !t.isLocal`);
collection start builds radio via `QueuePolicy`; Back never issues playback commands; Offline Only means zero network;
guest/signed-in/offline are distinct modes; lyrics load asynchronously and only follow the current track; downloads resume;
SAF permissions survive restart; analysis yields to playback; no cookies, tokens or paths appear in UI or logs.

## 3. Separation of UI and business logic

New pure-Kotlin contracts (no Compose, no platform APIs) live in `:ui` under `cord.kasane.ui.model` and
`cord.kasane.ui.presenter`; shared algorithms move to `:shared`.

| Contract | Replaces | Adapters |
|---|---|---|
| `PlayerUiState` (track, position/duration ms, play/buffering, shuffle, repeat, queue, up-next order, auto-added keys, transition explanation, error/notice, remote target, **track facts** incl. tempo/key when analysed) | `PlaybackUiState`, `PlayerState`, `remote.project()` ×2 | Android: `PlaybackManager` + `RemoteController`; Desktop: `DesktopPlayer` + `DesktopRemote` |
| `PlayerCommands` (toggle, next, previous, seek, volume, shuffle, repeat, playIndex, move, remove, retry, dismiss) | `PlayerActions`, `PlayerControls` | local/remote routing adapters |
| `MusicActions` + `MenuModel` (track and collection actions, one menu builder) | `Actions`, `TrackActions`, `CollectionActions`, `OfflineActions`, `TrackMenuPolicy` | per-platform menu shells |
| `XScreenState` + presenter per screen: Home, Search, Collection, Library, History, Saved, LocalFiles, Profile, each Settings group, Connect, Lyrics, Onboarding, **TrackDetails** | `remember`/`LaunchedEffect` logic in `KasaneApp.kt`, `rememberLoad` in `Screens.kt`, loading inside screens | presenters over ports: `HomeFeedSource`, `CollectionSource`, `SearchHistoryStore`, `HistorySource`, `OfflineLibrary`, `LocalLibrary`, `AccountPort`, `LyricsPort` |
| `Route` (Home, Search, Library(tab enum), Collection, Profile, Settings(group), Connect, Saved, LocalFiles, History, TrackDetails) + back rules | boolean flags (Android), `Nav` + `libraryTab: Int` (desktop) | Android: tab stack + sheets; Desktop: tabs + stack + panels; TV: stack |
| `SettingsPort` (flows + setters grouped by meaning) incl. **`LayoutPrefs`** (`ui.sidebar`, `ui.nowPlayingPanel`) | direct `AppSettings` / `DesktopSettings` access in screens | wrappers over current stores |
| `WindowAdaptation` (pure function: window size, preferences → effective panel states and class) | breakpoints scattered in shells | shared by Android tablet, desktop |

Rules: presenters own their coroutine scope (screen or shell scope; no `GlobalScope`/`runBlocking`), cancel on leave, expose
`StateFlow`, never touch Compose. Screens are stateless Composables of `(state, actions)`. Strings are resources keyed by
meaning.

## 4. Target modules

```
:shared      domain, providers, policies (unchanged ownership)
:studio      Studio Core + brand layer: tokens, themes, type, shapes, motion, icons, components, focus, tooltips,
             window-class helpers. Compose Foundation only; no dependency on :shared. Common source set.
:ui          screens, presenters, contracts (depends on :shared, :studio)
:app         Android: phone, tablet and TV shells, Media3 service, Room, WebView, NSD
:desktop     Linux shell, mpv, window, panels, shortcuts, MPRIS
```

`:studio` can be extracted from `shared-ui` in Stage 0 without behaviour change; `:ui` keeps its package names until
screens move. Dependencies: remove `org.jetbrains.compose.material3:material3`, `androidx.compose.material3:material3`,
`material-icons-*`; replace `com.materialkolor:material-kolor` (depends on Material 3) with `material-color-utilities`
(pure Kotlin) for HCT; keep Coil, `reorderable`. A lint/test gate forbids `androidx.compose.material3` imports in `:studio`
and in every migrated package, and finally in the whole repository.

## 5. Staged plan

Stage numbers are sequential; stages 0–3 are shared, then Android, Desktop and TV stages run in the stated order. Each
stage ends with a gate; no stage is merged while an earlier gate is red.

### Stage 0 — Foundation (shared, no visible change)

- Extract `:studio` with tokens/themes (Dark, Light, AMOLED, channels, accent roles via HCT), type roles with Google Sans Flex
  axes, shapes, spacing, motion (`StudioMotion`), `KasaneIcons` (plus `PanelLeft/Right`, `CheckCircle`, `Music`),
  composition locals, window-class and input-model helpers.
- Build the component catalogue (button, icon button, play morph, chip, segmented, search field, switch, slider/seek, list
  row, shelf item, grouped list, key cap, tooltip, menu, sheet, dialog, banner, empty state, avatar, art + placeholder, state
  marks, wipe text and wrapped wipe, nav bar, rail, sidebar, player bars, TV tabs, focus ring).
- Component gallery screen (debug) and **screenshot tests** for each component × Dark/Light/AMOLED × LTR/RTL × font scale 1.0/2.0
  × focus/hover/disabled, using the approved prototypes as the first reference (JVM `ImageComposeScene`, like `Render.kt`).
- Gate: `:studio` builds for Android and JVM; no Material imports; contrast checks of every role pair in every theme pass;
  both clients still build with the old UI.

### Stage 1 — Extract logic from UI (shared, no visible change)

- Move to `:shared`/`:ui.model`: one `HomeComposer`, `HistoryGrouping`, the menu builder, offline badge rules, back rules,
  library tab enum, `TrackFacts` mapping (BPM/key/length/release/availability).
- Gate: `scripts/verify.sh kotlin`, both `HomeComposerTest`, `TrackMenu*Test`, `ScreensSmokeTest`, desktop UI tests unchanged
  and green.

### Stage 2 — Contracts and adapters (shared, no visible change)

- `PlayerUiState`/`PlayerCommands`, `MusicActions`, `Route`, `SettingsPort`/`LayoutPrefs`, `WindowAdaptation` with adapters for
  Android and Desktop; old screens read the contracts. Player contract test (offline, local, remote, error).
- Gate: new contract tests, all existing suites, `--render` desktop frames and Android smoke without regression.

### Stage 3 — Presenters (shared, no visible change)

- Presenters and `XScreenState` for Home, Search, Collection, Library (+ tabs), History, Saved, LocalFiles, Profile, Settings
  groups, Connect, Lyrics, Onboarding, TrackDetails; `KasaneApp.kt` and `ui/App.kt` shrink to shells.
- Gate: presenter unit tests (states: loading, empty, error, offline, denied, cancel); smoke and render suites.

### Stage 4 — Android phone and tablet

Order inside the stage: small, high-traffic surfaces first, shell last, so the app stays coherent.

1. Theme switch infrastructure: `StudioTheme` provider in `KasaneApp`, Appearance gets **System / Light / Dark / AMOLED**.
2. Track row, shelf item, art/placeholder, state marks, track and collection menus (sheets).
3. Home (phone) → Search (with bottom dock and fixed artist top result) → Library and its tabs → Collection/artist/album details
   → History / Saved / Local files.
4. Mini-player (wipe) and Now Playing (phone portrait), queue sheet, lyrics (wrap, empty state), **Track details sheet**,
   Connect sheet, mood sheet.
5. Settings (inset grouped) and all groups; Profile; Onboarding; downloads.
6. Navigation shell: bottom bar, predictive back, insets, **landscape** (rail) and **tablet** (rail, Now Playing panel,
   master–detail Settings, tablet stage). Fix the shell defects found in the survey while rebuilding: KI-110 (Connect under
   player), KI-111 (landscape transport), KI-113/114 (Offline Only Search/Library), KI-115 (stop and clear), KI-123 (avatar
   label), KI-124 (restored position), KI-127 (back order), KI-112 (dead menu item).
7. Remove Material 3 from `:app` screens; keep nothing but `:studio`.

Gate per item: `ScreensSmokeTest` + screenshot tests (phone, tablet, landscape × 3 themes × long/localized text × missing
cover × missing lyrics); live pass on the KasaneDev emulator with `agent-device` following the survey scenarios (guest only;
no real accounts) including rotation, font scale 1.3 and 2.0, RTL, Offline Only; one physical-device pass by the owner before
the stage is closed. Android API 26–34 behaviour is verified on the emulator (KI-109 class of defects).

### Stage 5 — Linux desktop

1. Theme and tokens in the desktop shell (system light/dark, AMOLED = pure black option); interface scale preserved.
2. Rows, shelves, menus (right-click), hover/focus/tooltips, key caps; Home, Search, Library, Settings (master–detail, two
   columns at ≥ 1100 dp), Profile, Connect.
3. **Panel system**: `LayoutPrefs` persisted in desktop settings (`ui.sidebar`, `ui.nowPlayingPanel`); `WindowAdaptation`;
   sidebar Expanded/Compact/Hidden with 220 ms animated width and tooltips; Now Playing panel inline/drawer; toolbar buttons
   and a menu; shortcuts `Ctrl+B`, `Ctrl+Shift+B`, `Ctrl+J` registered through the existing shortcut layer without
   conflicting with `Ctrl+F`, `Ctrl±`, `Space`; Settings → Window layout; Reset layout.
4. Player bar (wipe, no repeated controls with the panel), Now Playing stage with Up next / Lyrics / Details, queue,
   lyrics, Track details (`I`).
5. Narrow-window and tiling degradation per `SCREEN_SPEC.md` (compact bar, bottom nav below 560 dp, short-height rules).
6. Remove Material 3 from `:desktop`; update `Render.kt` harness (frames for each theme and panel state).

Gate: `:desktop:test`, `WindowResizeSurvivalTest` extended with panel states, new `WindowAdaptation` tests (preference is
never overwritten by adaptation), persistence round-trip test, screenshot tests (1366×768, 1920×1080, 560×800, 1000×700,
three themes), live pass in a real window under X11 and under Wayland/XWayland with tiling resize, keyboard-only pass, and a
cold-start check that the saved layout is restored.

### Stage 6 — Android TV

TV is a new target in the existing Android app (same `PlaybackService`, same presenters), not a separate product.

1. Manifest: `LEANBACK_LAUNCHER` activity alias, `uses-feature leanback` and `touchscreen` `required=false`, TV banner and
   icon; decide whether the phone and TV share one APK (default) or ship a TV-labelled variant.
2. TV shell: top tabs, overscan-safe margins, ×1.22 type, focus system (single ring, scale 1.07, `sung` ring on Play),
   D-pad traversal, Back rules, Play/Pause media key, remote key legend.
3. Screens: Home (continue listening + rows), Search (on-screen keyboard + voice), Library, Now Playing (focus on Play, Up
   next on ▼), Settings (group list + large rows); sign-in via an existing flow that is usable without a touchscreen
   (device-code style or QR to be decided; WebView sign-in is not acceptable with a remote) — a product decision recorded in
   `PRODUCT_SPEC.md` before implementation; guest mode works from day one.
4. Not in v1 unless decided: Connect pairing UI, local file import (no SAF on many TVs), downloads management, equalizer.
   Each omitted feature is hidden, never stubbed, and listed as a platform limitation.

Gate: Android TV emulator (API 34, 1080p) with `agent-device`/`adb` D-pad key events: every screen reachable and operable
without touch; focus never lost or trapped; screenshot tests at 960×540 dp × 3 themes; one pass on a real TV box by the
owner. Playback verified with real audio output, not logs.

### Stage 7 — Cleanup and hardening

- Delete old UI code, the per-screen switches and compatibility shims; remove all Material 3 and `material-icons` and
  `material-kolor` dependencies; drop `docs/design-tokens.json` drift (a test compares it to `:studio` tokens).
- Documentation sweep: `SCREEN_SPEC.md`, `FEATURE_MATRIX.md` statuses (PLANNED → IMPLEMENTED / LIVE-VERIFIED with the check
  that passed), `ARCHITECTURE.md`, `architecture/*.md`, `DEVELOPMENT.md`, `CHANGELOG.md`, `KNOWN_ISSUES.md`.
- Performance and footprint check (AGENTS §3): cold start, scroll jank, recomposition counts on Home and Now Playing,
  memory with artwork; no polling introduced by panels or the wipe (the wipe is driven by the existing position flow).
- Gate: full `scripts/verify.sh`, both clients' complete test suites, screenshot baselines, live passes on all three
  platforms, owner sign-off.

## 6. Screen migration order and definition of done

Per screen (all platforms that have it):

1. Presenter and state exist and are tested; screen is a pure `(state, actions)` Composable in `:ui`.
2. Matches the approved prototype for every form factor where it exists (Dark first, then Light and AMOLED).
3. All states: loading, empty, error, offline, denied, cancel; long and localized text; missing cover; missing lyrics
   (Now Playing); RTL; font scale 2.0.
4. Input: touch targets / hover and focus / keyboard / D-pad as applicable.
5. Accessibility: roles, labels, focus order, contrast verified in all themes.
6. Screenshot tests added; live verification recorded at the right evidence level (AGENTS §7).
7. Old implementation removed or hidden behind the screen switch; `FEATURE_MATRIX.md` updated.

Order (shared across platforms): row/shelf/menus → Home → Search → Library → details → mini-player/player bar → Now Playing →
queue/lyrics/details → Settings groups → Profile → Connect → Onboarding → downloads/local files.

## 7. Verification strategy

| Level | What | Where |
|---|---|---|
| Unit | presenters, `WindowAdaptation`, `LayoutPrefs`, contrast roles, contracts, ban on Material imports | `:shared`, `:ui`, `:studio` JVM tests |
| Screenshot | components and screens × form factor × theme × content case | JVM `ImageComposeScene` (desktop and common), Android preview rendering for phone/tablet/TV; baselines seeded from the approved prototypes |
| Smoke | existing `ScreensSmokeTest`, desktop UI tests | Gradle |
| Live | emulator (`KasaneDev`, API 34), real desktop window, TV emulator, then owner devices | `agent-device`, `scripts/dev-*.sh`; guest accounts only |
| Audio | real output for any change touching transport or transitions | loopback recording as in `playback-verification.md` |

Reports state what was run, what passed and what needs manual verification. Render harnesses never count as live proof.

## 8. Risks and mitigations

| Risk | Mitigation |
|---|---|
| UI files hold business logic (`KasaneApp.kt` ≈ 1300 lines, `Screens.kt` ≈ 1800) | Stages 1–3 before any visual work; moved code keeps tests |
| Two playback models (Android/desktop) diverge under the new contract | `PlayerUiState` adapters tested with the same contract test on both |
| Rebuilding controls on Foundation loses accessibility and IME behaviour of Material | Component catalogue with semantics tests, text-field and IME pass in Stage 0, TalkBack/Orca spot checks |
| Pop-ups, drag and drop and text input differ between Android and desktop Compose | Menu/sheet/tooltip components get platform tests; reuse `SmartMenuPositionProvider` logic |
| Wipe over wrapped, bidirectional text | Dedicated component tests with Latin, CJK, Arabic, mixed scripts |
| TV sign-in and file access without touch | Product decision before Stage 6; guest mode first |
| Long migration leaves a mixed UI | Per-screen switches, shell last on Android, shared tokens so old and new share colours during transition |
| Performance regressions from custom components | Baselines before Stage 4; measure recomposition and frame time per screen |
| Regressions in older Android (API 26–34) | Bytecode guard (`SequencedCollectionApiTest`) and emulator passes on API 34 |
| Documentation drift | `design-tokens.json` test, docs updated in the same change as behaviour |

## 9. Open decisions (owner)

1. Library and Settings structure (tabs, groups, where Settings lives on phone): prototypes show examples only.
2. TV sign-in method; whether TV ships in the same APK; TV feature scope for v1.
3. Whether the lab sources and renders enter the repository (the renders contain third-party album art; a cover-free set is
   needed first).
4. Light theme as the system default when the OS is light (default proposed: follow system).

## 10. Immediate next steps (when implementation is approved)

1. Open Stage 0 as its own branch from `dev`; extract `:studio` without moving any screen.
2. Land the Material-import gate and the contrast test first, so every later change is checked from day one.
3. Port the component catalogue from the prototype code (`build/design-lab/.../s/`) with semantics added.
