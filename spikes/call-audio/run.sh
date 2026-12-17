#!/bin/sh
# Builds the call-audio probe and runs it on the phone as adb's shell user.
# Usage: spikes/call-audio/run.sh check | record <seconds> | inject <seconds>
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
JAR="$SDK/platforms/android-37.0/android.jar"
D8="$(ls -d "$SDK"/build-tools/* | tail -1)/d8"
OUT="${TMPDIR:-/tmp}/myna-call-audio"; mkdir -p "$OUT"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
"$JAVA_HOME/bin/javac" -nowarn -source 11 -target 11 -cp "$JAR" -d "$OUT" Probe.java 2>&1 | grep -v "^warning\|^Note" || true
PATH="$JAVA_HOME/bin:$PATH" "$D8" --min-api 33 --lib "$JAR" --output "$OUT" "$OUT"/Probe*.class
adb push -q "$OUT/classes.dex" /data/local/tmp/myna-probe.dex
adb shell CLASSPATH=/data/local/tmp/myna-probe.dex app_process / Probe "$@"
