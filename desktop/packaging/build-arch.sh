#!/bin/bash
# Builds the Arch/CachyOS package (.pkg.tar.zst) in an archlinux container from local files,
# and writes the PKGBUILD that users can build themselves (sources = release downloads).
# Usage: build-arch.sh <version> <tar.gz> <icons tar.gz> <out dir>
set -euo pipefail
VERSION="$1"; TAR="$(readlink -f "$2")"; ICONS="$(readlink -f "$3")"; OUT="$(readlink -f "$4")"
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="$(mktemp -d)"
cp "$TAR" "$WORK/resona-desktop-$VERSION-linux-x86_64.tar.gz"
cp "$ICONS" "$WORK/resona-icons-$VERSION.tar.gz"
cp "$HERE/resona.desktop" "$WORK/resona.desktop"
sha() { sha256sum "$1" | cut -d' ' -f1; }
sed -e "s/@VERSION@/$VERSION/" \
    -e "s/@SHA_TAR@/$(sha "$WORK/resona-desktop-$VERSION-linux-x86_64.tar.gz")/" \
    -e "s/@SHA_ICONS@/$(sha "$WORK/resona-icons-$VERSION.tar.gz")/" \
    -e "s/@SHA_DESKTOP@/$(sha "$WORK/resona.desktop")/" \
    "$HERE/PKGBUILD.in" > "$WORK/PKGBUILD"
cp "$WORK/PKGBUILD" "$OUT/PKGBUILD"
chmod -R a+rwX "$WORK"
# makepkg refuses root: build as an unprivileged user; files are already in $WORK, so no download.
docker run --rm -v "$WORK:/build" archlinux:latest bash -c '
  set -e
  pacman -Sy --noconfirm --needed base-devel >/dev/null
  useradd -m builder
  chown -R builder /build
  cd /build
  su builder -c "makepkg --nodeps --noconfirm -f"
  ls -la /build/*.pkg.tar.zst
  chown -R '"$(id -u):$(id -g)"' /build
'
cp "$WORK"/*.pkg.tar.zst "$OUT/"
rm -rf "$WORK" || true
