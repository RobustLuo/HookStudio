#!/bin/sh
set -eu
output="$1"
iconset="$output/HookStudio.iconset"
mkdir -p "$output"
rm -rf "$iconset"
mkdir -p "$iconset"
trap 'rm -rf "$iconset"' EXIT
for size in 16 32 128 256 512; do
  sips -z "$size" "$size" src/main/resources/hookstudio-icon.png --out "$iconset/icon_${size}x${size}.png" >/dev/null
  double=$((size * 2))
  sips -z "$double" "$double" src/main/resources/hookstudio-icon.png --out "$iconset/icon_${size}x${size}@2x.png" >/dev/null
done
iconutil -c icns "$iconset" -o "$output/HookStudio.icns"
