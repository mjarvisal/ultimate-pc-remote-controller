#!/usr/bin/env bash
# Build the app and standalone debug APKs first. Pass --fetch once to populate the cache.
# --remote runs the app checks against the app debug APK alone, optionally with paths to *Test.java files.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=${REMOTE_ROOT:-$(cd "$here/../../../.." && pwd)}
cache=${ROBO_CACHE:-$HOME/.cache/pc-keyboard-robo}
sdk=${ANDROID_HOME:?Set ANDROID_HOME}
modules=(standalone app)
fetch=false
remote=false
while [[ $# -gt 0 ]]; do
    case "$1" in
        --fetch) fetch=true ;;
        --remote) remote=true; modules=(app) ;;
        *.java) break ;;
        *) echo "Usage: $0 [--fetch] [--remote [*Test.java ...]]" >&2; exit 2 ;;
    esac
    shift
done
mkdir -p "$cache/lib"
cache=$(cd "$cache" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
while read -r hash path url; do
    if [[ ! -s "$cache/$path" && $fetch == true ]]; then
        curl -fsSL --retry 2 "$url" -o "$tmp/item"
        echo "$hash  $tmp/item" | sha256sum --check --quiet
        mv "$tmp/item" "$cache/$path"
    fi
    echo "$hash  $cache/$path" | sha256sum --check --quiet
    if [[ "$path" == *.aar ]]; then
        unzip -p "$cache/$path" classes.jar > "$tmp/$(basename "$path").jar"
    fi
done < "$here/deps.txt"
# Use only the exact pinned jars. Do not load arbitrary files from the cache.
cp="$tmp/*"
while read -r hash path url; do
    if [[ "$path" == lib/*.jar ]]; then cp="$cp:$cache/$path"; fi
done < "$here/deps.txt"
sources=("$root"/android/keyboard/src/main/java/eu/pulzargames/keyboard/*.java)
if [[ $remote == true ]]; then
    zxing="$root/android/app/libs/core-3.5.3.jar"
    echo "8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82  $zxing" | sha256sum --check --quiet
    cp="$cp:$zxing"
    source "$root/tools/tv-dependencies.sh"
    for jar in "${tv_jars[@]}"; do cp="$cp:$jar"; done
    sources+=("$root"/android/app/src/main/java/eu/pulzargames/remote/*.java)
    if [[ $# -eq 0 ]]; then set -- "$root"/android/app/checks/robolectric/*Test.java; fi
    suites=()
    for test in "$@"; do
        [[ -f "$test" ]] || { echo "Missing remote test $test" >&2; exit 1; }
        sources+=("$test")
        suites+=("eu.pulzargames.remote.$(basename "$test" .java)")
    done
else
    [[ $# -eq 0 ]] || { echo 'Use --remote to pass test paths.' >&2; exit 2; }
    sources+=("$here/UITest.java")
    suites=(eu.pulzargames.keyboard.UITest)
fi
for module in "${modules[@]}"; do
    echo "Testing $module"
    pkg=eu.pulzargames.pckeyboard
    if [[ "$module" == app ]]; then pkg=eu.pulzargames.remote; fi
    apk="$root/android/$module/build/outputs/apk/debug/$module-debug.apk"
    dest="$tmp/$module"
    mkdir -p "$dest/com/android/tools"
    printf 'android_resource_apk=%s\nandroid_merged_manifest=%s\nandroid_custom_package=%s\n' \
        "$apk" "$root/android/$module/src/main/AndroidManifest.xml" "$pkg" > "$dest/com/android/tools/test_config.properties"
    {
        echo 'package eu.pulzargames.keyboard; public final class R{public static final class string {'
        "$sdk/build-tools/36.0.0/aapt2" dump resources "$apk" | sed -n 's/.*resource \(0x[0-9a-f]*\) string\/\([a-zA-Z0-9_]*\).*/public static final int \2=\1;/p'
        echo '}}'
    } > "$tmp/R.java"
    javac --release 17 -encoding UTF-8 -cp "$sdk/platforms/android-36/android.jar:$cp" -d "$dest" "$tmp/R.java" \
      "${sources[@]}"
    java -Xmx1g -Drobolectric.dependency.dir="$cache" -Drobolectric.offline=true \
      -cp "$dest:$cp:$cache/android-all-instrumented-15-robolectric-12650502-i7.jar" \
      org.junit.runner.JUnitCore "${suites[@]}"
done
