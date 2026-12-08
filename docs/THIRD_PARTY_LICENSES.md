# Third-party licenses

Audit of dependencies and bundled material (2026-12-08). Kasane itself is licensed under GPL-3.0-only (`LICENSE`). Re-run the audit whenever dependencies change.

## Kotlin / Android / Desktop (shipped)

| Dependency | License |
|---|---|
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Apache-2.0 |
| Jetpack Compose, Material 3, Media3, Room, AndroidX | Apache-2.0 |
| JetBrains Compose Multiplatform | Apache-2.0 |
| OkHttp 4.12 | Apache-2.0 |
| Coil 2.7 | Apache-2.0 |
| sh.calvin.reorderable | Apache-2.0 |
| JmDNS 3.5.9 | Apache-2.0 |
| JNA 5.14 | Apache-2.0 OR LGPL-2.1 (used under Apache-2.0) |
| dbus-java 5.1.1 | MIT |
| material-kolor 2.1 | MIT |
| SLF4J (jdk14 binding) | MIT |
| android-json (`com.vaadin.external.google`) | Apache-2.0 |

`org.json:json` (JSON License, "used for Good, not Evil") was replaced by `android-json`, an Apache-2.0
copy of Android's `org.json`, because the former is not an open-source license and was shipped in the
desktop distribution.

Test-only: MockWebServer (Apache-2.0), JUnit, kotlin-test.

## JavaScript verifier bundle (shipped inside both clients)

`bgutils-js` (MIT) and `youtubei.js` (MIT) are bundled with esbuild; notices are in `third_party/`.
All other npm packages are build-time tooling for the frozen Svelte client (MIT, ISC, Apache-2.0,
BSD; `caniuse-lite` is CC-BY-4.0 data). The agent-tooling package `impeccable` (custom license) was
removed from `package.json`.

## Rust (frozen legacy client, not part of releases)

About 600 crates: MIT / Apache-2.0 / ISC / BSD / Unicode-3.0 / Zlib / CDLA-Permissive-2.0, plus 21
MPL-2.0 crates (file-level copyleft, unmodified). Workspace crates have no `license` field until the
project license is chosen.

## Fonts and media

- Google Sans Flex: SIL OFL 1.1, text in `third_party/google-sans-flex-OFL.txt`.
- Logos and onboarding artwork in `assets/` are original project material.
- Lyrics (AMLL TTML DB, LRCLIB) and metadata (MusicBrainz, Cover Art Archive) are fetched at runtime and not redistributed.

## External runtime programs (not bundled)

`mpv` (GPL-2.0+/LGPL-2.1+) is started as a separate process over IPC and is not linked. WebKitGTK is a
system library.

## Compatibility with GPL-3.0-only

| License family | Verdict |
|---|---|
| Apache-2.0 (AndroidX, Compose, Kotlin, OkHttp, Coil, JmDNS, android-json) | Compatible: Apache-2.0 code may be combined into a GPLv3 work. |
| MIT / BSD / ISC / Zlib / Unicode-3.0 / CDLA-Permissive-2.0 | Compatible; keep the copyright and permission notices. |
| MPL-2.0 (Rust crates, frozen client) | Compatible with GPLv3 (MPL-2.0 section 3.3); files stay under MPL-2.0. |
| LGPL (JNA alternative license, system GTK/WebKit) | Compatible; JNA is used under Apache-2.0, system libraries are dynamically linked. |
| SIL OFL 1.1 (Google Sans Flex) | A font bundled as a separate resource, not combined into code; the font stays under OFL and must not be sold alone. |
| CC-BY-4.0 (`caniuse-lite`, dev tooling only) | Not shipped. |
| `mpv` (GPL/LGPL) | Separate process over IPC; no linking. |

No incompatible dependency was found. The previously shipped `org.json` (JSON License) was the only
non-free one and has been replaced.

## Notices that must ship with binaries

- `LICENSE` (GPL-3.0 text), `THIRD_PARTY_LICENSES.md` and `third_party/` are now copied into the Linux
  release tarball by `packaging/linux/stage-desktop.sh`.
- Open items: add the same files to the Windows zip and an in-app "Open source licenses" entry (AndroidX/Kotlin
  Apache-2.0 notices are required in the Android APK; not yet generated automatically).
