#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBXRAY_DIR="${LIBXRAY_DIR:-$ROOT_DIR/.libxray}"
LIBXRAY_BUILD_REPO="${LIBXRAY_BUILD_REPO:-https://github.com/XTLS/libXray.git}"
ANDROID_API="${LIBXRAY_ANDROID_API:-26}"
OUTPUT_AAR="$ROOT_DIR/app/libs/libXray.aar"
GEO_ASSETS_DIR="$ROOT_DIR/app/src/main/assets/geo"

command -v git >/dev/null 2>&1 || { echo "git is required" >&2; exit 1; }
command -v python3 >/dev/null 2>&1 || { echo "python3 is required" >&2; exit 1; }

if [ ! -d "$LIBXRAY_DIR/.git" ]; then
    git clone --depth 1 "$LIBXRAY_BUILD_REPO" "$LIBXRAY_DIR"
else
    git -C "$LIBXRAY_DIR" fetch --depth 1 origin
    git -C "$LIBXRAY_DIR" reset --hard FETCH_HEAD
fi

git -C "$LIBXRAY_DIR" submodule update --init --recursive

mkdir -p "$ROOT_DIR/app/libs"
mkdir -p "$GEO_ASSETS_DIR"
rm -f "$OUTPUT_AAR"

(
    cd "$LIBXRAY_DIR"
    LIBXRAY_ANDROID_API="$ANDROID_API" python3 build/main.py android
)

AAR_PATH="$(find "$LIBXRAY_DIR" -type f -name '*.aar' -printf '%T@ %p\n' | sort -nr | head -n 1 | cut -d' ' -f2-)"
if [ -z "$AAR_PATH" ] || [ ! -f "$AAR_PATH" ]; then
    echo "libXray build did not produce an .aar artifact" >&2
    exit 1
fi

cp -f "$AAR_PATH" "$OUTPUT_AAR"
echo "copied $AAR_PATH -> $OUTPUT_AAR"

for GEO_FILE in geoip.dat geosite.dat; do
    SOURCE="$LIBXRAY_DIR/dat/$GEO_FILE"
    if [ ! -s "$SOURCE" ]; then
        echo "libXray build is missing geo data: $SOURCE" >&2
        exit 1
    fi
    cp -f "$SOURCE" "$GEO_ASSETS_DIR/$GEO_FILE"
    echo "copied $SOURCE -> $GEO_ASSETS_DIR/$GEO_FILE"
done
