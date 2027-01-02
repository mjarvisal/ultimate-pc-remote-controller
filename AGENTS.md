# Ultimate PC Remote Controller

## Branch policy

- Check the current branch before editing. Develop the PC controller, Windows host, and shared fixes on `main`.
- Keep all TV functionality on `feature/tv-remote-0.6.0`. This includes LG webOS and Samsung Tizen support, TV controls and pairing, simultaneous PC and TV connections, and the TV-only and hybrid builds on Android and iOS. Keep their tests, documentation, and build automation on that branch too.
- Never sync the branches automatically. Only when the user explicitly asks, fetch `origin`, switch to `feature/tv-remote-0.6.0`, and merge `origin/main` into it. Preserve both build modes and verify them on Android and iOS.
- Keep TV changes out of `main`. Merging, cherry-picking, or copying TV code into `main` requires a separate explicit request to integrate it. Permission to sync from `main` applies in that direction only.

## APK signing

- Use one persistent key per Android application ID for every distributed APK, including test builds. Never share keys across IDs, rotate or generate a replacement unless explicitly instructed.
- The package, private file prefix, environment variable and certificate SHA-256 are pinned in `android/signer.sha256`. Hybrid uses the PC Remote package and key. TV-only uses its own key. The bundled keyboard belongs to its host. The standalone keyboard has its own key.
- Retrieve only the target application's private Library pair, `<prefix>-PRIVATE.p12` and `<prefix>-PRIVATE.p12.pass`. Set the listed environment variable to the absolute keystore path. Keep both files out of git, logs and artifacts. Local defaults are under ~/.android/.
- Check with `bash tools/sign-android.sh --check package.id`. For aligned CI outputs use Android build tools on PATH and `bash tools/sign-android.sh aligned.apk signed.apk`. This reads the package ID directly from the APK. Never deliver unsigned APKs. If credentials are missing, recover the original pair or stop.
