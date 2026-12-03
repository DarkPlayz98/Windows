#!/usr/bin/env bash
# Compile-checks patches/kotlin/*.kt with kotlinc 2.x (-Werror):
#  - NovaEngine.kt against android.jar + signature stubs of the upstream Kotlin APIs it
#    calls (stubs_*.kt mirror ZalithLauncher2 tag 2.9);
#  - NovaTheme.kt against the real Compose 1.13.0 / material3 1.5.0 jars (the versions
#    tag 2.9's compose BOM 2026.11.01 and libs.versions.toml pin) + a stub R.
# Requires kotlinc, curl, unzip, and the android.jar that tools/java-check downloads.
set -euo pipefail
cd "$(dirname "$0")"
AJ=../java-check/.cache/android.jar
test -s "$AJ" || { echo "run tools/java-check/check.sh first (downloads android.jar)"; exit 1; }
C=.cache; mkdir -p "$C"
G=https://dl.google.com/android/maven2
aar() { [ -s "$C/$2.jar" ] || { curl -sSfL -o "$C/$2.aar" "$1"; unzip -p -q "$C/$2.aar" classes.jar > "$C/$2.jar"; }; }
aar $G/androidx/compose/ui/ui-text-android/1.13.0/ui-text-android-1.13.0.aar ui-text
aar $G/androidx/compose/ui/ui-graphics-android/1.13.0/ui-graphics-android-1.13.0.aar ui-graphics
aar $G/androidx/compose/ui/ui-unit-android/1.13.0/ui-unit-android-1.13.0.aar ui-unit
aar $G/androidx/compose/runtime/runtime-android/1.13.0/runtime-android-1.13.0.aar runtime
aar $G/androidx/compose/foundation/foundation-android/1.13.0/foundation-android-1.13.0.aar foundation
aar $G/androidx/compose/material3/material3-android/1.5.0/material3-android-1.5.0.aar material3
rm -rf .out && mkdir -p .out/engine .out/theme
kotlinc -Werror -jvm-target 17 -cp "$AJ" -d .out/engine stubs*.kt ../../patches/kotlin/NovaEngine.kt 2>&1
echo "patches/kotlin/NovaEngine.kt: COMPILE OK"
CP="$AJ:$(ls "$C"/*.jar | tr '\n' ':')"
kotlinc -Werror -jvm-target 17 -cp "$CP" -d .out/theme r_stub.kt ../../patches/kotlin/NovaTheme.kt 2>&1
echo "patches/kotlin/NovaTheme.kt: COMPILE OK"
