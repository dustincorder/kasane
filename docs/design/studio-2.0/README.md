# Kasane Studio 2.0 — visual reference

The approved prototypes are the visual standard for the migration (`../../STUDIO_2_MIGRATION.md`). They are Compose
previews rendered offline with `android preview render`; they are not production code.

## Where they live

Local design lab (not tracked: `build/` is git-ignored): `build/design-lab/`

| What | Path |
|---|---|
| **Approved renders** (full size PNG) | `build/design-lab/renders/studio-2.0/<theme>/<form-factor>/<n>-<screen>.png`, themes `dark`, `light`, `amoled` |
| Gallery | `build/design-lab/gallery/studio-2.0.html` |
| Prototype source | `build/design-lab/lab/src/main/kotlin/cord/kasane/lab/s/` (design system, shells, panes, stress cases, previews) |
| History | `renders/d/` and `lab/.../d/` — concept D v1 with Obi spines (superseded, kept for comparison); `renders/a|b|c` — first three concepts |
| Rebuild | `build/design-lab/render-studio.sh [theme ...]` |
| Direction and adaptive rules | `build/design-lab/concepts/d-merge/` |

Form factors: Android phone portrait/landscape, tablet portrait/landscape, desktop 1366×768, 1920×1080, narrow 560×800,
adaptation at 1000×700, Android TV 1920×1080. Screens: Home, Search, Library, Now Playing, Settings; extras: design-system
sheet, track details, edge cases (long and localized text, RTL, missing cover and lyrics, font scale 1.3), desktop panel
states (compact with tooltip, hidden, drawer, menu, animation frames).

The renders are deliberately kept out of git: they contain third-party album artwork taken from YouTube Music during the
guest survey. Before they can move into the repository a cover-free set (placeholders only) must be produced.

## What is normative

The prototypes fix composition, proportions, density, colour use and marks per form factor. Exact values are in
`../../design-system.md` and `../../design-tokens.json`; where they differ from a render, the documents win. Illustrative
data in the prototypes (lyrics lines, most durations, BPM, counts) is not product content. Library and Settings structure
shown there is an example, not a decision.

## Review checklist for a migrated screen

- Same composition as the render for this form factor; no stretched phone layout.
- Clean artwork; state shown by marks in the text line; placeholder when the cover is missing.
- Wipe only where specified; primary action is a paper button; accent only where allowed.
- BPM and key only in Track details.
- Dark, Light and AMOLED; long and localized text; RTL; missing lyrics; font scale 2.0.
- Desktop: panel states, tooltips, shortcuts, persistence. TV: one focus, D-pad only.
