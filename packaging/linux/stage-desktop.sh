#!/usr/bin/env bash
# Stage a Kasane desktop release tarball layout from a jpackage AppDir.
#
# Usage:
#   packaging/linux/stage-desktop.sh \
#       --appdir desktop-compose/build/compose/binaries/main/app/kasane-compose \
#       --package kasane-compose \
#       --version 0.2.1-alpha \
#       --out build/release-stage
#
# Produces <out>/kasane-desktop-<version>/ containing:
#   <package>/       the AppDir (renamed to the package name)
#   <package>-run    portable launcher ("kasane" for stable, "kasane-nightly-run" for nightly)
#   install.sh       user-scope installer (no sudo, XDG-safe, idempotent)
set -euo pipefail

APPDIR=""
PACKAGE="kasane-compose"
VERSION="dev"
OUT="build/release-stage"

while [ $# -gt 0 ]; do
    case "$1" in
        --appdir)  APPDIR="$2";  shift 2 ;;
        --package) PACKAGE="$2"; shift 2 ;;
        --version) VERSION="$2"; shift 2 ;;
        --out)     OUT="$2";     shift 2 ;;
        *) echo "stage-desktop.sh: unknown argument $1" >&2; exit 2 ;;
    esac
done

[ -n "$APPDIR" ] || { echo "stage-desktop.sh: --appdir is required" >&2; exit 2; }
[ -d "$APPDIR" ] || { echo "stage-desktop.sh: appdir '$APPDIR' does not exist" >&2; exit 1; }
[ -x "$APPDIR/bin/$PACKAGE-java" ] || {
    echo "stage-desktop.sh: expected $APPDIR/bin/$PACKAGE-java" >&2; exit 1
}

# Launcher / desktop-entry naming: stable keeps the short "kasane" names,
# nightly gets fully separated names so both can coexist. Desktop-file IDs must
# match BuildInfo's MPRIS DesktopEntry (`cord.kasane.desktop` / `.nightly`).
if [ "$PACKAGE" = "kasane-compose" ]; then
    RUN_NAME="kasane"
    APP_NAME="Kasane"
    DESKTOP_FILE="cord.kasane.desktop.desktop"
    WMCLASS="kasane-compose"
    LEGACY_NAME="kasane"
else
    # Can't be "$PACKAGE": the staged AppDir already takes that directory name.
    RUN_NAME="$PACKAGE-run"
    APP_NAME="Kasane Nightly"
    DESKTOP_FILE="cord.kasane.desktop.nightly.desktop"
    WMCLASS="$PACKAGE"
    LEGACY_NAME="$PACKAGE"
fi

STAGE="$OUT/kasane-desktop-$VERSION"
rm -rf "$STAGE"
mkdir -p "$STAGE"
cp -a "$APPDIR" "$STAGE/$PACKAGE"
# GPL-3.0 text and third-party notices travel with every binary distribution.
cp LICENSE "$STAGE/LICENSE"
cp -a third_party "$STAGE/third_party"
cp docs/THIRD_PARTY_LICENSES.md "$STAGE/THIRD_PARTY_LICENSES.md"

cat > "$STAGE/$RUN_NAME" <<EOF
#!/bin/sh
# Kasane desktop launcher (portable run from the unpacked directory)
SELF="\$0"
if command -v readlink >/dev/null 2>&1; then
    SELF="\$(readlink -f -- "\$0" 2>/dev/null || printf '%s' "\$0")"
fi
HERE="\$(CDPATH= cd -- "\$(dirname -- "\$SELF")" && pwd)"
exec "\$HERE/$PACKAGE/bin/$PACKAGE-java" "\$@"
EOF
chmod +x "$STAGE/$RUN_NAME"

cat > "$STAGE/install.sh" <<'INSTALL'
#!/bin/sh
# Kasane desktop installer - idempotent, no sudo, user-scope only.
# Installs the app into ~/.local/opt/, registers a desktop entry and an icon.
# Never touches user data under XDG dirs.
set -eu

PACKAGE="KASANE_PACKAGE_PLACEHOLDER"
APP_NAME="KASANE_APPNAME_PLACEHOLDER"
DESKTOP_FILE="KASANE_DESKTOP_PLACEHOLDER"
WMCLASS="KASANE_WMCLASS_PLACEHOLDER"
LEGACY_NAME="KASANE_LEGACY_PLACEHOLDER"

HERE="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
SRC="$HERE/$PACKAGE"
DEST="${XDG_OPT_HOME:-$HOME/.local/opt}/$PACKAGE"
APPS="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
ICONS="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor/256x256/apps"

if [ ! -x "$SRC/bin/$PACKAGE-java" ]; then
    echo "install.sh: app directory '$SRC' is missing bin/$PACKAGE-java" >&2
    exit 1
fi

mkdir -p "$(dirname "$DEST")"
if command -v rsync >/dev/null 2>&1; then
    mkdir -p "$DEST"
    rsync -a --delete "$SRC/" "$DEST/"
else
    TMP="$(dirname "$DEST")/.$PACKAGE.new.$$"
    rm -rf "$TMP"
    cp -a "$SRC" "$TMP"
    if [ -d "$DEST" ]; then mv "$DEST" "$TMP.old.$$"; mv "$TMP" "$DEST"; rm -rf "$TMP.old.$$"; else mv "$TMP" "$DEST"; fi
fi
chmod +x "$DEST/bin/$PACKAGE-java" "$DEST/bin/$PACKAGE" 2>/dev/null || true

mkdir -p "$APPS"
cat > "$APPS/$DESKTOP_FILE" <<DESKTOP
[Desktop Entry]
Type=Application
Name=$APP_NAME
Comment=YouTube Music client
Exec=$DEST/bin/$PACKAGE-java %U
Icon=$PACKAGE
Terminal=false
Categories=AudioVideo;Audio;Player;
StartupNotify=true
StartupWMClass=$WMCLASS
MimeType=x-scheme-handler/kasane;
DESKTOP

mkdir -p "$ICONS"
cp -f "$SRC/lib/$PACKAGE.png" "$ICONS/$PACKAGE.png"

# Earlier versions of the one-line installer (scripts/install.sh) kept a second copy under
# <prefix>/share/<name> with its own <name>.desktop, so the menu listed the app twice and that copy
# never received updates. Remove it now that this install exists; its command is kept and
# repointed here. A copy that is still running is left until the next install.
LEGACY_PREFIX="${KASANE_PREFIX:-$HOME/.local}"
LEGACY_DIR="$LEGACY_PREFIX/share/$LEGACY_NAME"
if [ -x "$LEGACY_DIR/$PACKAGE/bin/$PACKAGE-java" ]; then
    if command -v pgrep >/dev/null 2>&1 && pgrep -f "$LEGACY_DIR/" >/dev/null 2>&1; then
        echo "An older copy in $LEGACY_DIR is running; it will be removed on the next install."
    else
        rm -rf "$LEGACY_DIR"
        echo "Removed the older copy in $LEGACY_DIR"
    fi
fi
if [ -f "$APPS/$LEGACY_NAME.desktop" ] && grep -qF "$LEGACY_PREFIX/bin/$LEGACY_NAME" "$APPS/$LEGACY_NAME.desktop"; then
    rm -f "$APPS/$LEGACY_NAME.desktop"
fi
LEGACY_BIN="$LEGACY_PREFIX/bin/$LEGACY_NAME"
if [ -f "$LEGACY_BIN" ] && grep -qF "$LEGACY_DIR/" "$LEGACY_BIN"; then
    printf '#!/bin/sh\nexec "%s" "$@"\n' "$DEST/bin/$PACKAGE-java" > "$LEGACY_BIN"
    chmod +x "$LEGACY_BIN"
fi

if command -v update-desktop-database >/dev/null 2>&1; then
    update-desktop-database "$APPS" >/dev/null 2>&1 || true
fi
if command -v kbuildsycoca6 >/dev/null 2>&1; then kbuildsycoca6 >/dev/null 2>&1 || true; fi
if command -v kbuildsycoca5 >/dev/null 2>&1; then kbuildsycoca5 >/dev/null 2>&1 || true; fi

echo "$APP_NAME installed to $DEST"
echo "Desktop entry: $APPS/$DESKTOP_FILE"
INSTALL

sed -i \
    -e "s|KASANE_PACKAGE_PLACEHOLDER|$PACKAGE|g" \
    -e "s|KASANE_APPNAME_PLACEHOLDER|$APP_NAME|g" \
    -e "s|KASANE_DESKTOP_PLACEHOLDER|$DESKTOP_FILE|g" \
    -e "s|KASANE_WMCLASS_PLACEHOLDER|$WMCLASS|g" \
    -e "s|KASANE_LEGACY_PLACEHOLDER|$LEGACY_NAME|g" \
    "$STAGE/install.sh"
chmod +x "$STAGE/install.sh"

echo "$STAGE"
