# AGENTS.md

Guidance for AI coding agents (Codex, Claude Code, Gemini, Devin, Cursor, and others) working on
Kasane. Humans should start with [CONTRIBUTING.md](CONTRIBUTING.md); this file adds the rules an
automated contributor must follow.

Kasane is a YouTube Music client for Android and Linux desktop, written in Kotlin Multiplatform.
It is a daily-use music player: correctness, battery and memory use matter more than feature count.

## 1. Architecture and ownership

The Gradle project lives in `android/` and includes modules from sibling directories.

| Module | Path | Responsibility |
|---|---|---|
| `:shared` | `shared/` | Platform-independent logic. `commonMain`: models, InnerTube catalog parsing, queue policy, audio analysis, Automix planning, recommendation and profile logic, lyrics, metadata, offline policy, Connect protocol core. `jvmCommonMain`: OkHttp transport, stream resolvers, Connect runtime, scrobbling, diagnostics, local library scanning. |
| `:studio` | `studio/` | Kasane Studio 2.0 design system on Compose Foundation (no Material 3): themes, colour roles, type, motion, icons, components. No dependency on `:shared`. |
| `:ui` | `shared-ui/` | Compose components shared by both clients: theme, tokens, artwork, queue, Connect screens. (Target: screens and presenters; the design system moves to `:studio` — see `docs/STUDIO_2_MIGRATION.md`.) |
| `:app` | `android/app/` | Android client: Media3 playback service, MediaSession, Room, Keystore, WebView sign-in, NSD, download manager. |
| `:desktop` | `desktop-compose/` | Linux client: Compose Desktop, mpv audio engine over IPC, Secret Service, WebKitGTK sign-in helper, MPRIS, mDNS. |
| `verifier/` | `verifier/` | JavaScript bundle (BotGuard / PoToken / player-script decipher) embedded in both clients. |

Rules of placement:

- New business logic (providers, parsers, models, policies, algorithms) goes in `shared/commonMain`
  (or `jvmCommonMain` if it needs JVM/OkHttp). Never fork a parser or model into a client module.
- Shared UI goes in `:ui`. Clients contain only platform integration: playback engine, storage,
  windowing, permissions, notifications, system media controls.
- Almost every feature exists on both clients. Before changing one, find every implementation
  (`docs/FEATURE_MATRIX.md` lists them) and state the parity result for the other client.
- A feature is complete only when it works on Android and Linux, or has a documented platform limitation.
- Playback must never depend on a recommendation provider, AI model or cloud service being reachable.
  Local tracks and cached metadata must work offline.

## 2. Kotlin Multiplatform rules

- Keep `commonMain` free of JVM/Android APIs. Use `expect/actual` or an interface (port) injected by the client.
- Prefer small interfaces at platform boundaries (`AudioEngine`, session store, discovery) over
  conditionals on platform.
- Coroutines: no `GlobalScope`, no blocking calls on the main dispatcher, no `runBlocking` in app code.
  Every long-lived job has an owner scope and is cancelled with it. Make cancellation and
  re-entrancy explicit in playback, transitions and sync code; races here are the most common defects.
- Do not swallow exceptions. Handle at an error boundary, surface a user-meaningful state, and log
  without sensitive data. `catch (_: Exception) {}` is not acceptable.
- Room migrations must be non-destructive. Never use `fallbackToDestructiveMigration`.
- Pin dependency versions. Adding a dependency requires a justification in the PR: why existing
  code is insufficient, size impact, license. Prefer versions that are at least a week old.

## 3. Performance and footprint

Kasane targets modest hardware (a 2018 tablet, a 4-core laptop) and battery use.

- No polling loops where a flow or callback exists; no work while the app is idle in the background.
- Do not decode, analyze or download eagerly. Analysis must yield to playback.
- Bound every cache (size and age). Report cache growth when you add one.
- Avoid unnecessary recomposition: stable keys in lazy lists, hoisted state, no allocation in draw/measure paths.
- Avoid redundant network requests; reuse the shared `OkHttpClient`, deduplicate in-flight requests, respect paging.
- Claims about CPU, RAM, battery or traffic need a measurement (profiler, `dumpsys`, `top`, byte counters), not an estimate.

## 4. UI and UX (Kasane Studio)

Normative documents: `docs/UX_GUIDELINES.md`, `docs/SCREEN_SPEC.md`, `docs/design-system.md`. Read them before any UI change.

- The design system is **Kasane Studio 2.0** (`docs/design-system.md`, approved 2026-12-21), built on Compose Foundation
  without Material 3. Migration is staged (`docs/STUDIO_2_MIGRATION.md`): Material 3 no longer exists in the code. Screens not yet redesigned run on
  the transitional `cord.kasane.studio.compat` layer; **new screens use the Studio components, never the compat layer**. Use tokens, shape and motion from
  the theme; do not hard-code colors, sizes or durations.
- Layouts must adapt to phone, tablet, desktop and TV (including tiling resize); each form factor has its own composition,
  a phone layout is never stretched. Touch targets are at least 48 dp; desktop panels, keyboard and TV focus follow the
  design system. Support Dark, Light and AMOLED, long and localized text, missing covers and missing lyrics.
- Design from user scenarios, not API structure. Do not show internal states, codecs, IDs, resolver names
  or diagnostics in primary UI. Everyday actions stay one tap or click away.
- Every screen has real empty, loading, offline and error states. Unsupported actions are hidden or explain why.
- Avoid generic "AI" aesthetics: decorative glows, faux glass, gradient text, emoji labels, pulsing elements.

## 5. Domain rules

### YouTube Music
- Section semantics must match the official client: Home shelves, Listen Again, History, Quick Picks, mixes and radio are
  different things. Do not relabel one as another. Starting a track from a shelf should build the queue the official client builds
  (usually a radio seeded by that track), not the shelf contents, unless the shelf is a playable collection.
- Remote account data (history, likes, playlists) is the source of truth when signed in. Local history is an offline and personalization
  aid; it must not replace or shadow account history. Treat guest, signed-in and offline as distinct modes.
- Paginate with continuation tokens; never assume a single page is the whole list.
- Automated tests must not mutate a real account (likes, playlists, history) and must not hit YouTube by default.
  Live probes are opt-in via environment variables (see `docs/DEVELOPMENT.md`).

### Offline
- Offline Only means zero network use for catalog and playback. Downloads are resumable and bounded; deleting data is always explicit.

### Kasane Connect
- The protocol is normative in `docs/connect/protocol.md` with `docs/connect/test-vectors.json`. A protocol change must keep the
  Kotlin implementation and the vectors consistent.

### Music Intelligence (analysis, mood, recommendations, Automix)
- Prove correctness of existing algorithms before adding models or dependencies. No random selection presented as intelligence.
- Analysis results must be cached with provenance; an invalid or partial result must never be cached as valid.
- User signals (skips, repeats, completions, manual mood) must measurably affect output; add a test that shows it.
- Own recommendations complement YouTube Music recommendations and never replace them.
- Automix quality is judged on recorded audio output, not on logs or UI explanations. Transitions must handle
  stream-duration mismatch, EOF, seek, cancellation and IPC latency.

## 6. Build, test and verification

From the repository root unless noted. Run one Gradle build at a time; do not leave daemons, emulators or players running.

```sh
npm ci && npm run build:verifier     # required once: verifier/dist/kasane-verifier.js
cd android
./gradlew :shared:jvmTest :desktop:test :app:testDebugUnitTest :app:assembleDebug
./gradlew :desktop:run               # run the desktop client (needs mpv)
./gradlew :desktop:run --args="--smoke"   # headless playback smoke (network + mpv)
cd .. && scripts/verify.sh           # verifier and Kotlin suites
```

Changing `shared/` or `shared-ui/` requires building and testing both clients. Changing the Connect protocol also requires
the Connect protocol and vector tests.

## 7. Evidence of working

Compiling and passing unit tests do not prove a feature works. Use these levels and state which one you reached:

- **IMPLEMENTED** - code exists and is wired in.
- **UNIT-TESTED** - automated tests cover the behavior.
- **LIVE-VERIFIED** - exercised in the running app (device, emulator or real window) against the real service.
- **OWNER-VERIFIED** - confirmed by a maintainer.

Rules:

- A render or screenshot harness does not prove a live window works.
- For audio, verify actual output (recording or loopback capture), not just player state or logs.
- Add a regression test that fails before a fix and passes after it. If a test cannot reproduce the real defect, say so.
- In every report, list what you ran, what passed, what could not be run and why, and what needs manual verification.
- Update `docs/FEATURE_MATRIX.md` when behavior changes and `docs/KNOWN_ISSUES.md` when you find a defect or limitation.
  Only mark IMPLEMENTED/verified with the check that actually passed.

## 8. Integrity

- No stubs, placeholder data, mock implementations in production paths, empty handlers or `TODO` standing in for behavior.
  If something is unsupported, hide it or return an explicit error.
- Do not hide errors, weaken or delete tests to make a build pass, or remove existing functionality to satisfy a check.
- Never invent results, measurements or test output. If you could not verify something, say that.
- Keep changes scoped: no drive-by refactors, reformatting or renames. A working component is not rewritten without a defect or requirement.

## 9. Security and privacy

- Never log, print, commit or store cookies, tokens, `visitorData`, PoTokens or signed stream URLs. Redact them in diagnostics.
- Secrets live in platform secure storage (Android Keystore, Secret Service). Never write them to plain files.
- Diagnostics and crash reporting are opt-in and must strip account data, e-mails and local paths.
- Do not add telemetry. Do not commit credentials, keystores, local paths, device addresses or personal data.
- Do not modify repository security controls (CI permissions, signing config, dependency age policies) to work around a failure.

### Account safety

Google ends sessions it considers suspicious (see `docs/incidents/google-session-revocation-2026-12.md`). Therefore:

- Never test against a real person's account. Use a throwaway account, and only the supported web client profile
  (`ClientProfile`); never send an account's cookies with ANDROID_MUSIC, IOS_MUSIC or any other mobile client profile.
- One consistent identity per session: same client name/version, `User-Agent` and context for catalog, player and watch pings.
- No retry loops on authentication errors, no bursts of automated requests, no synthetic plays or likes.
- Account probes in `desktop-compose` need explicit environment opt-in and are not for the owner's main account.

## 10. Protected user data and environment

Without explicit permission from the maintainer, do not:

- change a user's data, account, device or system settings (including network, display, audio and power settings);
- run `connected*AndroidTest`, `adb uninstall`, `pm clear`, or install builds onto a personal device (use `scripts/android-safe-install.sh`
  only when asked);
- disable a device's network connection while it is your only debug channel;
- keep scratch output in the user's home directory. Use `/tmp` or the git-ignored `build/` directory.

## 11. Documentation and commits

- Documentation is in English, written for users and developers: how it works, why a decision was made, how to verify it.
  Do not commit agent prompts, session reports, handoff notes or work logs.
- Update `README.md`, `CHANGELOG.md` and the relevant `docs/` page when behavior or commands change.
- Commits are small, logical and describe why. Use an imperative subject line (`Fix queue anchoring for radio`), with a body when the reason is not obvious.
  Do not add AI attribution or tool trailers to commits, PRs or code comments.
- Do not push, tag, publish releases, switch branches or rewrite published history unless asked.
- Never force-push.
