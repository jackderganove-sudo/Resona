#!/bin/bash
# Finishes the app built by :desktop:createReleaseDistributable: adds libmpv and the tools, writes the
# real version, signs ad hoc (there is no Apple developer account, see docs/desktop.md) and packs a .dmg.
# Usage: build-dmg.sh <Resona.app> <deps dir from fetch-deps.sh> <version> <out.dmg>
set -euo pipefail
APP="$1"
DEPS="$2"
VERSION="$3"
DMG="$4"
C="$APP/Contents"

mkdir -p "$C/Frameworks" "$C/Resources/tools"
ditto "$DEPS/Frameworks" "$C/Frameworks"
ditto "$DEPS/tools" "$C/Resources/tools"
for key in CFBundleShortVersionString CFBundleVersion; do
  /usr/libexec/PlistBuddy -c "Set :$key $VERSION" "$C/Info.plist"
done

# From the inside out: every Mach-O file on its own, then the bundle. The files are signed in a
# temporary place: codesign takes a file inside a .framework (yt-dlp brings Python.framework) for the
# whole framework and refuses.
SIGN="$(mktemp -d)"
find "$C/Frameworks" "$C/Resources/tools" -type f -print0 | while IFS= read -r -d '' f; do
  file -b "$f" | grep -q "Mach-O" || continue
  cp -p "$f" "$SIGN/file"
  codesign --force --sign - --identifier "$(basename "$f")" "$SIGN/file" 2> "$SIGN/log" || { echo "cannot sign $f"; cat "$SIGN/log"; exit 1; }
  cat "$SIGN/file" > "$f"
done
rm -rf "$SIGN"
codesign --force --sign - "$C/runtime"
codesign --force --sign - "$APP"
codesign --verify --deep --strict "$APP"

STAGE="$(mktemp -d)"
ditto "$APP" "$STAGE/Resona.app"
ln -s /Applications "$STAGE/Applications"
# hdiutil on the CI machines sometimes reports "Resource busy": try again.
for i in 1 2 3 4 5; do
  hdiutil create -quiet -ov -volname Resona -srcfolder "$STAGE" -format ULMO "$DMG" && break
  [ "$i" = 5 ] && exit 1
  sleep 5
done
rm -rf "$STAGE"
ls -la "$DMG"
