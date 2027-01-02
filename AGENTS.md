# Ultimate PC Remote Controller

## Branch policy

- Check the current branch before editing. Develop the PC controller, Windows host, and shared fixes on `main`.
- Keep all TV functionality on `feature/tv-remote-0.6.0`. This includes LG webOS and Samsung Tizen support, TV controls and pairing, simultaneous PC and TV connections, and the TV-only and hybrid builds on Android and iOS. Keep their tests, documentation, and build automation on that branch too.
- Never sync the branches automatically. Only when the user explicitly asks, fetch `origin`, switch to `feature/tv-remote-0.6.0`, and merge `origin/main` into it. Preserve both build modes and verify them on Android and iOS.
- Keep TV changes out of `main`. Merging, cherry-picking, or copying TV code into `main` requires a separate explicit request to integrate it. Permission to sync from `main` applies in that direction only.

## APK signing

- Use the same pinned certificate in `android/signer.sha256` for every distributed APK, including test, standalone keyboard and all controller variants. Never rotate or generate another key unless explicitly instructed.
- Use the private project Library files `UltimateRemote-PRIVATE.p12` and `UltimateRemote-PRIVATE.p12.pass` together. Set REMOTE_TEST_KEYSTORE to the absolute path of the first file. Keep both out of git, logs and artifacts. The local default is ~/.android/UltimateRemote-PRIVATE.p12.
- Run `bash tools/sign-android.sh --check` before signing. With Android build tools on PATH, use `bash tools/sign-android.sh aligned.apk signed.apk` for unsigned CI outputs. Never deliver unsigned APKs. If credentials are missing, recover the original pair or stop.
