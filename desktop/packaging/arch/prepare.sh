#!/usr/bin/env bash
# Puts everything the PKGBUILD needs into desktop/build/arch: the app folder as a tarball, desktop entry,
# MIME type and icons, and sets pkgver from gradle.properties. Run after ./gradlew :desktop:createDistributable.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
VERSION=$(grep '^raceride.version=' "$ROOT/gradle.properties" | cut -d= -f2)
APP=$(dirname "$(dirname "$(find "$ROOT/desktop/build/compose/binaries" -type f -path '*/bin/RaceRide' | head -n1)")")
[ -d "$APP" ] || { echo "Build the app folder first: ./gradlew :desktop:createDistributable" >&2; exit 1; }
OUT="$ROOT/desktop/build/arch"; rm -rf "$OUT"; mkdir -p "$OUT"
tar -C "$(dirname "$APP")" -czf "$OUT/raceride-$VERSION-linux-x64.tar.gz" "$(basename "$APP")"
cp "$ROOT/desktop/packaging/linux/raceride.desktop" "$ROOT/desktop/packaging/linux/raceride-rrdf.xml" \
   "$ROOT/desktop/packaging/icons/raceride.png" "$ROOT/desktop/packaging/icons/rrdf-file.png" "$OUT/"
sed "s/^pkgver=.*/pkgver=$VERSION/" "$ROOT/desktop/packaging/arch/PKGBUILD" > "$OUT/PKGBUILD"
if command -v updpkgsums >/dev/null; then (cd "$OUT" && updpkgsums); fi
echo "$OUT"
