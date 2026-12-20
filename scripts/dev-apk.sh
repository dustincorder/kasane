#!/usr/bin/env bash
# Install only on the dedicated KasaneDev emulator.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
sdk=${ANDROID_HOME:?Set ANDROID_HOME}
export PATH="$sdk/platform-tools:$sdk/build-tools/37.0.0:$PATH"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
pkg=cord.kasane.music.dev
die() { echo "$*" >&2; exit 1; }

serial=
for device in $(adb devices | awk '/^emulator-[0-9]+[[:space:]]+device$/ {print $1}'); do
    if [[ $(adb -s "$device" emu avd name | head -1 | tr -d '\r') == KasaneDev ]]; then
        [[ -z $serial ]] || die 'Multiple KasaneDev instances'
        serial=$device
    fi
done
[[ -n $serial ]] || die 'Start KasaneDev first'
target=(adb -s "$serial")
[[ $("${target[@]}" shell getprop sys.boot_completed) == 1 ]] || die 'Wait for boot'

case ${1:-} in
    --local) apk=android/app/build/outputs/apk/debug/app-debug.apk ;;
    '')
        run=$(gh run list --branch dev --event push --status success --limit 50 \
            --json databaseId,workflowName --jq '[.[] | select(.workflowName=="Dev Debug APK")][0].databaseId // empty')
        [[ -n $run ]] || die 'No successful Dev Debug APK run'
        echo "Downloading dev run $run"
        gh run download "$run" -n kasane-dev -D "$tmp"
        apk=$tmp/app-debug.apk ;;
    *) die 'Usage: scripts/dev-apk.sh [--local]' ;;
esac
apksigner verify "$apk"
aapt dump badging "$apk" >"$tmp/badging"
grep -qF "package: name='$pkg'" "$tmp/badging" || die 'Wrong application ID'
grep -qx application-debuggable "$tmp/badging" || die 'Expected a debug build'

dir=${XDG_DATA_HOME:-$HOME/.local/share}/kasane-dev
mkdir -p "$dir"
exec 9>"$dir/sign.lock"
flock 9
key=$dir/dev.p12
if [[ ! -e $key ]]; then
    openssl rand -hex 32 | secret-tool store --label='Kasane Dev APK' application kasane-dev purpose signing
    secret-tool lookup application kasane-dev purpose signing |
        keytool -genkeypair -storetype PKCS12 -keystore "$key" -alias dev \
            -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Kasane Dev' -storepass:file /dev/stdin
fi
secret-tool lookup application kasane-dev purpose signing |
    apksigner sign --ks "$key" --ks-key-alias dev --ks-pass stdin --out "$tmp/dev.apk" "$apk"
apksigner verify --print-certs "$tmp/dev.apk"
[[ $("${target[@]}" emu avd name | head -1 | tr -d '\r') == KasaneDev ]] || die 'Target changed'
"${target[@]}" install -r "$tmp/dev.apk"
agent-device open "$pkg" --platform android --serial "$serial" --session kasane-dev --no-test-ime
