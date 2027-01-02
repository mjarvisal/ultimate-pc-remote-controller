#!/usr/bin/env bash
# Sign a zipaligned APK with the persistent project key.
set -euo pipefail
umask 077
root="$(cd "$(dirname "$0")/.." && pwd)"
[[ $# == 2 ]] || { echo "Usage: $0 aligned.apk signed.apk | --check package.id" >&2; exit 2; }
if [[ "$1" == --check ]]; then
    package="$2"
else
    package="$(aapt2 dump badging "$1" | sed -n "s/^package: name='\\([^']*\\)'.*/\\1/p")"
fi
read -r id name variable expected < <(awk -v id="$package" '$1 == id {print}' "$root/android/signer.sha256") ||
    { echo "Unknown Android package" >&2; exit 1; }
key="${!variable:-$HOME/.android/$name-PRIVATE.p12}"
if [[ ! -s "$key" || ! -s "$key.pass" ]]; then
    echo "Missing project signing credentials. See AGENTS.md. Do not generate a replacement." >&2
    exit 1
fi
actual="$(keytool -exportcert -alias remote-test -keystore "$key" -storepass:file "$key.pass" | sha256sum | cut -d' ' -f1)"
[[ "$actual" == "$expected" ]] || { echo "Unexpected Android signing certificate" >&2; exit 1; }
if [[ ${1:-} == --check ]]; then exit 0; fi
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
apksigner sign --ks "$key" --ks-key-alias remote-test --ks-pass "file:$key.pass" \
    --v4-signing-enabled false --out "$tmp/test.apk" "$1"
report="$(apksigner verify --verbose --print-certs "$tmp/test.apk")"
[[ "$(printf '%s\n' "$report" | sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')" == "$expected" ]]
zipalign -c 4 "$tmp/test.apk"
cp "$tmp/test.apk" "$2"
echo "Verified $2 ($expected)"
