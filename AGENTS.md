# Ultimate PC Remote Controller

## Branch policy

- Check the current branch before editing. Develop the PC controller, Windows host, and shared fixes on `main`.
- Keep all TV functionality on `feature/tv-remote-0.6.0`. This includes LG webOS and Samsung Tizen support, TV controls and pairing, simultaneous PC and TV connections, and the TV-only and hybrid builds on Android and iOS. Keep their tests, documentation, and build automation on that branch too.
- Never sync the branches automatically. Only when the user explicitly asks, fetch `origin`, switch to `feature/tv-remote-0.6.0`, and merge `origin/main` into it. Preserve both build modes and verify them on Android and iOS.
- Keep TV changes out of `main`. Merging, cherry-picking, or copying TV code into `main` requires a separate explicit request to integrate it. Permission to sync from `main` applies in that direction only.
