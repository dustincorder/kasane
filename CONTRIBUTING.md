# Contributing to Kasane

Thanks for helping. Kasane is an early-alpha YouTube Music client for Android and Linux. Read
[README.md](README.md) for the overview and [AGENTS.md](AGENTS.md) for the engineering rules, which apply to
human contributors as well.

## Environment

- JDK 17+ (the desktop build uses a JDK 21 toolchain) and the Android SDK 35 (`android/local.properties` with `sdk.dir`).
- Node 20+ (builds the embedded verifier bundle).
- `mpv` 0.38+ in `PATH` to run the Linux client; WebKitGTK for sign-in on Linux.
- Rust stable only if you touch the frozen legacy client or the Connect protocol.

```sh
npm ci
npm run build:verifier        # creates verifier/dist/kasane-verifier.js (required by both clients)
```

## Build and run

```sh
cd android
./gradlew :app:assembleDebug          # Android debug APK
./gradlew :desktop:run                # Linux client from source
./gradlew :desktop:createDistributable
```

Run a single Gradle build at a time; builds are memory-heavy.

## Repository layout

| Path | Contents |
|---|---|
| `shared/` | Platform-independent Kotlin: catalog, queue, offline policy, analysis, Automix, lyrics, Connect core |
| `shared-ui/` | Compose components used by both clients |
| `android/app/` | Android client (Media3, Room, MediaSession) |
| `desktop-compose/` | Linux client (Compose Desktop, mpv, MPRIS) |
| `verifier/` | JavaScript stream-verification bundle |
| `crates/`, `src-tauri/`, `src/` | Frozen legacy Rust/Tauri client (no new features) |
| `docs/` | Architecture, specs, protocol, research |

Put logic in `shared/` and platform integration in the clients. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Code style

- Idiomatic Kotlin, existing formatting and naming. No unrelated reformatting or renames in a PR.
- No stubs or placeholder implementations; hide unsupported actions or return explicit errors.
- Do not catch and ignore exceptions; do not log cookies, tokens or signed URLs.
- UI follows Material 3 Expressive and the project rules in `docs/UX_GUIDELINES.md`, `docs/SCREEN_SPEC.md` and `docs/design-system.md`.
- Keep the app light: no polling when a callback exists, bounded caches, no heavy dependencies without justification.

## Testing

```sh
cd android
./gradlew :shared:jvmTest :desktop:test :app:testDebugUnitTest
```

- Changes in `shared/` or `shared-ui/` must be tested on both clients.
- Bug fixes need a regression test that fails before the fix.
- Tests must not touch a real YouTube account or the network by default. Live checks are opt-in (see [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)).
- Do not run instrumented Android tests, `adb uninstall` or `pm clear` on a device that holds data you care about.
- For playback, audio and UI changes, describe how you exercised the real app, not just the unit tests.

`scripts/verify.sh` runs every suite including the legacy Rust and Svelte checks.

## Pull requests

1. Open an issue first for larger changes.
2. Keep PRs focused, with small logical commits and imperative subject lines that explain why.
3. Update `CHANGELOG.md` and the relevant documentation when behavior changes.
4. Fill in the PR template: what changed, how you verified it, what you could not verify, and Android/Linux parity.
5. Do not include secrets, personal data, local paths or device addresses.

## Bug reports

Use the bug report template. Include the client (Android or Linux), version, steps to reproduce, expected and actual
behavior, and whether you were signed in, a guest, or offline. Attach logs only after removing cookies, tokens, e-mail
addresses and local paths.

## Security

Report vulnerabilities privately through GitHub security advisories rather than public issues.

## License

Kasane is licensed under GPL-3.0-only. By submitting a contribution you agree to license it under the same terms.
Only add dependencies and assets whose licenses are compatible with GPLv3 (Apache-2.0, MIT, BSD, ISC, MPL-2.0, LGPL, OFL fonts);
update `docs/THIRD_PARTY_LICENSES.md` and keep the upstream license text in `third_party/` when required.
