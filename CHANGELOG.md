# Changelog

## Unreleased

- Library categories use scrollable chips on both clients. Background refresh no longer covers the Home header.

- Signed-in and guest library controls keep their full button height. Timed words follow the text direction, and changing tracks cancels previous Android lyric lookups.
- Desktop Now Playing now uses three columns on wide screens. Offline lyrics explain when no copy has been saved.
- Queue keeps the track count visible during shuffle. Desktop can pause or resume from the current queue row. Both clients share timed lyric emphasis and right-to-left scaling.

- Desktop shows playlist shortcuts from the current session in the expanded sidebar.
- Cache limits wrap during setup on both clients. Android keeps the current step on rotation and returns to welcome on Back.
- Android and Desktop: search within History using the same library search field as Local files. Account actions wrap at narrow widths, and manual Connect pairing has a labelled address field.

- Android: Back from Kasane Connect returns to the screen that opened it and restores the active Settings topic.
- Android and Desktop: menus use Studio controls for track and device actions. Desktop also uses the Studio menu for account shortcuts and collection sorting.

- Desktop: the sidebar can be expanded, icons-only or hidden and the Now Playing panel shown or hidden independently (toolbar buttons, `Ctrl+B`, `Ctrl+Shift+B`, `Ctrl+J`, right-click menu on the sidebar button); the choice is remembered and the window adapts the drawn layout to its width without overwriting it; width changes animate and compact items show tooltips.
- Android: Studio 2.0 navigation and floating mini-player with the wipe, and a bottom search field in online and Offline Only modes. Landscape and tablet navigation uses a rail, and landscape Now Playing places the transport beside the artwork.
- Android and Desktop: both clients use Studio components directly for text, controls, dialogs and notices.
- Documentation: approved Kasane Studio 2.0 as the design system (Compose Foundation, no Material 3; Dark, Light and AMOLED themes; platform compositions for phone, tablet, desktop and Android TV; collapsible desktop panels) and added the migration plan (`docs/STUDIO_2_MIGRATION.md`). No behaviour change yet.

- Settings on Android and Desktop are organised into the same eleven topics (Account, Appearance, Playback, Sound, Personalization, Downloads & storage, Devices, Integrations, Data & privacy, Network, About) with a search field that finds any setting by name or keyword. No setting was removed.
- Library: Android and Desktop share an Overview for saved music, history, local files and signed-in collections. Playlists, Albums and Artists support search, sort and a remembered list or grid layout.
- Desktop: Search is available in the window toolbar. Ctrl+K and Ctrl+F focus it.
- Android and Desktop: Search opens on All, groups results by type, and highlights a featured artist when YouTube Music returns one.
- Track menus show Track details, including cached tempo and key when available. Desktop also offers the I shortcut and a Details pane in Now Playing.
- Fixed: the desktop test JVM crashed intermittently in `SecretServiceStore` (variadic libsecret calls made through JNA); it now uses libsecret's non-variadic functions.

- Added a one-day debug APK artifact for pushes to `dev` and local KasaneDev install scripts.

- Fixed:
  - Android 8–14: Kasane crashed whenever audio analysis finished a track and kept crashing after
    every restart. Shared analysis called `List.removeLast()`, which Android provides only from
    API 35. A unit test now rejects Java 21 collection methods in the Android bytecode.
  - Linux: Kasane Nightly (or Kasane) appeared twice in the application menu after an in-app update
    of a copy installed with the one-line installer. `scripts/install.sh` now runs the archive's
    `install.sh`, so both paths share `~/.local/opt/<package>` and one desktop entry, and the
    archive installer removes the old `~/.local/share/<name>` copy and its menu entry.
  - Linux: the running window did not belong to its launcher in KDE/GNOME task bars (it showed as a
    second app) because its WM_CLASS was `cord-kasane-desktop-MainKt`; it is now `kasane-compose`
    or `kasane-nightly`, matching `StartupWMClass` of each channel's desktop entry.
  - Desktop: cancelling or removing a download no longer waits for a stalled connection (up to the 60 s
    read timeout); the in-flight range request is aborted immediately and the next queued download
    starts right away.
  - Settings gear icon redrawn (clean ring, no jagged corners); filled Home, Search, Library and
    Settings nav icons redrawn with softened corners.
  - Artist and album links are no longer underlined at rest; they show the surrounding text colour,
    and on hover (desktop) or press (Android) switch to the primary text colour, never the accent.
  - Desktop mini-player and Now Playing showed no artist for tracks started from Home "Speed dial";
    the missing artist, album, duration and artwork are now filled from the track's radio page.
    Android still shows no artist for those tracks (see `docs/KNOWN_ISSUES.md`, KI-107).
- Changed:
  - Navigation selection (desktop rail and bottom bar, Android bottom bar) uses a neutral raised
    fill with a filled icon instead of an accent tint, notch or border.
  - Kasane Studio conformance sweep (Android & Desktop): track rows no longer tint the playing row,
    banners (`KasaneBanner`), tabs (`KasaneTabs`), chips, mood chips, settings and library icons,
    empty states, shuffle buttons and the analysis status use neutral surfaces instead of accent
    fills; buttons are 6 dp rectangles instead of pills.
  - Release notes in the update UI are rendered as structured text (headings, bullets, linked
    commits) in a scrollable area with a "View on GitHub" action, instead of truncated raw Markdown.
- Diagnostics (Android & Desktop):
  - Added opt-in `"Send logs to GlitchTip"` action in Settings (`SentryClient.sendLogs`, redacted
    48 KB tail) protected by persistent client-side rate limits (10-minute cooldown, 5 uploads/24h,
    60s failure backoff) and hourly/deduplicated rate limiting on automatic `PlaybackError` events.
- Design System & Icons (`Kasane Studio`):
  - Fixed `KasaneIcons.SettingsFilled` center hole (`PathFillType.EvenOdd` combined outer gear +
    inner ring), weighted active `SearchFilled`/`LibraryFilled` strokes, and split
    `ThumbDownFilled` wrist cuff.
  - Replaced remaining stock Material 3 controls with **Kasane Studio** primitives: compact
    `KasaneSwitch` (`40×22 dp`), `6 dp` hairline `KasaneChoiceChip`, unified continuous
    `KasaneSlider`, `8 dp` hover/active `TrackListItem` framing, custom Desktop Studio rail and
    bottom bar, and Android Studio bottom bar + `1 dp` hairline mini-player framing.
  - Replaced Material 3 Expressive surfaces, shapes, and springs with the Linear × Raycast-inspired
    **Kasane Studio** design system (`Obsidian` dark / `Porcelain` light, `1 dp` hairlines, tight
    `4–14 dp` radii, tabular numerals, crisp high-damping springs) and exported platform-agnostic
    tokens to `docs/design-tokens.json`.
  - Replaced `material-icons-extended` across `:ui`, `:app`, and `:desktop` with custom
    Lucide/Phosphor-style `KasaneIcons` (`ImageVector` set).
- Build Size & Minification:
  - Enabled Android R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) with narrow keep rules,
    added `-PkasaneAbi=<abi>` / `arm64-v8a` release APK output (33 MB universal / 13 MB `arm64-v8a`),
    enabled Desktop ProGuard (`createReleaseDistributable`, 65 MB `.tar.gz` vs 121.5 MB baseline),
    and restricted Desktop ONNX Runtime native packaging to the target host OS/arch.
- Neural Music Analysis (`Discogs-EffNet + MTG-Jamendo Mood/Theme`):
  - Replaced `MusiCNN` (7 ONNX models, 200-d MSD embeddings) with Essentia **Discogs-EffNet**
    (`discogs-effnet-bsdynamic-1.onnx`, 18.03 MB, 1280-d embeddings + 400 Discogs styles) and
    **MTG-Jamendo Mood/Theme** (`mtg_jamendo_moodtheme-discogs-effnet-1.onnx`, 2.74 MB, 56
    moods/themes), total 20.8 MB across 2 ONNX files (`CC BY-NC-SA 4.0`).
  - Wired all 7 `Mood` categories (`ENERGETIC`, `RELAXED`, `MELANCHOLIC`, `EUPHORIC`, `AGGRESSIVE`,
    `ATMOSPHERIC`, `FOCUSED`) into `TrackMoodClassifier` (`MOOD_ALGO_VERSION = 3`), updated
    `acousticSimilarity` for 1280-d L2-normalized embeddings, and bumped neural cache revision to
    `v3-` (`mono22050-structure-v3`).
- Neural Vocal Detection (`FireRedVAD`):
  - Upgraded to **FireRedVAD AED** (`fireredvad_aed.onnx` 2.35 MB + Kaldi `cmvn.ark`, Apache-2.0 / MIT)
    classifying `[speech, singing, music]` over full 16 kHz intro (up to 24 s) and outro (up to 36 s)
    windows via `VocalWindows` while preserving mid-track detections.
- Audio Analysis (`DspCore`):
  - Improved BPM detection (`ALGO_VERSION = 6`) with local adaptive onset subtraction and normalized
    autocorrelation prominence gating so compressed modern tracks retain reliable tempo grids.
- Network & Proxy (Android & Desktop):
  - Added built-in `sing-box` core support (`ProxyMode.SING_BOX`) with URI parsing (`vless://`
    with Reality/XTLS-Vision/WS/gRPC/HTTPUpgrade, `hysteria2://`/`hy2://`, `tuic://`, `trojan://`,
    `ss://`, `vmess://`, `anytls://`) and raw `sing-box` JSON configs, `qWDTT / TURN` local SOCKS5
    preset (`127.0.0.1:1080`), on-demand SHA-256-verified Desktop binary download (`v1.14.9`),
    custom/PATH binary fallback, and an `arm64 +singbox` Android APK build variant.
  - Added `paths-ignore` for docs/Markdown and single-pass `-PkasaneAbiSplits=true` in CI.
  - Added configurable per-app HTTP / SOCKS5 proxy support (`Settings -> General -> Network & proxy`)
    with routing scopes (`All`, `YouTube only`, `API only`), custom bypass domains (automatic
    localhost/LAN bypass), local-core presets (Xray, Mihomo, sing-box), URI paste, and live
    connection probing.
  - Routed Android Media3 streams/downloads (`OkHttpMediaDataSource`) and Coil artwork through the
    shared `OkHttpClient`.
- Installers: added one-line desktop installers for Linux (`scripts/install.sh`, POSIX `sh`) and
  Windows (`scripts/install.ps1`, PowerShell) with `SHA256SUMS` verification.
- Downloads & Tests: fixed an `OfflineManager` cancellation resurrection race with mutex-guarded
  state transitions, and made `MiniPlayerBarTest` offline-deterministic.

- Offline Home (Android & Desktop): replaced local recommendation shelves with a unified
  playlist view of saved and imported tracks (header, Play/Shuffle, inline filter).
- Saved & Local Library (Android & Desktop): added inline search/filter and Shuffle controls;
  Desktop Library now keeps the Local tab reachable when signed out.
- Downloads (Android & Desktop):
  - Fixed downloads hanging indefinitely when started on mobile data and switching to Wi-Fi
    (requeues active transfer on network changes, evicts stale connection pool, and eliminates
    retry/block spin-loops).
  - Made download cancellation immediate (`remove` / `cancelAll` clean up rows, progress,
    partial files, and abort active transfers without resurrecting queued items).
  - Added a `"Download network"` segmented choice (`Wi-Fi only` / `Wi-Fi & mobile`) in Android
    Storage settings plus a quick-switch `"Use mobile data"` banner in Downloads when held for Wi-Fi.
- Audio analysis & MusiCNN:
  - Cached ONNX sessions with 20s idle release, one-time model integrity verification, precomputed
    sparse Slaney mel filterbank, dynamic patch batching, skipped unused danceability head, and
    seek-only excerpt decoding on Android (`MediaCodec`) and Desktop (`ffmpeg`).
  - Eliminated per-frame FFT allocations in `StreamingAnalyzer`, moved `AnalysisTap` decimation
    to a background `MIN_PRIORITY` executor, and fixed mid-song high-energy `LBL_OUTRO` mislabelling.
- Mood Engine, Automix & Smart Mix:
  - Recalibrated `MoodEngine` (v2) with temperature-scaled softmax, vocal/instrumental terms,
    corrected confidence scaling, true UTC listening timestamps, and local `DayPart` buckets.
  - Added Sona-inspired DJ transition tools (`BASS_SWAP`, `FILTER_SWEEP`, `VINYL_BRAKE`,
    `VOCAL_HANDOFF`, `ECHO_OUT`, `BEAT_CUT`, `CROSSFADE`), vocal ducking, even-bar fade quantization,
    Android biquad DJ DSP (`AutomixEchoProcessor`), Desktop mpv `lavfi` sweeps, single-seek
    crossfade handoff, and offline candidate fallback when online candidates are disabled.
  - Smart Mix queue signatures now track full mood-weight vectors and prefer artist diversity.
- Updater & Releases:
  - Nightly builds now detect `nightly-<N>` GitHub pre-releases directly via `/releases` and compare
    build numbers; Stable builds query `/releases/latest` first so pre-releases never hide them.
  - Rewrote `.github/workflows/release.yml` release notes with `Changelog`, `What's Changed`,
    `Commits`, and `Full Changelog` compare links.

- Android Nightly: opt-in local diagnostics now include slow and failed YouTube requests,
  buffering, sign-in page timing and player sheet frame gaps.
- Connect: subscribe before sending pairing messages so fast replies are not lost.

- Android: import complete OpenTune downloads and local playlist queues from `.backup` files in Library → Local files → Import OpenTune backup. Select one or more imported copies to remove them without changing the originals.

- Build Nightly on pushes to `main`. Retire the Rust/Tauri and Svelte client; keep the shared JavaScript verifier.
- Register Connect loads before starting them so a newer load can cancel the previous one.

- GitHub Actions now publishes Nightly prereleases only. Linux and Windows packaging
  use the Desktop module's Gradle output directory. Regular releases remain manual.

- Desktop: defer account restoration until online, preserve automatic queue markers and split linked artist names.
- Nightly: Automix and Smart Mix remain unreliable. Transitions can be abrupt and mood changes may leave the queue unchanged.

- Reuse Android playback analysis and preserve full results on skips. Correct the analysis clock
  for 48 kHz audio and pass PCM through unchanged when echo and gain processing are idle.
- Reuse FFT coefficients on Android and Linux without reducing spectral resolution or MusiCNN coverage.

- Linux media controls report short seeks and ignore stale or out-of-bounds position requests.

- Desktop rejects mismatched audio slices and stops on empty responses during streaming.
- Desktop reads Offline Only before the first HTTP request, rejects incorrect audio ranges and preserves saved artwork metadata.

- Use optional local MusiCNN similarity and mood hints alongside listening history in Smart Mix and offline recommendations.

- Sample separated music sections for MusiCNN instead of the opening six seconds. Refresh the neural cache only.

- Compress native libraries in Android APKs and support opt-in per-ABI builds.
- Prevent an immediate disable or delete action being lost when model verification finishes.

- Add optional MusiCNN pack controls and background analysis of decoded music on Android and Linux.

Work since 0.2.0-alpha. Several items are experimental and are being stabilized; see
`docs/FEATURE_MATRIX.md` for what is verified on which client.

### Added

- **Automix (experimental)** — on-device analysis (BPM, key, energy, structure) and
  beat/loudness-aware transitions between tracks; transition explanation in the queue.
- **Listener profile and mood engine** — long-term preferences plus session mood derived from
  skips/completions, manual mood selection, offline recommendations from saved music.
- **Local music import** (files, folders, zip) with background audio analysis.
- **Channel themes / Monet-style accents**, Material 3 Expressive redesign, OLED palette.
- **Lyrics** — timing scaling for sped-up/slowed versions; offline lyric storage.
- **Opt-in diagnostics** (self-hosted GlitchTip) with redaction of cookies, tokens and paths.
- Context menus for tracks, albums and playlists; playlist picker; playback reporting.

### Changed

- Toolchain upgrade: Gradle 9.5, AGP 9.3.1.
- Infinite Home feed, offline artwork sweep, analysis preemption during playback.

### Fixed

- Layout degradation on tiling-window resize; crossfade continuity; scoring rotation;
  offline-gate closure; seek-window handling.

### Repository

- Internal agent reports, benchmark results and agent tooling are no longer tracked.
- Added the Google Sans Flex OFL license text.

## 0.2.0-alpha

First public alpha of the Kotlin Multiplatform architecture. Android and Compose Desktop are
the actively developed clients; the Tauri/Rust desktop is frozen and kept in-tree for
reference.

### Highlights

- **Compose Desktop Linux client** — full client on shared Kotlin logic: catalog, playback,
  library, offline, lyrics, Connect; ships as a tarball with a bundled JVM runtime and an
  `install.sh` that registers a desktop entry (no sudo).
- **Kasane Connect** — TLS device pairing, remote control (queue, seek, play/pause, volume,
  shuffle/repeat), playback transfer with position handoff and a single-performer arbiter;
  mDNS discovery fixed so Linux is visible to Android (QU-bit masking, periodic re-announce,
  rebind on network change).
- **Offline on both clients** — resumable saved tracks, listen-through cache, Offline Only
  mode, downloads UI with retry/remove; unified save policy (verified streams only).
- **Lyrics** — synchronized lyrics (AMLL TTML DB, LRCLIB, YouTube Music) with word/line
  highlighting, tap-to-seek, ±250 ms offset, manual source selection; offline lyric storage.
- **Onboarding** — two-step first run (sign-in or guest → offline/metadata preferences);
  guest mode no longer resurrects a stale session.
- **Release metadata** — MusicBrainz + Cover Art Archive enrichment for saved tracks.
- **Shared playback logic** — one queue policy (including anchored radio that does not
  restart the playing track), play-count threshold (~30 s/half-track), watch-time reporting
  and stream selection across clients.
- **Sign-in on Linux** — system WebKitGTK login window; session persisted via Secret Service;
  readiness signaling removes the dead button lock.
- **Graceful process shutdown** — child processes (verifier helper, login helper, mpv) get
  SIGTERM with an escalation timeout instead of unconditional SIGKILL.

### Known limitations

- Guest playback is best-effort (YouTube may cut anonymous streams); signed-in verified
  playback is the reliable path. SABR-only tracks are not supported.
- Connect multi-device behavior is verified in loopback; real-network validation is ongoing.
- Alpha quality: UI and provider behavior are still evolving.

## Earlier

- **0.1.x alphas** — Android client bring-up (Media3 playback, catalog, Room library),
  Tauri/Rust Linux client (frozen since), KMP migration start.
