#!/bin/sh
set -eu

REPO="${KASANE_REPO:-dustincorder/kasane}"
CHANNEL="stable"
STABLE_ONLY=0
UNINSTALL=0
PREFIX="${KASANE_PREFIX:-$HOME/.local}"

usage() {
    cat <<'EOF'
Kasane Linux installer

Usage:
  curl -fsSL https://raw.githubusercontent.com/dustincorder/kasane/main/scripts/install.sh | sh
  curl -fsSL https://raw.githubusercontent.com/dustincorder/kasane/main/scripts/install.sh | sh -s -- --nightly

Options:
  --nightly       Install the latest Nightly pre-release (parallel install)
  --stable        Install the latest Stable release (default, falls back to nightly if none published)
  --stable-only   Require a Stable release without falling back to Nightly
  --dir <prefix>  Install prefix (default: ~/.local)
  --uninstall     Remove Kasane (or Kasane Nightly with --nightly)
  -h, --help      Show this help
EOF
}

while [ $# -gt 0 ]; do
    case "$1" in
        --nightly) CHANNEL="nightly" ;;
        --stable) CHANNEL="stable" ;;
        --stable-only) CHANNEL="stable"; STABLE_ONLY=1 ;;
        --dir)
            shift
            [ $# -gt 0 ] || { echo "Missing argument for --dir" >&2; exit 1; }
            PREFIX="$1"
            ;;
        --uninstall) UNINSTALL=1 ;;
        -h|--help) usage; exit 0 ;;
        *) echo "Unknown option: $1" >&2; usage >&2; exit 1 ;;
    esac
    shift
done

OS=$(uname -s)
ARCH=$(uname -m)
if [ "$OS" != "Linux" ]; then
    echo "This installer supports Linux only (detected: $OS)." >&2
    echo "On Windows, run: irm https://raw.githubusercontent.com/$REPO/main/scripts/install.ps1 | iex" >&2
    exit 1
fi
case "$ARCH" in
    x86_64|amd64) ;;
    *) echo "Unsupported architecture: $ARCH (only x86_64 is published)." >&2; exit 1 ;;
esac

# Same names as the release archive's own install.sh (packaging/linux/stage-desktop.sh), which
# this script runs: one install location and one desktop entry per channel, shared with in-app updates.
if [ "$CHANNEL" = "nightly" ]; then
    PACKAGE="kasane-nightly"
    DESKTOP_FILE="cord.kasane.desktop.nightly.desktop"
else
    PACKAGE="kasane-compose"
    DESKTOP_FILE="cord.kasane.desktop.desktop"
fi

bin_name() { if [ "$1" = "kasane-compose" ]; then echo "kasane"; else echo "$1"; fi; }

OPT_HOME="${XDG_OPT_HOME:-$PREFIX/opt}"
BIN_DIR="$PREFIX/bin"
APPS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
ICONS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor/256x256/apps"

if [ "$UNINSTALL" -eq 1 ]; then
    BIN_NAME=$(bin_name "$PACKAGE")
    rm -rf "${OPT_HOME:?}/${PACKAGE:?}"
    rm -f "$APPS_DIR/$DESKTOP_FILE" "$ICONS_DIR/$PACKAGE.png" "$BIN_DIR/$BIN_NAME"
    # Layout of earlier versions of this script: ~/.local/share/<name> plus <name>.desktop.
    if [ -x "$PREFIX/share/$BIN_NAME/$PACKAGE/bin/$PACKAGE-java" ]; then rm -rf "$PREFIX/share/$BIN_NAME"; fi
    rm -f "$APPS_DIR/$BIN_NAME.desktop"
    echo "Removed $PACKAGE from $PREFIX."
    exit 0
fi

need_cmd() {
    command -v "$1" >/dev/null 2>&1 || { echo "Required command not found: $1" >&2; exit 1; }
}

need_cmd curl
need_cmd tar
need_cmd awk
need_cmd sed

TMP_DIR=$(mktemp -d "${TMPDIR:-/tmp}/kasane-install.XXXXXX")
trap 'rm -rf "$TMP_DIR"' EXIT INT TERM

fetch_json() {
    curl -fsSL \
        -H "Accept: application/vnd.github+json" \
        -H "User-Agent: kasane-installer" \
        "$1"
}

extract_urls() {
    # Print browser_download_url values one per line from GitHub release JSON.
    tr ',' '\n' | sed -n 's/.*"browser_download_url"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p'
}

RELEASE_JSON=""
if [ "$CHANNEL" = "stable" ]; then
    RELEASE_JSON=$(fetch_json "https://api.github.com/repos/$REPO/releases/latest" 2>/dev/null || true)
    if [ -z "$RELEASE_JSON" ]; then
        if [ "$STABLE_ONLY" -eq 1 ]; then
            echo "No stable release found for $REPO." >&2
            exit 1
        fi
        echo "No stable release published yet; falling back to latest Nightly pre-release..."
        CHANNEL="nightly"
    fi
fi

if [ "$CHANNEL" = "nightly" ] && [ -z "$RELEASE_JSON" ]; then
    RELEASES_ALL=$(fetch_json "https://api.github.com/repos/$REPO/releases?per_page=30")
    # Extract the first release object that contains a Linux x86_64 tar.gz asset.
    RELEASE_JSON="$RELEASES_ALL"
fi

if [ "$CHANNEL" = "nightly" ]; then
    ASSET_URL=$(printf '%s' "$RELEASE_JSON" | extract_urls | grep -E 'kasane-.*linux-x86_64.*\.tar\.gz$' | head -n 1 || true)
else
    ASSET_URL=$(printf '%s' "$RELEASE_JSON" | extract_urls | grep -E 'kasane-desktop-linux-x86_64.*\.tar\.gz$' | head -n 1 || true)
    [ -n "$ASSET_URL" ] || ASSET_URL=$(printf '%s' "$RELEASE_JSON" | extract_urls | grep -E 'kasane-.*linux-x86_64.*\.tar\.gz$' | head -n 1 || true)
fi

[ -n "$ASSET_URL" ] || { echo "Could not find a Linux x86_64 archive in $REPO ($CHANNEL)." >&2; exit 1; }

RELEASE_BASE="${ASSET_URL%/*}"
ASSET_NAME="${ASSET_URL##*/}"
SUMS_URL="$RELEASE_BASE/SHA256SUMS"

echo "Downloading $ASSET_NAME..."
curl -fL --progress-bar -o "$TMP_DIR/$ASSET_NAME" "$ASSET_URL"

if curl -fsSL -o "$TMP_DIR/SHA256SUMS" "$SUMS_URL" 2>/dev/null; then
    EXPECTED=$(awk -v f="$ASSET_NAME" '$2 == f || $2 == ("*" f) { print $1; exit }' "$TMP_DIR/SHA256SUMS")
    if [ -n "$EXPECTED" ]; then
        if command -v sha256sum >/dev/null 2>&1; then
            ACTUAL=$(sha256sum "$TMP_DIR/$ASSET_NAME" | awk '{print $1}')
        elif command -v shasum >/dev/null 2>&1; then
            ACTUAL=$(shasum -a 256 "$TMP_DIR/$ASSET_NAME" | awk '{print $1}')
        else
            ACTUAL="$EXPECTED"
        fi
        if [ "$EXPECTED" != "$ACTUAL" ]; then
            echo "SHA-256 verification failed for $ASSET_NAME!" >&2
            echo "  expected: $EXPECTED" >&2
            echo "  actual:   $ACTUAL" >&2
            exit 1
        fi
        echo "SHA-256 verified."
    fi
fi

STAGE_DIR="$TMP_DIR/extract"
mkdir -p "$STAGE_DIR"
tar -xzf "$TMP_DIR/$ASSET_NAME" -C "$STAGE_DIR"

TOP_DIR=$(find "$STAGE_DIR" -mindepth 1 -maxdepth 1 -type d | head -n 1 || true)
[ -n "$TOP_DIR" ] && [ -f "$TOP_DIR/install.sh" ] || {
    echo "The archive $ASSET_NAME has no install.sh; install it manually from the release page." >&2
    exit 1
}
LAUNCHER=$(find "$TOP_DIR" -mindepth 3 -maxdepth 3 -type f -path '*/bin/*-java' | head -n 1 || true)
[ -n "$LAUNCHER" ] || { echo "Could not locate the launcher inside $ASSET_NAME." >&2; exit 1; }
PACKAGE=$(basename "$(dirname "$(dirname "$LAUNCHER")")")
BIN_NAME=$(bin_name "$PACKAGE")

XDG_OPT_HOME="$OPT_HOME" KASANE_PREFIX="$PREFIX" sh "$TOP_DIR/install.sh"

mkdir -p "$BIN_DIR"
rm -f "$BIN_DIR/$BIN_NAME"
printf '#!/bin/sh\nexec "%s" "$@"\n' "$OPT_HOME/$PACKAGE/bin/$PACKAGE-java" > "$BIN_DIR/$BIN_NAME"
chmod +x "$BIN_DIR/$BIN_NAME"

echo "Launcher: $BIN_DIR/$BIN_NAME"
case ":$PATH:" in
    *":$BIN_DIR:"*) ;;
    *) echo "Add $BIN_DIR to your PATH to run '$BIN_NAME' directly." ;;
esac

if ! command -v mpv >/dev/null 2>&1; then
    echo "Note: 'mpv' was not found on PATH. Install mpv via your distro package manager for audio playback."
fi
