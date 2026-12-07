#!/usr/bin/env bash
# Compiles the pure-Kotlin parts of the app together with the JVM tests and runs them.
# Needs only kotlinc and a JDK; no Android SDK. Set KOTLINC and (optionally) ANDROID_JAR.
set -euo pipefail
cd "$(dirname "$0")/.."
KOTLINC="${KOTLINC:-kotlinc}"
SRC=app/src/main/java/com/nothingisland/app
OUT="$(mktemp -d)"
PURE=()
for f in IslandSpring IslandOutline SonyBatteryParser IslandLayout IslandStyle IslandAgenda StageChoreographer MediaActionMatcher HeadphoneParsing; do
  [ -f "$SRC/$f.kt" ] && PURE+=("$SRC/$f.kt")
done
"$KOTLINC" -jvm-target 17 "${PURE[@]}" qa/jvm/*.kt -include-runtime -d "$OUT/tests.jar" 2>&1 | grep -v '^warning' || true
java -jar "$OUT/tests.jar"
