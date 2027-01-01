#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
javac --release 17 -encoding UTF-8 -d "$tmp" -sourcepath src/main/java checks/KeyboardChecks.java checks/CompositionChecks.java checks/PinyinChecks.java checks/EastAsianChecks.java
for suite in EastAsianChecks PinyinChecks CompositionChecks; do
    java -cp "$tmp" "eu.pulzargames.keyboard.$suite"
done
if [ -f "${ANDROID_HOME:-}/platforms/android-36/android.jar" ]; then
    javac --release 17 -encoding UTF-8 -cp "$tmp:$ANDROID_HOME/platforms/android-36/android.jar" -d "$tmp" -sourcepath src/main/java checks/SwitchChecks.java
    java -cp "$tmp:$ANDROID_HOME/platforms/android-36/android.jar" eu.pulzargames.keyboard.SwitchChecks
    java -cp "$tmp:$ANDROID_HOME/platforms/android-36/android.jar" eu.pulzargames.keyboard.KeyboardChecks --sdk
else
    java -cp "$tmp" eu.pulzargames.keyboard.KeyboardChecks
fi
