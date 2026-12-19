# Kasane Studio — design system

Kasane Studio is Kasane's own design language for the Android and Linux clients and for future
web and Telegram surfaces. Its lineage is Linear and Raycast: neutral graphite surfaces, 1 dp
hairlines, tight radii, dense but calm lists, and one accent colour used only where it carries
meaning. Icons follow the Lucide / Phosphor geometric grid.

Kasane Studio replaces Material 3 Expressive as the visual language. Material 3 stays only as an
implementation engine (ripple, focus, semantics, text fields, sheets, menus). Screens must not use
raw Material 3 components for anything visible when a Studio component exists (see
[Components](#components)); M3 defaults (tonal containers, pills, circular buttons, filled nav
indicators) are the look we are replacing.

Sources of truth:

- Kotlin: `shared-ui/src/commonMain/kotlin/cord/kasane/ui/theme/` (`KasaneTokens.kt`, `Theme.kt`,
  `Motion.kt`), `shared-ui/.../ui/icons/KasaneIcons.kt`, `shared-ui/.../ui/components/`.
- Platform-neutral tokens for web and Telegram: `docs/design-tokens.json`.
- Principles: `docs/UX_GUIDELINES.md`.

## 1. Colour

### Neutral ramp

| Token | Dark | Light | Use |
|---|---|---|---|
| `canvas` | `#09090B` | `#FAFAFB` | Window background behind everything |
| `panel` | `#111114` | `#FFFFFF` | Nav rail, player bar, cards, side panels |
| `raised` | `#18181C` | `#F4F4F6` | Hover fill, inputs, menus, dialogs, secondary buttons |
| `selected` | `#202026` | `#EAEAEF` | Selected nav item, selected segment/chip, pressed fill |
| `borderSubtle` | `#23232A` | `#E4E4E9` | Default 1 dp hairline, dividers |
| `borderStrong` | `#32323C` | `#D1D1DA` | Border of selected segment/chip, input hover |
| `textPrimary` | `#F4F4F6` | `#111114` | Titles, labels, selected text |
| `textSecondary` | `#A1A1AA` | `#52525B` | Artists, metadata, unselected nav/tab labels, idle icons |
| `textMuted` | `#71717A` | `#71717A` | Chevrons, placeholders, disabled hints |

Pure Black (OLED) maps `canvas` and `panel` to `#000000`; `raised`/`selected` stay near-black
(`#0E0E12` / `#15151B`) so hover and selection remain visible.

Material roles are mapped onto this ramp in `Theme.kt` (`background`=canvas,
`surfaceContainerLow`=panel, `surfaceContainerHigh`=raised, `surfaceContainerHighest`=selected,
`outlineVariant`=borderSubtle, `outline`=borderStrong, `onSurface`=textPrimary,
`onSurfaceVariant`=textSecondary). With neutral surfaces (the default) `secondaryContainer` is the
`selected` neutral and `onSecondaryContainer` is `textPrimary`, so any remaining M3 selection
indicator renders neutral instead of accent-tinted.

### Accent

One accent family at a time: Teto Red on stable (`#DF2B52` seed), Nightly Blue on nightly
(`#4F8BE8` seed), or the user's Monet/preset choice. The accent is a signal, not decoration.
It is allowed only on:

1. the primary button fill (at most one primary action per region);
2. active tracks of progress, seek and volume, and the on-state of switches;
3. the currently playing track: its title and the playing glyph;
4. focus rings and the text caret;
5. the selected colour swatch in Appearance.

The accent is **never** used for: selected nav items, selected tabs, chips or segments, section
headings, list-row backgrounds, icon tiles, banners, status text such as "Analyzing", or links.
Accent-tinted container fills (`primaryContainer`, `secondaryContainer`, `tertiaryContainer` and
`primary.copy(alpha = …)` backgrounds) are not used in screen code. The optional "Tint surfaces
with accent" setting is the one exception and works through theme roles only.

Status colours: `error` for errors and destructive actions; warnings use `textPrimary` text with a
warning icon, not a coloured fill.

## 2. Typography

Bundled Google Sans Flex on both clients (OFL 1.1). No monospace in user-facing text; numbers use
tabular figures (`tnum`) through the type scale.

| Style | Spec | Use |
|---|---|---|
| `displaySmall` | 32 sp · Bold · −0.6 | Now Playing title (desktop), onboarding brand |
| `headlineMedium` | 24 sp · SemiBold · −0.35 | Detail page title (album, playlist, artist) |
| `headlineSmall` | 20 sp · SemiBold · −0.25 | Top-level page title (Home, Library, Settings) |
| `titleMedium` | 15 sp · SemiBold | Section headings, dialog titles, panel headers |
| `titleSmall` | 14 sp · Medium | Track titles in rows, card titles, settings row titles |
| `bodyMedium` | 13 sp · Normal | Descriptions, artists in detail headers |
| `bodySmall` | 12 sp · Normal · tnum | Artists in rows, row subtitles, durations |
| `labelLarge` | 13 sp · Medium · tnum | Button and tab labels |
| `labelMedium` | 12 sp · Medium · tnum | Chips, segments, nav labels (desktop) |
| `labelSmall` | 11 sp · Normal · tnum | Badges (BPM, mood), nav labels (Android) |

Weights stop at Bold; ExtraBold is not used. No uppercase tracked labels. Ellipsize long text;
never shrink type to fit.

## 3. Shape, spacing, borders, elevation

- Radii: `xs 4` (badges), `sm 6` (buttons, chips, segments, rows, icon buttons, small artwork),
  `md 8` (inputs, nav items, segmented container, banners, artwork in rows ≥ 48 dp),
  `lg 10` (cards, panels, menus, mini-player), `xl 14` (dialogs, sheets, hero artwork).
- Circles only for: avatars, colour swatches, slider thumbs, the switch thumb. Never for buttons
  or chips. No full pills anywhere.
- Spacing on a 4 dp grid. Page gutters 24 dp desktop / 16 dp Android. Row padding 8–12 dp
  vertical, 12–16 dp horizontal. Gap between sections 24 dp; inside a section 8–12 dp.
- Borders are 1 dp `borderSubtle`. Selection may raise a border to `borderStrong`.
- Elevation is expressed by the neutral ramp plus a hairline, never by shadows or tonal tint.
  The Android floating mini-player is the only element with a shadow (8 dp, 24 % black).
- Do not nest cards. Inside a card, separate groups with 1 dp dividers.

## 4. Icons

`KasaneIcons`: 24×24 grid, 1.75 px round-cap strokes for idle glyphs. Navigation destinations
have filled selected variants drawn as real silhouettes with their counters cut out (EvenOdd), not
thicker strokes: `HomeFilled`, `SearchFilled`, `LibraryFilled`, `SettingsFilled`. Filled glyphs
add a 1 px same-colour round-join stroke to soften corners. The outline and filled variants of a
glyph share the same geometry, so selection reads as "filled in", not as a different icon.

Sizes: 16 dp inline (buttons, menus, chips), 18 dp desktop rows and nav, 20 dp desktop transport,
24 dp Android nav and transport. Icon colour follows text colour (`textSecondary` idle,
`textPrimary` selected or hovered). Icons sit directly on the surface; no coloured tiles behind
row icons.

## 5. Components

All visible controls come from `:ui` (`shared-ui/.../ui/components/Studio*.kt`) on both clients.
Desktop uses the `Compact` density (32 dp controls); Android uses `Touch` density (40 dp controls,
48 dp minimum touch target via `minimumInteractiveComponentSize`).

| Component | Spec |
|---|---|
| `KasaneButton` | Height 32 / 40 dp, radius 6, padding 12 dp, `labelLarge`, optional 16 dp leading icon with 6 dp gap. Variants: **Primary** (accent fill, `onPrimary` text; hover +8 % `onPrimary` overlay, pressed +12 %); **Secondary** (`raised` fill, 1 dp `borderSubtle`, `textPrimary`; hover `selected` fill); **Ghost** (transparent, `textSecondary`; hover `raised` fill + `textPrimary`); **Danger** (Ghost with `error` text). Disabled: 38 % alpha. |
| `KasaneIconButton` | Square 32 / 40 dp, radius 6, Ghost behaviour, icon 18 / 24 dp. `toggled = true` → `selected` fill + `textPrimary` icon (never an accent fill). |
| `KasaneSegmented` | Container `raised`, 1 dp `borderSubtle`, radius 8, 2 dp inset. Segments radius 6, height 28 / 36 dp, `labelMedium`. Selected: `selected` fill, 1 dp `borderStrong`, `textPrimary`; idle `textSecondary`, hover `textPrimary`. Replaces `SegmentedButton` and single-choice `ToggleButton` rows. |
| `KasaneChoiceChip` | Height 28 / 32 dp, radius 6, 1 dp `borderSubtle`, `labelMedium`. Idle transparent + `textSecondary`; selected `selected` fill, `borderStrong`, `textPrimary`. No accent, no check-mark pill morph. |
| `KasaneTabs` | Text tabs, `labelLarge`, 36 dp tall, 16 dp apart. Selected `textPrimary` with a 2 dp `textPrimary` underline under the label width; idle `textSecondary`. A 1 dp `borderSubtle` line runs under the whole tab row. |
| `KasaneTextField` / search | Height 36 / 44 dp, radius 8, `raised` fill, 1 dp `borderSubtle` (hover `borderStrong`, focus 1 dp accent). Leading 16 dp icon `textSecondary`, placeholder `textMuted`, trailing clear icon button. |
| `KasaneCard` | `panel` fill, 1 dp `borderSubtle`, radius 10, padding 16 dp. Groups inside are split by dividers, not nested cards. |
| `KasaneListRow` (settings, menus of pages) | Min height 48 dp, padding 12 × 16 dp, radius 6, hover `raised`. Leading 18 dp icon `textSecondary` directly on the surface, title `titleSmall`, subtitle `bodySmall textSecondary`, trailing 16 dp chevron `textMuted` or a control. |
| `KasaneBanner` | Inline notice: `raised` fill, 1 dp `borderSubtle`, radius 8, 16 dp icon `textSecondary` (or `error` for errors), `bodyMedium textPrimary`, trailing Secondary or Ghost button. No tinted backgrounds. |
| `KasaneBadge` | Height 20 dp, radius 4, `raised` fill, `labelSmall textSecondary`. BPM, mood, "Explicit", counts. |
| `KasaneSwitch` | 40×22 dp, 16 dp thumb; off: transparent track, 1 dp `borderStrong`, `textSecondary` thumb; on: accent track, white thumb. |
| `KasaneSlider` | 4 dp track `borderStrong`, active part accent, 12 dp `textPrimary` thumb (grows to 14 dp on hover/drag). |
| `KasaneMorphPlayButton` | Accent square, radius 8 (10 at ≥ 56 dp), `onPrimary` glyph, press compression. The one place transport uses the accent. |
| `TrackListItem` / track rows | Radius 6, hover `raised`, context-menu-open `selected`. Playing track: accent title + playing glyph, **no** background tint. Artwork radius 4 (≤ 40 dp) / 6, 1 dp `borderSubtle`. |
| Navigation rail (desktop) | Items 56 × 52 dp, radius 8, 18 dp icon above `labelMedium` label. Idle: outline icon + `textSecondary`; hover `raised`; selected: `selected` fill, filled icon, `textPrimary`. No side notch, no accent. |
| Bottom bar (Android) | 64 dp, `panel` with a 1 dp top hairline. Selected: filled 24 dp icon on a 56 × 30 dp `selected` radius-8 indicator, `textPrimary` `labelSmall` label; idle outline icon + `textSecondary`. No accent. |
| Menus | `raised` card, 1 dp `borderSubtle`, radius 10, 4 dp inset; rows 32 dp (desktop) / 48 dp (Android), radius 6, hover `selected`; 16 dp icons `textSecondary`; group dividers. |
| Dialogs and sheets | `raised`, 1 dp `borderSubtle`, radius 14; title `titleMedium`; actions right-aligned: Ghost dismiss + Primary (or Danger) confirm. |
| Empty / error state | 48 dp `raised` square (radius 10, hairline) holding a 24 dp `textSecondary` icon, `titleMedium` title, `bodyMedium textSecondary` body (max 360 dp), then one Primary and at most one Secondary button. |
| Links (artist, album, playlist names) | Rest: inherit the surrounding text colour, **no underline**. Desktop hover: `textPrimary` + underline, hand cursor. Android pressed: `textPrimary`. Never accent-coloured. Applies to `LinkAnnotation` text (`TextLinkStyles`) and to clickable byline segments alike. |

## 6. Motion

All motion goes through `KasaneMotion` (`Motion.kt`). Spatial movement (panels, Now Playing,
sheets) uses the spatial springs; hover, press, selection and content crossfades use the
critically damped effects springs (no overshoot of colour or opacity). Hover/press fills fade with
`effectsFast`. No decorative loops; continuous phase animation is allowed only for real progress
(loading, live transitions).

## 7. Forbidden

Gradients, glows, glass, decorative background art inside app screens, accent-tinted fills,
coloured icon tiles, full pills, circular buttons, ExtraBold headings, uppercase tracked labels,
monospace text, emoji labels, pulsing elements, equaliser animations that convey no state.
If an element does not encode information or affordance, remove it.

## 8. Platform adaptation

| | Android | Desktop |
|---|---|---|
| Global nav | Bottom bar (Home · Search · Library) | Navigation rail + Settings at the bottom |
| Account access | Avatar in the Home top bar | Avatar atop the rail |
| Secondary actions | Long-press → bottom sheet | Right-click context menu, hover reveal |
| Density | `Touch` (40 dp controls, 48 dp targets) | `Compact` (32 dp controls) |
| Window adaptation | Single column; two panes at ≥ 600 dp | Two-pane detail at ≥ 1200 dp; Settings category pane at ≥ 1000 dp; tiling sizes per SCREEN_SPEC |
| Player | Floating mini-player + bottom-sheet Now Playing | Persistent player bar + Now Playing overlay + side queue panel |
| Input | Swipe, pull-to-refresh | Shortcuts (Space, Ctrl+←/→, Ctrl+F, Esc), Ctrl± scale, scroll |

## 9. Implementation notes

- `KasaneMaterialTheme` provides the Material theme (as the engine) plus `LocalKasaneTokens`.
  Screen code reads colours through `MaterialTheme.colorScheme` roles or `LocalKasaneTokens`,
  never raw hex, so Monet, light/dark and Pure Black work everywhere.
- `MixingArtwork` composes both covers during an Automix transition and follows live audio
  progress with `effectsFast` opacity; cancel/seek removes the transition immediately.
- The equaliser section stays a flat settings group: whole-row enable switch, preset chips,
  five sliders with frequency/gain labels, Reset; save/export/import are Ghost buttons.
- Deterministic offline screenshots of the desktop client:
  `KASANE_MD3E_EVIDENCE=1 ./gradlew :desktop:run --args="--render DIR"`
  (`KASANE_RENDER_WIDTH` / `KASANE_RENDER_HEIGHT` change the window size).

## Appendix — legacy Rose palette (frozen Tauri client only)

The Rust/Svelte client is frozen (decision D1) and keeps its old palette; do not port it to the
Kotlin clients: `Kasane Rose #EF5C7D` · `Kasane Crimson #D52F58` · `Kasane Wine #790F32` ·
`Wine Subtle #2B121B` · `Background #0C0D10` · `Surface #14151B` · `Text Primary #FFFFFF` ·
`Text Secondary #9E9E9E`.
