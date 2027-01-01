#!/usr/bin/env bash
# Direct SDK build for the current Java modules, when Gradle plugins are offline.
# For local testing only. Never pass a production signing key to this script.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
project="$PWD"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ ! -f "$sdk/platforms/android-36/android.jar" || ! -d "$sdk/build-tools/36.0.0" ]]; then
    echo "Set ANDROID_HOME to an SDK with Android 36 and build-tools 36.0.0." >&2
    exit 1
fi
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$sdk/build-tools/36.0.0:$PATH"
platform="$sdk/platforms/android-36/android.jar"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
case "${1:-all}" in
    app|standalone) modules=("$1") ;;
    hybrid) modules=(app) ;;
    tv) modules=(app) ;;
    all) modules=(standalone app) ;;
    *) echo "Usage: $0 [hybrid|tv|app|standalone|all]" >&2; exit 2 ;;
esac
test_key="${REMOTE_TEST_KEYSTORE:-$HOME/.android/ultimate-pc-remote-test.p12}"
if [[ ! -f "$test_key" ]]; then
    mkdir -p "$(dirname "$test_key")"
    python3 -c 'import secrets; print(secrets.token_hex(24))' > "$test_key.pass"
    keytool -genkeypair -keystore "$test_key" -storetype PKCS12 -alias remote-test \
        -storepass:file "$test_key.pass" -keyalg RSA -keysize 3072 -validity 3650 \
        -dname "CN=Ultimate PC Remote Local Test, O=Development" -noprompt
fi
if [[ ! -s "$test_key.pass" ]]; then
    echo "Missing companion .pass file. Choose a new REMOTE_TEST_KEYSTORE path." >&2
    exit 1
fi
lib=android/keyboard/src/main
if [[ ${1:-all} != tv ]]; then aapt2 compile --dir "$lib/res" -o "$work/keyboard.zip"; fi
for module in "${modules[@]}"; do
    variant=main
    src="android/$module/src/main"
    build="$work/$module"
    out="$project/android/$module/build"
    if [[ ${1:-all} == tv ]]; then
        variant=tv
        out="$out/tv"
    fi
    echo "Building $module ($variant)"
    out="$out/outputs/apk/debug"
    mkdir -p "$build"/{r,classes,dex} "$out"
    # This project has a single library, fully qualified component names and no
    # manifest placeholders. Merge library components with a matching app override.
    python3 - "$module" "$build/AndroidManifest.xml" "$variant" <<'PY'
import re, sys, pathlib, xml.etree.ElementTree as ET
module = pathlib.Path('android') / sys.argv[1]
android = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", android)
def a(name):
    return "{" + android + "}" + name
config = (module / 'build.gradle').read_text(encoding="utf-8")
def value(prop):
    match = re.search(r"^\s*" + prop + r"\s+'?([a-zA-Z0-9._-]+)'?\s*$", config, re.M)
    if not match:
        raise ValueError(f"Cannot determine {prop} in {module}")
    return match.group(1)
variant = sys.argv[3]
manifest = ET.parse(module / 'src' / variant / 'AndroidManifest.xml')
root = manifest.getroot()
root.set("package", value("applicationId") + (value("applicationIdSuffix") if variant == "tv" else ""))
root.set(a("versionCode"), value("versionCode"))
root.set(a("versionName"), value("versionName"))
root.insert(0, ET.Element("uses-sdk", {a("minSdkVersion"):value("minSdk"), a("targetSdkVersion"):value("targetSdk")}))
app = root.find("application")
components = [] if variant == "tv" else ET.parse('android/keyboard/src/main/AndroidManifest.xml').find("application")
for component in components:
    prior = next((el for el in app if el.tag == component.tag and el.get(a("name")) == component.get(a("name"))), None)
    if prior is None:
        app.append(component)
    else:
        for field, attr in component.attrib.items():
            prior.attrib.setdefault(field, attr)
        prior.extend(component)
manifest.write(sys.argv[2], encoding="utf-8", xml_declaration=True)
PY
    resources=()
    sources=("$build/r")
    if [[ $variant == tv ]]; then
        sources+=("android/app/src/tv/java")
        while IFS= read -r name || [[ -n "$name" ]]; do
            sources+=("$src/java/eu/pulzargames/remote/$name")
        done < android/app/tv-sources.txt
    else
        resources+=(--extra-packages eu.pulzargames.keyboard "$work/keyboard.zip")
        if [[ -d "$lib/assets" ]]; then resources+=(-A "$lib/assets"); fi
        sources+=("$lib/java")
        if [[ -d "$src/java" ]]; then sources+=("$src/java"); fi
    fi
    if [[ -d "$src/res" ]]; then
        aapt2 compile --dir "$src/res" -o "$build/app.zip"
        resources+=(-R "$build/app.zip")
    fi
    if [[ -d "$src/assets" ]]; then resources+=(-A "$src/assets"); fi
    aapt2 link -I "$platform" --manifest "$build/AndroidManifest.xml" \
        --java "$build/r" --auto-add-overlay "${resources[@]}" -o "$build/base.apk"
    dependencies=()
    classpath="$platform"
    if [[ "$module" == app && $variant == main ]]; then
        zxing="$project/android/app/libs/core-3.5.3.jar"
        echo "8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82  $zxing" | sha256sum --check
        dependencies+=("$zxing")
        classpath="$classpath:$zxing"
    fi
    if [[ "$module" == app ]]; then
        source "$project/tools/tv-dependencies.sh"
        dependencies+=("${tv_jars[@]}")
        for jar in "${tv_jars[@]}"; do classpath="$classpath:$jar"; done
    fi
    find "${sources[@]}" -name '*.java' -print0 | \
        xargs -0 javac --release 17 -encoding UTF-8 -cp "$classpath" -d "$build/classes"
    jar cf "$build/code.jar" -C "$build/classes" .
    d8 --min-api 29 --lib "$platform" --output "$build/dex" "$build/code.jar" "${dependencies[@]}"
    python3 - "$build" <<'PY'
import sys, pathlib, zipfile
base = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(base/'base.apk', 'a', compression=zipfile.ZIP_STORED) as apk:
    for dex in sorted((base/'dex').glob('classes*.dex')):
        apk.write(dex, dex.name)
    if 'classes.dex' not in apk.namelist():
        raise ValueError("Missing classes.dex")
PY
    zipalign -f 4 "$build/base.apk" "$build/aligned.apk"
    apksigner sign --ks "$test_key" --ks-key-alias remote-test --ks-pass "file:$test_key.pass" \
        --v4-signing-enabled false --out "$build/test.apk" "$build/aligned.apk"
    apksigner verify --verbose --print-certs "$build/test.apk"
    zipalign -c 4 "$build/test.apk"
    cp "$build/test.apk" "$out/$module-debug.apk"
    echo "Verified $out/$module-debug.apk"
done
