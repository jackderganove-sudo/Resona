#!/bin/bash
# Round 19 start check for the desktop build (CI, run inside dbus-run-session with $DISPLAY set):
# starts the packaged app with a generated test tone, checks via MPRIS that it plays, pauses it,
# starts a second instance (must hand over and exit), quits over MPRIS and checks the history.
# Usage: start-check.sh <path to bin/resona> <output dir>
set -u
BIN="$1"
OUT="$2"
mkdir -p "$OUT/data" "$OUT/cfg"
export XDG_DATA_HOME="$OUT/data" XDG_CONFIG_HOME="$OUT/cfg" RESONA_MPV_OPTIONS="ao=null"
python3 - "$OUT/tone.wav" <<'PY'
import math, struct, sys, wave
w = wave.open(sys.argv[1], "wb"); w.setnchannels(1); w.setsampwidth(2); w.setframerate(22050)
w.writeframes(b"".join(struct.pack("<h", int(3000 * math.sin(2 * math.pi * 440 * i / 22050))) for i in range(22050 * 60)))
w.close()
PY
"$BIN" "$OUT/tone.wav" > "$OUT/app.log" 2>&1 &
APP=$!
G="gdbus call --session --dest org.mpris.MediaPlayer2.resona --object-path /org/mpris/MediaPlayer2"
prop() { $G --method org.freedesktop.DBus.Properties.Get org.mpris.MediaPlayer2.Player "$1" 2>/dev/null; }
fail() { echo "FAILED: $1"; grep -v "ALSA\|Jack\|jack\|pw.conf" "$OUT/app.log" | tail -30; kill $APP 2>/dev/null; exit 1; }
for i in $(seq 1 60); do [ "$(prop PlaybackStatus)" = "(<'Playing'>,)" ] && break; sleep 1; done
[ "$(prop PlaybackStatus)" = "(<'Playing'>,)" ] || fail "not playing over MPRIS: $(prop PlaybackStatus)"
prop Metadata | grep -q "xesam:title': <'tone'>" || fail "metadata: $(prop Metadata)"
sleep 34
import -window root "$OUT/start.png" || true
$G --method org.mpris.MediaPlayer2.Player.PlayPause > /dev/null
sleep 1
[ "$(prop PlaybackStatus)" = "(<'Paused'>,)" ] || fail "PlayPause did not pause"
timeout 30 "$BIN" > "$OUT/second.log" 2>&1 || fail "second instance did not exit"
$G --method org.mpris.MediaPlayer2.Quit > /dev/null
for i in $(seq 1 15); do kill -0 $APP 2>/dev/null || break; sleep 1; done
kill -0 $APP 2>/dev/null && fail "app did not quit"
events=$(python3 -c "import sqlite3,sys; print(sqlite3.connect(sys.argv[1]).execute('select count(*) from event where play_time >= 30000').fetchone()[0])" "$OUT/data/resona/resona.db")
[ "$events" = "1" ] || fail "expected 1 history event, got $events"
echo "start check ok: plays, MPRIS, single instance, quit, history"
