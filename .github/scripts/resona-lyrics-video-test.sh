#!/usr/bin/env bash
# Renders a real lyrics video on the emulator and keeps some of its pictures. The APKs are
# already installed by resona-onboarding-test.sh.
set -u
PKG=dev.jackderganove.resona.debug
TEST=moe.rukamori.archivetune.resona.lyricsvideo.LyricsVideoExportTest

adb shell am instrument -w -r -e class "$TEST" "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee lyrics-video-test.txt
mkdir -p lyrics-video
# The app's own folder: adb may not read it itself on every Android version.
for at in 700 3200 6000; do
  adb exec-out run-as "$PKG" cat "files/lyrics-video-test/at-$at.png" > "lyrics-video/at-$at.png"
done
grep -q "OK (1 test)" lyrics-video-test.txt || { echo "::error::Lyrics video test failed"; exit 1; }
