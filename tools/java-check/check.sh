#!/usr/bin/env bash
# Compile-checks patches/NovaModMenu.java and patches/java/*.java without a full Android/Gradle build:
# real android.jar (API 36) + real androidx/kotlin jars + stubs of the few upstream
# ZalithLauncher2 classes the dashboard calls (signatures mirror their Kotlin sources
# at the commit pinned in the workflow). Requires: javac 17+, curl, unzip.
set -euo pipefail
cd "$(dirname "$0")"
C=.cache; mkdir -p "$C"
G=https://dl.google.com/android/maven2; M=https://repo1.maven.org/maven2
fetch() { [ -s "$C/$2" ] || curl -sSfL -o "$C/$2" "$1"; }
aar()   { [ -s "$C/$2.jar" ] || { fetch "$1" "$2.aar"; unzip -p -q "$C/$2.aar" classes.jar > "$C/$2.jar"; }; }
if [ ! -s "$C/android.jar" ]; then
  fetch https://dl.google.com/android/repository/platform-36_r02.zip platform.zip
  unzip -p -q "$C/platform.zip" '*/android.jar' > "$C/android.jar"; rm -f "$C/platform.zip"
fi
aar $G/androidx/activity/activity/1.13.0/activity-1.13.0.aar activity
aar $G/androidx/core/core/1.19.1/core-1.19.1.aar core
aar $G/androidx/lifecycle/lifecycle-viewmodel-android/2.11.0/lifecycle-viewmodel-android-2.11.0.aar lifecycle-viewmodel
aar $G/androidx/lifecycle/lifecycle-runtime-android/2.11.0/lifecycle-runtime-android-2.11.0.aar lifecycle-runtime
aar $G/androidx/savedstate/savedstate-android/1.3.0/savedstate-android-1.3.0.aar savedstate
aar $G/androidx/navigationevent/navigationevent-android/1.0.0/navigationevent-android-1.0.0.aar navigationevent
fetch $G/androidx/lifecycle/lifecycle-common-jvm/2.11.0/lifecycle-common-jvm-2.11.0.jar lifecycle-common.jar
fetch $G/androidx/annotation/annotation-jvm/1.8.1/annotation-jvm-1.8.1.jar annotation.jar
fetch $M/org/jetbrains/kotlin/kotlin-stdlib/2.2.0/kotlin-stdlib-2.2.0.jar kotlin-stdlib.jar
fetch $M/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.10.2/kotlinx-coroutines-core-jvm-1.10.2.jar coroutines.jar
CP=$(ls "$C"/*.jar | tr '\n' ':')
rm -rf "$C/out" "$C/src"; mkdir -p "$C/out" "$C/src/com/movtery/zalithlauncher/nova"
cp ../../patches/NovaModMenu.java ../../patches/java/*.java "$C/src/com/movtery/zalithlauncher/nova/"
javac -source 17 -target 17 -Xlint:-options -Xlint:unchecked -Werror -nowarn -cp "$CP" -d "$C/out" \
  $(find stubs "$C/src" -name '*.java') 2>&1 | grep -v 'LIBRARY_GROUP_PREFIX\|RestrictTo\$Scope' || true
test -f "$C/out/com/movtery/zalithlauncher/nova/NovaModMenu.class" && echo "NovaModMenu.java: COMPILE OK"
