# Changelog

## Unreleased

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
