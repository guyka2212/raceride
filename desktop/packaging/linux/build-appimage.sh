#!/usr/bin/env bash
# Wraps the jpackage app folder (./gradlew :desktop:createDistributable on Linux) into a single .AppImage.
#   desktop/packaging/linux/build-appimage.sh <app folder containing bin/RaceRide> <version> <output dir>
# Needs appimagetool on PATH, or downloads it. Runs without FUSE (extract-and-run), so it works in CI containers.
set -euo pipefail
APP_SRC=$(cd "$1" && pwd); VERSION=$2; OUT=$(mkdir -p "$3" && cd "$3" && pwd)
HERE=$(cd "$(dirname "$0")" && pwd); ICONS="$HERE/../icons"
[ -x "$APP_SRC/bin/RaceRide" ] || { echo "no bin/RaceRide in $APP_SRC" >&2; exit 1; }

WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
APPDIR="$WORK/RaceRide.AppDir"
mkdir -p "$APPDIR/usr/lib" "$APPDIR/usr/share/applications" "$APPDIR/usr/share/mime/packages" \
         "$APPDIR/usr/share/icons/hicolor/512x512/apps" "$APPDIR/usr/share/icons/hicolor/512x512/mimetypes"
cp -a "$APP_SRC" "$APPDIR/usr/lib/raceride"
cp "$HERE/raceride.desktop" "$APPDIR/raceride.desktop"
cp "$HERE/raceride.desktop" "$APPDIR/usr/share/applications/"
cp "$HERE/raceride-rrdf.xml" "$APPDIR/usr/share/mime/packages/"
cp "$ICONS/raceride.png" "$APPDIR/raceride.png"
cp "$ICONS/raceride.png" "$APPDIR/usr/share/icons/hicolor/512x512/apps/raceride.png"
cp "$ICONS/rrdf-file.png" "$APPDIR/usr/share/icons/hicolor/512x512/mimetypes/application-x-raceride-rrdf.png"
cat > "$APPDIR/AppRun" <<'RUN'
#!/bin/sh
HERE=$(dirname "$(readlink -f "$0")")
exec "$HERE/usr/lib/raceride/bin/RaceRide" "$@"
RUN
chmod +x "$APPDIR/AppRun"

TOOL=$(command -v appimagetool || true)
if [ -z "$TOOL" ]; then
  TOOL="$WORK/appimagetool"
  curl -fsSL -o "$TOOL" "https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage"
  chmod +x "$TOOL"
fi
export APPIMAGE_EXTRACT_AND_RUN=1 ARCH=x86_64
"$TOOL" --no-appstream "$APPDIR" "$OUT/RaceRide-$VERSION-x86_64.AppImage"
echo "$OUT/RaceRide-$VERSION-x86_64.AppImage"
