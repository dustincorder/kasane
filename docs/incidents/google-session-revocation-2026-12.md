# Incident: Google ended the account session after automated testing (2026-12-08/09)

## What happened
The owner's Google session was terminated ("suspicious activity"), including in the browser. Kasane's stored sessions on
the desktop nightly (Secret Service) and the Android tablet were both found expired the next day.

## Evidence (what the logs and code show)
- Desktop log `SessionStore` lines: sessions restored fine every time until 2026-12-08 22:59Z; absent at the next start
  (2026-12-09 12:41Z). The tablet reported "session expired" the same day.
- Between 21:50 and 22:59Z on 2026-12-08, about 25 desktop runs sent signed-in requests (read probes, history pings) from an
  automated agent, in bursts of 6 runs in 3 minutes.
- Some of those requests used the account's web cookies with `ANDROID_MUSIC` and `IOS_MUSIC` client profiles (HTTP 400
  each) — an unsupported mix of mobile client profiles with a web-browser session.
- Four songs were pushed into the account history through synthetic plays (a 40 s play and direct ping calls).
- Before the fix the clients disagreed about their identity within one session: `clientVersion` `1.20240101.01.00`
  (catalog), `1.20250310.01.00` (verified player), `1.20260707.12.00` (Android authenticated player); `User-Agent` bare
  `Mozilla/5.0` for catalog calls, none for the verified player call, a Chrome string for watch pings, the WebView string
  for BotGuard; `gl=US` hard-coded for an account whose device region is different; no platform/OS fields in the context.

## Probable cause
Not provable from logs (Google does not say), but the likeliest trigger is the burst of automated, signed-in traffic with
mixed client profiles and an inconsistent client identity on the main account, on top of already inconsistent identity
signals in the shipped clients. The Android tablet being expired too suggests an account-level flag rather than one
rejected cookie. Lesson: experiments with unsupported profiles or high request rates must never use a real account.

## Changes made
- One identity per session (`ClientProfile`): `WEB_REMIX` with the version music.youtube.com itself reports, the device's
  real platform/OS/time zone/region, the same `User-Agent` for catalog, player and watch pings. No hardware identifiers.
- Mobile client profiles are never combined with account cookies; the probe that did so is removed.
- After a 401, a `loggedOut` response, or a feed served with `logged_in=0`, the credentials are refused locally until the
  user signs in again: no retries, no repeated requests (`InnerTubeClient`, `ClientIdentityTest`).
- Account probes refuse to run without `KASANE_ALLOW_ACCOUNT_PROBE=1` (and `KASANE_ALLOW_ACCOUNT_MUTATION=1` for the ones
  that add history) and are documented as throwaway-account tools.
- Rule added to `AGENTS.md`.

## Open
- The desktop `User-Agent` is a fixed Chrome-style string while the login happened in WebKitGTK; both are desktop Linux.
- Watch pings and history entries were never exercised against a throwaway account; do that before relying on them daily.
