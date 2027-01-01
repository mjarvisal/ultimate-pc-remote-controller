#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:?Set ANDROID_HOME}/platforms/android-36/android.jar"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
javac --release 17 -encoding UTF-8 -cp "$sdk:libs/core-3.5.3.jar" -d "$tmp" \
    -sourcepath src/main/java checks/*Checks.java
java -cp "$tmp:$sdk" eu.pulzargames.remote.ControllerChecks
java -cp "$tmp:$sdk" eu.pulzargames.remote.SensitivityChecks
java -cp "$tmp:$sdk" eu.pulzargames.remote.InkChecks
java -cp "$tmp:$sdk" eu.pulzargames.remote.PreviewChecks
java -cp "$tmp:$sdk" eu.pulzargames.remote.AimChecks
java -cp "$tmp:$sdk" eu.pulzargames.remote.VirtualPadChecks
java -cp "$tmp:$sdk" eu.pulzargames.remote.MotionAxesChecks
java -cp "$tmp:$sdk" eu.pulzargames.remote.GyroMixerChecks
java -cp "$tmp:$sdk" eu.pulzargames.remote.RetryChecks
java -cp "$tmp:$sdk" eu.pulzargames.remote.TvProtocolChecks
