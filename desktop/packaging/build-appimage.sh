#!/bin/bash
# Builds Resona-<version>-x86_64.AppImage from the jpackage app image (bundled Java).
# Usage: build-appimage.sh <app dir (…/app/resona)> <icons dir (exportIcons)> <version> <out dir>
# libmpv and yt-dlp stay system packages (mpv's yt-dlp hook needs a current yt-dlp anyway).
set -euo pipefail
APP="$1"; ICONS="$2"; VERSION="$3"; OUT="$4"
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="$(mktemp -d)"
AD="$WORK/Resona.AppDir"
mkdir -p "$AD/usr/lib" "$AD/usr/share/applications" "$AD/usr/share/icons" "$OUT"
cp -a "$APP" "$AD/usr/lib/resona"
cp -a "$ICONS/hicolor" "$AD/usr/share/icons/"
cp "$HERE/resona.desktop" "$AD/usr/share/applications/resona.desktop"
cp "$HERE/resona.desktop" "$AD/resona.desktop"
cp "$ICONS/resona.png" "$AD/resona.png"
ln -s resona.png "$AD/.DirIcon"
cat > "$AD/AppRun" <<'RUN'
#!/bin/sh
HERE="$(dirname "$(readlink -f "$0")")"
export RESONA_APPIMAGE="${APPIMAGE:-}"
exec "$HERE/usr/lib/resona/bin/resona" "$@"
RUN
chmod +x "$AD/AppRun"
TOOL="$WORK/appimagetool"
curl -fsSL -o "$TOOL" "https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage"
chmod +x "$TOOL"
ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 VERSION="$VERSION" "$TOOL" --no-appstream "$AD" "$OUT/Resona-$VERSION-x86_64.AppImage"
rm -rf "$WORK"
ls -la "$OUT/Resona-$VERSION-x86_64.AppImage"
