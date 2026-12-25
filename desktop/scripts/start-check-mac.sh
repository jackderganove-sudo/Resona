#!/bin/bash
# Start check for the Mac app (CI): installs it from the .dmg, plays a generated tone with the bundled
# libmpv, checks that libraries and tools come from the bundle, quits like ⌘Q and checks the history.
# Usage: start-check-mac.sh <dmg> <output dir>
set -u
DMG="$1"
OUT="$2"
mkdir -p "$OUT/data" "$OUT/cfg" "$OUT/app"
MNT="$(mktemp -d)"
hdiutil attach -quiet -nobrowse -readonly -mountpoint "$MNT" "$DMG" || exit 1
ditto "$MNT/Resona.app" "$OUT/app/Resona.app"
hdiutil detach -quiet "$MNT"
APP="$OUT/app/Resona.app"
TOOLS="$APP/Contents/Resources/tools"
fail() { echo "FAILED: $1"; screencapture -x "$OUT/failed.png" 2>/dev/null; tail -40 "$OUT/app.log" 2>/dev/null; [ -n "${PID:-}" ] && kill "$PID" 2>/dev/null; exit 1; }
codesign --verify --deep --strict "$APP" || fail "signature"
otool -L "$APP"/Contents/Frameworks/*.dylib "$TOOLS"/{ffmpeg,ffprobe,whisper-cli} | grep -E "/opt/homebrew|/usr/local" && fail "links to Homebrew"

for t in "yt-dlp --version" "deno --version" "ffmpeg -version" "ffprobe -version" "whisper-cli --help"; do
  # shellcheck disable=SC2086
  env -i HOME="$HOME" PATH=/usr/bin:/bin "$TOOLS"/$t > "$OUT/tool.log" 2>&1 || { cat "$OUT/tool.log"; fail "$t"; }
  echo "$t: $(head -1 "$OUT/tool.log")"
done
"$TOOLS/ffmpeg" -v error -f lavfi -i "sine=frequency=440:duration=300" "$OUT/tone.wav" || fail "ffmpeg tone"

# Only a report: YouTube often blocks the CI machines.
env -i HOME="$HOME" PATH="$TOOLS:/usr/bin:/bin" "$TOOLS/yt-dlp" -f bestaudio --print "%(title)s | %(format)s" "https://music.youtube.com/watch?v=jNQXAC9IVRw" 2>&1 | tail -3

# Environment like a start from the Finder (minimal PATH), only the data folders are redirected.
env -i HOME="$HOME" USER="$USER" TMPDIR="${TMPDIR:-/tmp}" PATH=/usr/bin:/bin:/usr/sbin:/sbin LANG=de_DE.UTF-8 \
  XDG_DATA_HOME="$OUT/data" XDG_CONFIG_HOME="$OUT/cfg" RESONA_MPV_OPTIONS="ao=null" \
  "$APP/Contents/MacOS/Resona" "$OUT/tone.wav" > "$OUT/app.log" 2>&1 &
PID=$!
for _ in $(seq 1 120); do lsof -p $PID 2>/dev/null | grep -q "libmpv.2.dylib" && break; kill -0 $PID 2>/dev/null || fail "app ended"; sleep 1; done
lsof -p $PID > "$OUT/lsof.txt" 2>/dev/null
grep -q "Resona.app/Contents/Frameworks/libmpv.2.dylib" "$OUT/lsof.txt" || fail "bundled libmpv not loaded"
grep -q "Resona.app/Contents/Frameworks/libResonaNowPlaying.dylib" "$OUT/lsof.txt" || fail "Now Playing bridge not loaded"
# mpv reads the short file completely and closes it, so the proof of playback is the history below.
# CI Macs differ a lot in speed: after libmpv is loaded it can take 20 s and more until the song runs.
sleep 90
screencapture -x "$OUT/start.png" || true
osascript -e "with timeout of 30 seconds" -e "tell application \"$APP\" to quit" -e "end timeout" || fail "quit event"
for _ in $(seq 1 20); do kill -0 $PID 2>/dev/null || break; sleep 1; done
kill -0 $PID 2>/dev/null && fail "app did not quit"
events=$(sqlite3 "$OUT/data/resona/resona.db" "select count(*) from event where play_time >= 30000")
sqlite3 "$OUT/data/resona/resona.db" "select 'history: played ms', play_time from event" "select 'skipped: played ms', play_time from listen_skip"
[ "$events" = "1" ] || fail "expected 1 history event, got $events"
grep -iE "exception|unavailable" "$OUT/app.log" && fail "errors in the log"
echo "start check ok: bundled libmpv and tools, media keys bridge, quit, history"
