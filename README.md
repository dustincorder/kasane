# Kasane

<p align="center"><img src="assets/logo.svg" alt="Kasane" width="128" height="128"></p>

Kasane is a YouTube Music client for Android and Linux. Both clients are Kotlin Multiplatform
(Jetpack Compose / Compose Desktop) and share catalog, playback, library, offline, lyrics and
Connect logic. This is an early alpha: interfaces and provider behavior are still evolving.

[Downloads](https://github.com/dustincorder/kasane/releases) · [Changelog](CHANGELOG.md) · [Known issues](docs/KNOWN_ISSUES.md)

> [!WARNING]
> Automix and Smart Mix are unreliable in Nightly. Transitions may cut tracks short,
> and mood changes may not refresh the queue. Disable both for predictable playback.

## Choose a build

Each push to `main` starts a Nightly build. Successful builds publish prereleases only. Stable releases are published manually.
Nightly uses separate app data on Android and Linux, so it can coexist with the regular client.

- **Android:** choose the universal Nightly APK. Updates require the same signing key.
  Avoid `-ci` APKs if you need in-place updates. Do not uninstall to resolve a signature mismatch.
- **Linux x86-64:** choose the Nightly `.tar.gz` or use the one-line installer below.
- **Windows x86-64:** the portable ZIP is experimental. See [Windows limitations](docs/windows-support.md).

Android and Linux share the Compose Foundation-based Kasane Studio design system, with Dark, Light and AMOLED
themes. On Android, the Search field stays at the bottom of the Search screen. [Screen specifications](docs/SCREEN_SPEC.md)

## Quick install (Desktop)

**Linux (x86-64, works in `sh`, `bash`, `zsh`):**

```sh
curl -fsSL https://raw.githubusercontent.com/dustincorder/kasane/main/scripts/install.sh | sh
```

For the Nightly pre-release channel:

```sh
curl -fsSL https://raw.githubusercontent.com/dustincorder/kasane/main/scripts/install.sh | sh -s -- --nightly
```

The script runs the release archive's own `install.sh` (see [Install Linux](#install-linux)), so the
app lands in `~/.local/opt/kasane-compose` or `~/.local/opt/kasane-nightly`, the same place in-app
updates write to, and adds a `kasane` / `kasane-nightly` command to `~/.local/bin`. Copies left in
`~/.local/share/kasane*` by earlier versions of the script are removed together with their
duplicate menu entry. Add `--uninstall` (with `--nightly` for that channel) to remove the app.

**Windows (PowerShell, x86-64):**

```powershell
irm https://raw.githubusercontent.com/dustincorder/kasane/main/scripts/install.ps1 | iex
```

For the Nightly pre-release channel:

```powershell
& ([scriptblock]::Create((irm https://raw.githubusercontent.com/dustincorder/kasane/main/scripts/install.ps1))) -Nightly
```

## Clients

In Settings > Playback, [optional MusiCNN analysis](docs/architecture/neural-analysis.md)
can cache local audio features. Download the separately licensed weights before going offline,
then enable analysis. It helps Smart Mix, mood estimates and offline suggestions without changing YouTube Music shelves.
Android reuses the existing spectral analysis on replay, even when MusiCNN still needs audio excerpts.
Android releases use a compressed universal APK. For local single-ABI builds see
[Android packaging](docs/architecture/neural-analysis.md#android-packaging).

| Client | Stack | Status |
|---|---|---|
| Android (`cord.kasane.music`) | Kotlin, Jetpack Compose, Media3/ExoPlayer, Room | Active development |
| Linux (`cord.kasane.desktop`) | Compose Desktop (KMP), bundled JVM runtime, mpv audio engine | Active development, target Linux client |

## Move offline music from OpenTune (Android)

Create a local `.backup` in OpenTune under Settings → Backup and restore.
In Kasane, open Library → Local files → Import OpenTune backup and select the backup on the device.
To undo an import, choose Select tracks to remove, select the copies and confirm removal.
Original files and backups are not deleted.
Keep the original app and backup until you have checked playback and playlist order.
Do not share backups: they may contain private settings.

Kasane imports complete downloads and the playable part of each playlist, not account
settings, cloud likes or history. A database-only backup has no playable audio.
Other clients need the same Media3 archive layout or a ZIP of ordinary audio files.
See [format limits](docs/kasane-export-format.md#opentune-offline-backups).

## Troubleshoot Android Nightly

Enable **Settings → Diagnostics → Share diagnostics** before reproducing a problem.
Use **Export diagnostics** afterwards, review the archive and share it privately.
Automatic crash reports are not required. Disable diagnostics when finished.
Nightly records slow or failed YouTube calls, buffering, sign-in page timings and
frame gaps around player transitions. Frame gaps are not a GPU trace or a VPN diagnosis.

## Features

- YouTube Music catalog: Home shelves, five-type search, artist/album/playlist pages.
- Playback: verified Web stream resolution with a BotGuard proof-of-origin, iOS HLS fallback,
  queue with play-next/reorder/remove, shuffle, repeat, and radio continuation.
- On Linux, open Library → Playlists to populate the expanded sidebar with up to eight shortcuts. They clear on sign-out or switching to Offline Only.
- Wide Desktop Now Playing windows show controls, lyrics and queue together. Hide either panel from the toolbar.
- Queue shows the number of upcoming tracks. Select a timed lyric to seek to that line during playback.
- First launch lets you choose offline mode, caching and a cache limit from 512 MB to 4 GB.
- Account: Google sign-in (Android WebView, Linux system WebKitGTK) or guest mode; account
  library, likes and remote listening history when signed in.
- Linux media controls support precise seeking through MPRIS. The player ignores stale
  position requests after a track change.
- Offline: saved music with resumable downloads, listen cache, Offline Only mode — on both
  Android and Linux. On Linux, the player checks audio chunk lengths and reported byte
  ranges before passing data to mpv and the listen cache.
- Lyrics: synchronized (word/line) lyrics from AMLL TTML DB, LRCLIB and YouTube Music, manual
  source selection and ±250 ms offset.
- Release metadata: MusicBrainz + Cover Art Archive enrichment for saved tracks.
- Kasane Connect: TLS pairing between devices, remote control (queue, seek, volume,
  shuffle/repeat) and playback transfer with position handoff.

## Install Linux

The archive includes a JVM. Set `version` to the version in the downloaded filename:

```bash
version=0.2.1-alpha
tar -xzf "kasane-desktop-linux-x86_64-${version}-nightly.tar.gz"
cd "kasane-desktop-${version}"
./install.sh        # installs to ~/.local/opt/kasane-nightly without sudo
```

To run without installing, use `./kasane-nightly-run` from the unpacked directory.
For a regular release, omit `-nightly` from the archive name and use `./kasane`.

Requirements: `mpv` 0.38+ in `PATH` (audio engine, spawned via IPC — not linked), WebKitGTK
(for the sign-in helper and stream verification), a working X11/Wayland desktop.

## Build from source

From the repository root, run `npm ci && npm run build:verifier` before building either client.
See [development and release instructions](docs/DEVELOPMENT.md).

### Android

Requirements: JDK 17 and Android SDK 35.

```bash
cd android
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

Debug APK: `android/app/build/outputs/apk/debug/app-debug.apk`.

### Linux (Compose Desktop)

Requirements: JDK 21 toolchain, `mpv`, Node 20+ (to build the embedded verifier bundle).

```bash
npm run build:verifier            # verifier/dist/kasane-verifier.js is required by the build
cd android
./gradlew :desktop:run            # run from source
./gradlew :desktop:test           # unit tests
./gradlew :desktop:createDistributable   # AppDir under desktop-compose/build/compose/binaries/
```

Headless verification modes: `:desktop:run --args="--smoke"` (playback), `--connect-smoke`
(two-instance Connect loopback), `--render DIR` (screenshots).

## Known limitations

- **Alpha quality**: expect rough edges; interfaces and behavior change between releases.
- **Guest playback is best-effort**: YouTube may interrupt anonymous streams (~30 s cap) or
  require sign-in for some tracks; signed-in playback via the verified resolver is the
  reliable path.
- **SABR-only tracks** are not playable yet; a small share of catalog entries may fail.
- **Connect** is verified in loopback smoke tests; multi-device behavior on real networks is
  still being validated.
- **Linux**: requires `mpv` and WebKitGTK; Wayland/X11 windowing quirks possible; distribution
  is ~180 MB because of the bundled JVM.

Engineering-level issue tracking lives in `docs/KNOWN_ISSUES.md` (Russian).

## Project documentation

- [Contributing](CONTRIBUTING.md) and [agent rules](AGENTS.md)
- [Architecture](docs/ARCHITECTURE.md) and [feature matrix](docs/FEATURE_MATRIX.md) (which
  client implements what, with evidence)
- [Product spec](docs/PRODUCT_SPEC.md), [roadmap](docs/ROADMAP.md)
- [Android Dev APK and KasaneDev emulator](docs/DEVELOPMENT.md#android-dev-apk)
- [Development and testing](docs/DEVELOPMENT.md)
- [Connect protocol](docs/connect/protocol.md)

Most internal documentation is in Russian; the README and public docs are in English.

## Acknowledgments

- **nx_d1frnt ([nx-d1frnt/Sona](https://github.com/nx-d1frnt/Sona))** — inspiration for
  background-vocal lyrics layout and Automix / Smart Mix audio transition ideas.

## License

Kasane is free software, licensed under the [GNU General Public License v3.0 only](LICENSE)
(`GPL-3.0-only`). Third-party components keep their own licenses; see
[docs/THIRD_PARTY_LICENSES.md](docs/THIRD_PARTY_LICENSES.md) and `third_party/`.
