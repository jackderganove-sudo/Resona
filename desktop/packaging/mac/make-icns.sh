#!/bin/bash
# Resona.icns from the exported PNG. Usage: make-icns.sh <resona.png> <out.icns>
set -euo pipefail
SET="$(mktemp -d)/Resona.iconset"
mkdir -p "$SET"
for s in 16 32 128 256; do
  sips -z $s $s "$1" --out "$SET/icon_${s}x$s.png" > /dev/null
  sips -z $((s * 2)) $((s * 2)) "$1" --out "$SET/icon_${s}x$s@2x.png" > /dev/null
done
cp "$1" "$SET/icon_512x512.png"
iconutil -c icns -o "$2" "$SET"
