#!/usr/bin/env bash
# Safe local verification: builds and unit tests only. Starts no app, touches no device, needs no network
# beyond dependency downloads. Usage: scripts/verify.sh [web] [kotlin] (default: both)
set -uo pipefail
cd "$(dirname "$0")/.."
parts=("$@"); [ ${#parts[@]} -eq 0 ] && parts=(web kotlin)
failed=()
run() { echo; echo "== $*"; "$@" || failed+=("$*"); }
for part in "${parts[@]}"; do
  case "$part" in
    web)
      [ -d node_modules ] || run npm ci
      run npm run build:verifier ;;
    kotlin)
      [ -f verifier/dist/kasane-verifier.js ] || run npm run build:verifier
      (cd android && ./gradlew --console=plain --continue \
        :shared:jvmTest :desktop:test :app:testDebugUnitTest :app:assembleDebug) \
        || failed+=("gradle :shared:jvmTest :desktop:test :app:testDebugUnitTest :app:assembleDebug") ;;
    *) echo "unknown part: $part (web|kotlin)"; exit 2 ;;
  esac
done
echo
if [ ${#failed[@]} -eq 0 ]; then echo "verify: all checks passed (${parts[*]})"; else
  echo "verify: FAILED:"; printf '  %s\n' "${failed[@]}"; exit 1; fi
