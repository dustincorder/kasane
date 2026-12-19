# Kasane — Kasane Studio Design System (Linear × Raycast + Lucide/Phosphor)

**Kasane Studio** is Kasane's cross-platform design language inspired by Linear and Raycast, built on
crisp Obsidian Dark (`#09090B` / `#111114` / `#18181C` / `#202026`) and Porcelain Light (`#FAFAFB` /
`#FFFFFF` / `#F4F4F6`) surfaces, `1 dp` hairline borders (`#23232A` / `#E4E4E9`), tight `4–14 dp`
radii, tabular numerals (`tnum`), crisp high-stiffness/high-damping springs, and a custom
Lucide/Phosphor-style `ImageVector` icon set (`KasaneIcons`).

Exportable platform-agnostic design tokens for future web and Telegram Mini App clients live in
`docs/design-tokens.json`. Kotlin Compose source of truth lives in
`shared-ui/src/commonMain/kotlin/cord/kasane/ui/theme/` (`KasaneTokens.kt`, `Theme.kt`, `Motion.kt`),
`shared-ui/src/commonMain/kotlin/cord/kasane/ui/icons/KasaneIcons.kt`, and
`shared-ui/src/commonMain/kotlin/cord/kasane/ui/components/ExpressiveComponents.kt`.
Principles behind these tokens: `docs/UX_GUIDELINES.md` §8–§9.

## Color tokens

| Role | Dark | Light | Use |
|---|---|---|---|
| Background (`bg.base`) | `#09090B` | `#FAFAFB` | App base (`surfaceTint = Color.Transparent`) |
| Surface (`surfaceContainerLow/Default/High`) | `#111114` / `#18181C` / `#202026` | `#FFFFFF` / `#F4F4F6` / `#EAEAEF` | Cards, nav rail/bar, mini-player/player bar |
| Primary (`TetoRed` on stable / `NightlyBlue` on nightly) | `#E43258` / `#8AB6F9` | `#D82850` / `#4F8BE8` | Active track, progress, primary CTA, selected states |
| On-surface / variant | `#F4F4F5` / `#8E8E98` | `#111114` / `#5E5E68` | Text, metadata |
| Outline / hairline (`border`) | `#32323C` / `#23232A` | `#D4D4DC` / `#E4E4E9` | `1 dp` hairlines (`Modifier.kasaneBorder`), dividers |
| Error | Material 3 `error` role | Material 3 `error` role | Error text, destructive markers |

Rules:
- Always use `MaterialTheme.colorScheme` roles — never raw constants — so optional
  dynamic accents and Monet (`MaterialKolor`) palette styles work.
- Channel-aware built-in default: stable builds default to saturated `Teto Red`
  (`#D82850` seed / `#E43258` dark primary); nightly builds default to cold
  `Nightly Blue` (`#4F8BE8` seed / `#8AB6F9` dark primary), matching each channel's
  launcher/window icon.
- Monet customization (`Settings → Appearance`): users can select Automatic (wallpaper
  Material You on Android 12+ / `matugen` on Linux, falling back to the channel seed)
  or a manual preset / custom Hue + Chroma, pick a Monet palette style (`Vibrant`,
  `Tonal`, `Expressive`, `Fidelity`, `Neutral`), and choose whether dark surfaces stay
  pure neutral charcoal (`#0F1012`, default) or adopt subtle Monet surface tinting.
- One active accent family at a time. Contrast ≥ WCAG AA for every text/background pair.

## Typography (MD3E Focal Hierarchy)

Bundled Google Sans Flex on both Kotlin clients (OFL 1.1; system glyph fallback). Monospace is
forbidden in user-facing text — it is a debug-font smell. MD3E establishes strong contrast
between bold, tight-tracked focal headlines and crisp, readable list typography:

| Style | Scale | Use |
|---|---|---|
| `displaySmall` | `36 sp · ExtraBold · -0.8 sp` | Onboarding brand hero, focal empty/welcome moments |
| `headlineLarge` | `32 sp · ExtraBold · -0.6 sp` | Detail hero and Android Now Playing title (emphasized variant) |
| `headlineMedium` | `26 sp · Bold · -0.4 sp` | Medium detail headers |
| `headlineSmall` | `22 sp · Bold · -0.3 sp` | Top-level screen headers (`Home`, `Library`, `Settings`) |
| `titleLarge` | `20 sp · SemiBold · -0.2 sp` | Shelf headers, sheet/panel headers (`Queue`, `Lyrics`) |
| `titleMedium` | `15 sp · SemiBold · 0 sp` | Sub-screen bars, dialog titles, Now Playing artist/album |
| `titleSmall` | `14 sp · Medium · 0 sp` | Track names in rows, card titles |
| `bodyMedium` | `13 sp · Normal · 0.1 sp` | Artists, descriptions, supporting text |
| `bodySmall` / `labelMedium` | `12 sp · Medium · 0.2 sp` | Captions, durations, shelf metadata, status pills |

No custom ad-hoc font sizes per screen. Ellipsize (`TextOverflow.Ellipsis`) instead of
shrinking type.

## Shape, Morphing, Spacing, Elevation

- **Extended MD3E shape scale**: **4 / 8 / 12 / 16 / 20 / 28 dp + Full Pill (`50%`)**:
  - `extraSmall` (`4 dp`) — inline tags, micro-badges
  - `small` (`8 dp`) — list rows, track thumbnails, secondary buttons
  - `medium` (`12 dp`) — shelf cards, compact containers
  - `large` (`16 dp`) — album/playlist hero art, side-panels
  - `extraLarge` (`28 dp`) — modal sheets, dialogs
  - `ExpressiveShapes.pill` (`50%`) — primary hero CTAs, active chips
  - `ExpressiveShapes.connectedInner` (`6 dp` idle → `14 dp` pressed) — inner seam of
    connected button groups (`Play + Shuffle + Radio`)
- **State-driven shape morphing (mandatory MD3E affordance)**:
  - **Play / Pause hero button (`KasaneMorphPlayButton`)**: full circle (`50%`) when paused,
    morphing via `spatialFast` spring into an anchored squircle (`28%`) while playing.
  - **Choice / Filter chips (`KasaneChoiceChip`)**: native `ToggleButton` default shape when idle,
    morphing through the native selected/pressed shape states.
  - **Connected action groups**: outer ends are `20 dp` pills; adjacent inner corners are
    `6 dp` and round out to `14 dp` while pressed.
- Spacing grid: 4 dp steps; standard gutters 16 dp (Android) / 24 dp (desktop);
  list row padding 12–16 dp; section gap 8–12 dp + divider.
- Elevation: tonal only (`surfaceContainer*`; `#000000` + `1 dp` `outlineVariant` in OLED
  Pure Black mode). No drop shadows except the floating mini-player; no glows.
- Touch targets ≥ 48 dp (Android); desktop hit areas ≥ 32 dp with hover + spring press feedback.

## Motion System (MD3E Physics — Normative)

Linear / cubic-bezier `tween` curves are **forbidden for spatial movement**. All UI motion
routes through `KasaneMotion` (`shared-ui/.../theme/Motion.kt`), split strictly into
**Spatial** springs (may bounce subtly) and **Effects** springs (critically damped, never
overshoot color or opacity):

| Token | Damping (`ζ`) | Stiffness (`k`) | Use |
|---|---|---|---|
| `spatialFast` | `0.60f` | `800f` | Press squish (`expressivePress`), Play/Chip/Slider corner & thumb morphing |
| `spatialDefault` | `0.80f` | `380f` | Side panels (`Queue`/`Lyrics`), `Now Playing` expand/collapse, drawer slide |
| `spatialSlow` | `0.80f` | `200f` | Full-screen sheet settle & drag-to-dismiss snap-back |
| `effectsFast` | `1.00f` | `3800f` | Hover/press state layers, micro-fades (zero overshoot) |
| `effectsDefault` | `1.00f` | `1600f` | Tab crossfades, content state transitions (`Loading → Content`) |

*Exception*: continuous phase loops (sinusoidal wave phase in `KasaneWavyProgressIndicator`
and native morphing loading phase) are owned by Material3; continuous phases may use
constant speed. They are not screen or panel transition easings.

## Shared Kasane Studio Components

| Component | Rule |
|---|---|
| `KasaneSwitch` / `KasaneSettingsSwitch` | Compact `40×22 dp` Studio toggle with `16 dp` thumb, `1 dp` unchecked outline, and `8 dp` hoverable settings rows (`min 48 dp` height). |
| `KasaneChoiceChip` | `6 dp` Studio filter tile with `1 dp` hairline border (`primary` tint when selected) and press compression. |
| `KasaneSlider` | Unified continuous rounded Studio track + spring-animated circular thumb across compact bars and Now Playing. |
| `KasaneLoadingIndicator` | Studio `40 dp` `8 dp`-radius `1 dp`-bordered container with `2 dp` stroke spinner. |
| `KasaneWavyProgressIndicator` | Crisp `3 dp` Studio linear progress track. |
| `KasaneMorphPlayButton` | Raycast-inspired `10 dp` (`8 dp` playing/pressed) primary transport tile with spring press compression. |
| `KasaneConnectedCollectionActions` | Connected Studio action group (`[► Play]` dominant primary segment + `[⇄ Shuffle]` + `[📻 Radio]` segments with `4 dp` inner seams). |
| `TrackListItem` (`TrackRow`) | `8 dp` hover/active-bordered row with `1 dp` artwork hairline, title, artist, duration, mood tag, like + overflow. |
| Navigation shells | Custom Desktop Studio Rail + bottom bar and Android Studio bottom bar (`8 dp` active tile, `1 dp` border, `2 dp` primary accent notch). |
| ShelfRow | Horizontal carousel of artwork cards with spring press feedback; title row + `<`/`>` + optional "See all". |
| Detail header | Pinned static header (2-pane left card at ≥760 dp on desktop, compact pinned bar below); connected hero action group (**Play** dominates). |
| Mini-player / PlayerBar | `10 dp` hairline-bordered mini-player (Android) / priority-degrading bottom bar (desktop); tap → spring-expanded Now Playing. |
| Queue sheet/panel | "Now playing" + "Up next" with compact `BPM` + `% match` + tool badges; independent from Now Playing collapse. |
| Menus & pickers | Modal bottom sheets on Android; context menus + dialogs on desktop. |
| Empty / error | Centered single message + one prominent pill action button. |

## Forbidden decorations

Purple/neon gradients, glows, glassmorphism, ambient background art, oversized
rounded cards, monochrome monospace labels, animated equalizers that convey no
state. If a visual element does not encode information or affordance, remove it.

## Platform adaptation

| | Android | Desktop |
|---|---|---|
| Global nav | Bottom navigation bar (Home · Search · Library) | NavigationRail + Settings entry |
| Account access | Avatar in Home top bar | Avatar atop NavigationRail |
| Secondary actions | Long-press → bottom sheet | Right-click context menu, hover reveal |
| Window adaptation | Single column; 2-pane at ≥600 dp | 2-pane detail (artwork left, tracks right) at ≥1200 dp; advisory 480×360 dp; tiling may go smaller per SCREEN_SPEC |
| Player | Bottom-sheet Now Playing + mini-player | Persistent PlayerBar + Now Playing overlay + side queue panel |
| Input | Swipe, pull-to-refresh, 48 dp targets | Shortcuts (Space, Ctrl+←/→, Ctrl+F, Esc), Ctrl± scale, scroll |

---

## Appendix — legacy Rose palette (frozen Tauri client only)

The Rust/Svelte client is frozen (decision D1) and keeps its old palette — do not
port it to Kotlin targets, do not redesign under the frozen policy:

`Kasane Rose #EF5C7D` · `Kasane Crimson #D52F58` · `Kasane Wine #790F32` ·
`Wine Subtle #2B121B` · `Background #0C0D10` · `Surface #14151B` ·
`Text Primary #FFFFFF` · `Text Secondary #9E9E9E`.

## Historical baseline availability (before the native upgrade)

Before the 2026-12-06 checkpoint the project used CMP 1.7.3.
This table describes that baseline only; the current native implementation is below.

| Capability | Pinned common UI | Android integration | Project implementation |
|---|---|---|---|
| Typography, Shapes, tonal buttons/cards | Available | Same roles | Shared Theme tokens over MaterialKolor |
| Spring animation, interaction sources, Canvas | Available | Same primitives | KasaneMotion, expressivePress |
| Expressive MotionScheme / native expressive groups | Not in pinned generation | Newer Android Material3 has APIs | Shared presets and connected actions; no dependency upgrade |
| Morphing loading / wavy progress | Custom on pinned version | Newer Material3 has native variants | KasaneLoadingIndicator / KasaneWavyProgressIndicator |
| Wallpaper system palette | No common OS API | Android dynamic colors | Existing Android adapter; Linux matugen adapter retained |

Expressive APIs are **not inherently Android-only**: newer multiplatform Material3
also exposes MotionScheme. See [multiplatform release notes](https://kotlinlang.org/docs/multiplatform/whats-new-compose-190.html)
and [Android Material3 releases](https://developer.android.com/jetpack/androidx/releases/compose-material3).
Desktop tab fades and overlay/panel motion consume the shared effects/spatial presets;
Android tab fades and both lyric presentations use the same presets. Native modal-sheet
physics remain owned by Material3; this change does not replace gesture handling.

MD3E integration: primary transport uses `KasaneMorphPlayButton` on Android and
Desktop; compact desktop collection headers and Android collection headers consume
`KasaneConnectedCollectionActions`. Storage usage uses the shared wavy progress
indicator. Platform gesture behavior and tiling breakpoints remain unchanged.
For deterministic offline motion capture, set `KASANE_MD3E_EVIDENCE=1` with
`:desktop:run --args='--render DIR'`: null audio output, volume zero, scratch fixture,
actual KasaneWindow composition, player and queue transition frame sequences.

### Now Playing expressive emphasis

Expanded transport uses a 72 dp primary morph button (compact-height Desktop keeps
46 dp); the focal Desktop track title uses displaySmallEmphasized. Expanded seek uses the native wavy active track and native draggable thumb. It retains the
Material Slider interaction and accessibility semantics. Persistent compact seek stays
flat. At Desktop widths >=1080 dp the player bar reserves equal 280 dp side regions
so its transport and timeline share the window centre; narrower degradation is retained.

Ergonomic rule (2026-12-06): expanded transport uses 72 dp. Compact volume has no extra card border. Expressive emphasis
must follow task importance, never grow every control. The concept board is illustrative;
window and font-size checks determine final measurements.


## Native Expressive checkpoint (2026-12-06)

Current stack: CMP Material3 **1.13.0**, Android Material3 **1.5.0**, CMP plugin 1.13.0,
Kotlin/compiler 2.4.20, KSP 2.3.15, AGP 9.3.1, Gradle 9.5.0, compileSdk 37.1.
This supersedes the pre-upgrade availability audit above. Maven metadata shows 1.13.0
is the first stable common Material3 generation after 1.9.0 exposing the required full
Expressive APIs; stable framework releases 1.10–1.12 used pre-release Material3.

`KasaneMaterialTheme` delegates to **MaterialExpressiveTheme** and the shared
`KasaneMotion.scheme = MotionScheme.expressive()`. Native presets above are documented
for the pinned version; code delegates to the scheme rather than duplicating constants.
Native `LoadingIndicator`, `ContainedLoadingIndicator`, `LinearWavyProgressIndicator`,
`ToggleButton`, state-based `Slider`, morphing Button/IconButton shapes and
`SegmentedListItem` power shared controls. Android uses `ShortNavigationBar`;
Desktop context menus render as a single unified `surfaceContainerHigh` card (`12 dp`
radius, `1 dp` `outlineVariant` border, subtle internal group dividers, `36 dp` compact
rows) positioned via viewport-clamped flip/shift rules with a visible scrollbar and edge
indicators when the window is shorter than the menu.

The bundled font adds approximately 3.7 MiB uncompressed; no runtime font requests.
License ships in shared resources. All base and emphasized styles share the family.
MaterialKolor 2.1.1, channel seeds, five Monet styles, wallpaper/matugen and OLED routing
are retained. Native changes do not select a new palette.

Desktop Settings reveals a 224 dp category pane at >=1000 dp while a category is open;
smaller windows retain sequential navigation. Playback lists stay open flowing rows,
not individual cards. Native press/selection motion is used for controls; content text
stays stable. Empty actions wrap, and settings/onboarding switches have one row target.

AGP compatibility flags retain the existing Android/KMP integration until its independent
migration to the new DSL; removal is required before AGP 10. Room 2.8.5 is required for
KSP2 processing compatibility; no database schema/DAO/migration changes are part of UI.

Lyrics keep inactive lines and upcoming words at `onSurfaceVariant` without an extra alpha multiplier. Active hierarchy comes from the active role, stable type, native spatial scale and a tonal focus layer, preserving readability.


### Availability audit for the pinned native stack

| Capability | Common / Desktop 1.13.0 | Android 1.5.0 | Kasane decision |
|---|---|---|---|
| Expressive theme, emphasized typography, MotionScheme | Native | Native | One shared theme and motion adapter |
| Morphing Buttons/IconButtons, ToggleButton, connected shapes, ButtonGroup | Native | Native | Native controls; connected collection actions preserve unequal primary/secondary importance |
| LoadingIndicator, wavy progress, state-based Slider, SegmentedListItem | Native | Native | Shared native wrappers, retaining existing action contracts |
| Short navigation, expressive menu groups | Native APIs | Native APIs | ShortNavigationBar on phone; desktop rail and native grouped context menus |
| Mini-player-to-full-player geometry and adaptive panel placement | Application composition | Application composition | Existing gesture/state ownership + common springs; no replacement playback state |
| Wallpaper/Monet OS source, system bars, window-manager integration | Platform adapters | Android system APIs | Retained platform adapters; no palette/provider rewrite |

Availability was checked against Maven metadata and source JARs saved under
`build/handoff/md3e-checkpoints/dependencies/`, not assumed from Android documentation.
The dependency checkpoint has a separate patch and version manifest; no commit was made.


Measured debug APKs: pre-upgrade checkpoint **30,449,963 bytes**, final **37,461,780 bytes**
(+7,011,817 bytes for the complete dependency/resource change, not the font alone).
Hashes and exact artifact paths are recorded in `build/handoff/md3e-evidence/apk-metadata.json`.


## Device sound controls and audio-driven transitions (2026-12-06)

`EqualizerSection` is a shared settings component: calm flat grouping, whole-row enable
switch, wrapping expressive preset toggles, five native state sliders with frequency/gain
labels, Reset. Sliders retain 48dp touch height and horizontal layout at all widths; the
settings page supplies vertical scrolling. Use existing color roles and type tokens.
The audio curve lives in shared `EqualizerSettings`; the UI never owns a second DSP model.

`MixingArtwork` composes both actual covers, preloads at transition preparation and follows
live audio progress with `KasaneMotion.effectsFast` opacity smoothing. It is not a fixed
visual timer or a decorative equalizer. Cancel/seek removes the live transition immediately.
Keep controls interactive throughout preparation, overlap and handoff.


EQ preset management extends the existing flat sound section, with native dialogs/document
pickers and shared expressive controls. The curve sliders remain primary; save/export/import
are supporting text actions, not another row of filled primary pills. Custom preset names
wrap naturally; deletion has a confirmation dialog. Preserve the active curve on import
failure and when deleting its stored name. Use the same file contract on both targets.
