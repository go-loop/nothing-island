#!/usr/bin/env bash
# Renders every island card to PNG by running the REAL drawing code (IslandPillView.onDraw) on the
# JVM through a Java2D stand-in for android.graphics (qa/preview/shim). No Android SDK needed.
#   qa/run_preview.sh [outDir]        render all cards (default docs/preview)
#   JAVA_TOOL_OPTIONS=-Dpreview.style=clean qa/run_preview.sh   render the clean look instead (files get -clean)
#   qa/run_preview.sh clear           step the real springs through "clear notifications" and
#                                     fail unless the card shrinks smoothly (exit code 1 otherwise)
# Needs kotlinc (set KOTLINC) and a JDK. Fonts are the nearest installed equivalents, so spacing is
# representative, not pixel-identical to a phone.
set -euo pipefail
cd "$(dirname "$0")/.."
KOTLINC="${KOTLINC:-kotlinc}"
SRC=app/src/main/java/com/nothingisland/app
OUT="$(mktemp -d)"
"$KOTLINC" -jvm-target 17 -Xjvm-default=all qa/preview/shim/*.kt \
  $SRC/IslandPillView.kt $SRC/DotFont.kt $SRC/IslandLayout.kt $SRC/IslandOutline.kt $SRC/IslandSpring.kt \
  $SRC/IslandMotion.kt $SRC/IslandStyle.kt $SRC/IslandConstants.kt $SRC/MediaActionMatcher.kt $SRC/IslandAgenda.kt qa/preview/Preview.kt \
  -include-runtime -d "$OUT/preview.jar" 2>&1 | grep -v '^warning' || true
if [ "${1:-}" = "clear" ]; then java -jar "$OUT/preview.jar" clear "${2:-docs/preview}"; else java -jar "$OUT/preview.jar" "${1:-docs/preview}"; fi
