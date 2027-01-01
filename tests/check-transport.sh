#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
keytool -genkeypair -alias test -keyalg EC -groupname secp256r1 -storetype PKCS12 -keystore "$work/client.p12" -storepass testonly -dname CN=Test -validity 1 -noprompt
zxing="$PWD/android/app/libs/core-3.5.3.jar"
javac -cp "$zxing" --release 17 -encoding UTF-8 -d "$work" android/app/src/main/java/eu/pulzargames/remote/{SecureStream,Wire,QrInvite,QrImageDecoder,ScreenPacket}.java tests/java/{ProtocolTest,DecoderCheck}.java
java -cp "$work:$zxing" eu.pulzargames.remote.DecoderCheck
dotnet run --project tests/HostHarness -- "$work:$zxing${REMOTE_CONSCRYPT_JAR:+:$REMOTE_CONSCRYPT_JAR}" "$work/client.p12"
dotnet run --no-build --project tests/HostHarness -- "$work:$zxing${REMOTE_CONSCRYPT_JAR:+:$REMOTE_CONSCRYPT_JAR}" "$work/client.p12" --relay
