# Build and verification notes

## Version 0.5.0

The controller APK uses version code 18 and the standalone keyboard uses version code 11. Both APK signatures match the existing development certificate. All 103 Android UI tests passed under Robolectric, including 75 controller checks and 14 keyboard checks in each APK.

### FFmpeg discovery

The 0.5.0 run of `tools/verify.sh` passed on Linux. It included 33 FFmpeg discovery and launch checks, 10 framing checks, H.264 and HEVC encode/decode round trips at two sizes, and the direct and relayed multi-client tests. The WinGet layouts were simulated in temporary directories.

Run `dotnet run --project windows/Desktop.Tests -c Release`. The locator tests create temporary directories and sample files for WinGet aliases, Gyan and BtbN package layouts, PATH entries and local installs. They exercise manual priority, moved and missing files, administrator approval and invalid candidates. Link tests require permission to create symbolic links. Discovery does not run the sample files. Set `ULTIMATE_REMOTE_FFMPEG` to an absolute path to a real FFmpeg executable for the separate codec round trips.

The following checks still require a Windows PC and phone.

1. Open **Share screen → Preview encoder → FFmpeg (CPU)** with **GDI compatibility** off. Check the source and resolved path for a per-user WinGet installation, then a machine-wide installation. Try a package upgrade and click **Auto-detect**.
2. Choose a different local build using **Choose ffmpeg.exe**. Relaunch with **Restore previous configuration** enabled. Verify the override survives. Click **Auto-detect** and verify that the host returns to the detected build.
3. In administrator mode, verify that JPEG remains active until you confirm the file in the picker. Try a missing executable and a build without the requested codec. Check input continuity and the JPEG fallback while switching preview modes.
4. Follow the [display and coexistence test](DRAWING.md#physical-coexistence-acceptance-test) with Sunshine or Apollo. Check air mouse timing, preview margins, panning and gamepad gyro on physical hardware.

## Android

The two apps are Java 17 projects with a shared native InputMethodService. Use Android Studio or JDK 17/21, platform 36, Build Tools 36.0.0. The source includes a Gradle 8.14.3 wrapper and Android Gradle Plugin 8.13.2 configuration. For the standard build, run the following from the Android directory.

```powershell
.\gradlew.bat :app:assembleDebug :standalone:assembleDebug
```

The 0.5.0 APKs were built with the direct SDK script. The Gradle path is unverified. For the tested Linux build, set JAVA_HOME and ANDROID_HOME and run the following commands at the source root. The script calls aapt2, javac, d8, zipalign and apksigner. It needs Bash and Python 3.

```bash
tools/build-android-local.sh all
tools/verify.sh
```

The APKs are in android/app/build/outputs/apk/debug and android/standalone/build/outputs/apk/debug. The helper uses a local test signing key and companion password file. By default it creates them under the user’s Android configuration directory if the key is missing. Keep both out of source control and release packages. A new key changes the APK identity. An uninstall clears Android Keystore credentials and requires a fresh pairing. The APK signer is separate from authentication keys created on each device.

### Keyboard view tests

Build both debug APKs first. With JDK 17 or 21, the Android SDK, Bash, unzip, sha256sum and curl on Linux, run `android/keyboard/checks/robolectric/run.sh --fetch` once. The runner checks each pinned dependency before use. Omit `--fetch` to run offline from the same cache. It uses the two APK resource tables with the current Java sources. Android 14 and 15 are simulated. Some runs using the bundled app theme logged a zero resource ID warning. Actual touch handling, locale fonts and keyboard behavior on a phone and Windows still require device verification.

### Controller view tests

Build the app APK, then run `android/keyboard/checks/robolectric/run.sh --remote` using the same dependency cache. Supply `--fetch` on first use. These checks use the Android 14 framework under Robolectric, a simulated ready connection and an in-memory packet queue. They do not require a paired PC. The native keyboard checks above are separate.

## Windows

With .NET 10 SDK installed, publish from the source root. Keep the two outputs in separate directories. The desktop and service include their own .NET runtimes. For a first connection use the desktop alone.

```powershell
dotnet publish windows/Desktop/UltimateRemote.csproj -c Release -r win-x64 --self-contained true -o out/Desktop
dotnet publish windows/Service/UltimateRemoteRelay.csproj -c Release -r win-x64 --self-contained true -o out/Service
```

## Dev.17 verification

Set `ULTIMATE_REMOTE_FFMPEG` to an absolute path to a local FFmpeg build with libx264 and libx265 before running `dotnet run --project windows/Desktop.Tests -c Release` to include synthetic NV12 encode/decode round trips at two dimensions. Without this variable the suite still tests framing, malformed and oversized packets, encoder selection, GDI, JPEG, Bluetooth and rate limits. Linux FFmpeg 7.1.6 passed both codec checks. The Windows build was cross-compiled.

The controller UI tests exercise opt-in and reset, zero and default margins, stale images, relative drag across preview loss, zoomed pan including movement into the margins, updated crop requests, subsequent drawing coordinates and native gesture pass-through. The direct and relay transport tests use a simulated capture worker.

On a Windows PC and phone, follow [the encoder setup](DRAWING.md#software-video-on-windows). Check both codecs, switch away and back, stop the preview child during a drag and verify JPEG fallback with continuous input. Check that the child exits on disconnect. Compare game performance with Sunshine or Apollo active. On each Fold display, rotate the phone and try 0% and 5% margins, zoom, drag with both fingers together and draw a dot at a recognizable detail. Device and concurrent game-stream testing remain outstanding.

## Dev.16 verification

The air mouse tests advance the Android clock to 499, 500, 999 and 1000 ms. They check the outgoing packets during thumb drift and a sharp tilt, pending and new relative motion after a quick release, stale sensor samples, fresh aim, cancellation, rapid repeat presses and saved placement. A button can move only on a deliberate slide after one second.

On a phone, point at a small Windows target and tap the air mouse button several times while tilting the phone. Check that the pointer and button stay in place. Hold still for half a second, then tilt and check that aiming begins without a jump. Hold a full second, slide the button, lift and restart to verify the saved position.

## Dev.15 verification

The hardware gamepad tests dispatch Android key and joystick events from a simulated controller and feed phone orientation samples through the registered sensor listeners. They decode the outgoing wire packets to check combined axes, buttons, clipping, activation, return to manual input and neutral reports. The settings test checks the opt-in switch, overlay priority and saving a gyro profile.

For a physical check, pair the Bluetooth controller with Android and follow the [gyro setup](GYRO.md#bluetooth-or-usb-gamepad). In `joy.cpl`, hold the left stick slightly right, roll the phone further right and confirm the same axis changes. Tap ZERO to restore the stick value. Unplug or disconnect while holding a button and check that all controls return to neutral. Test Precision aim on LT and release LT while keeping the right stick partly deflected. The Android simulations do not exercise a physical controller, radio link or Windows driver.

## Dev.14 verification

All 53 controller UI tests, both sets of 14 keyboard UI tests and the Android Java suites passed. The controller APK uses the same signing certificate and permissions as dev.13.

The tap and drag tests failed on dev.13. Its pointer button sent no click and stayed at the original corner. The updated overlay tests check a single left down/up pair, slight sensor wobble, aiming while moving the button, interrupted drags, another finger tapping, loss of focus and keyboard composition. They exercise a moved hit target after multiple layout passes, activity recreation, handedness, the reset action, orientation changes and clearance around the preview and gamepad.

For a physical check, tap the pointer over a Windows button and verify one click. Hold and aim, slide the button to a new spot, then lift and check that nothing was clicked. Relaunch the app, fold and unfold the phone, rotate it and open the keyboard. Check that the pointer is reachable and the original saved position returns when the screen size is restored. Try **Reset air mouse position** in the touchpad settings.

## Dev.13 verification

Five regression tests reproduced the error on dev.12. Its simulations used 1080 × 2200 and 1968 × 2200 modes, which missed the Fold8 cover ratio. The tests now use the SM-F971B's 1248 × 1972 cover and 1848 × 2448 inner dimensions in both orders. They cover all four rotations and all three supported sensor paths. Two tests tap a switch in the Android dialog, press Done, hold the thumb control and inspect the resulting mouse packets. The Y delta must reverse while X and the inner panel stay unchanged.

The controller suite now includes 45 UI tests, including the active setting label, override, return to automatic selection and restoring just the cover settings. The Android Java suites and both sets of 14 keyboard UI tests also passed.

For a physical check, open settings while folded and verify the cover line in both orientations. Tap Restore cover defaults and check that pointing up moves the cursor up. Flip one switch, confirm the pointer reverses and restore it. Unfold and verify the inner screen with Automatic selected. The test device simulations do not measure sensor alignment on physical hardware.

## Dev.12 verification

Only the Android controller changes in this release. The app and keyboard Java checks passed, along with 41 controller UI tests and 14 keyboard UI tests in each app. The three new sensor tests reproduced the previous cover screen behavior on dev.11 and passed with dev.12.

The tests simulate an SM-F971B using two physical screen modes with the same display ID. They check all four rotations with the game rotation vector, rotation vector and gyroscope. Outgoing mouse packets verify that only the vertical direction changes on the cover. The first sample after changing screens establishes a new reference even if both screens use the same direction. Two settings tests cover saved overrides, migration of the existing portrait choice and ordinary phone defaults.

For a physical check, try both screens in portrait and both landscape directions. Hold the pointer button and tip the phone's top edge up and down, then left and right. Repeat with **Aim with the phone’s top edge** off. Check that changing one direction switch leaves the other three unchanged. The simulations cannot verify the display mode reported by One UI or sensor alignment on physical hardware.

## Dev.11 verification

The Windows desktop host and Android controller are dev.11. The standalone keyboard stays at dev.10. The controller and standalone APKs built from the merged source matched the contents of the corresponding release APKs. The Android Java suites, including the three-attempt retry policy, passed alongside 36 controller UI tests and 14 keyboard UI tests per package.

Both Windows x64 projects built and published with .NET 10.0.405. The desktop and relay tests, QR decoder checks and Java/.NET transport tests passed for direct and relayed connections. Cross-building on Linux does not exercise a Windows desktop session.

On Windows, verify sign-in startup, tray controls, saved interface restoration, recovery and UAC behavior. On Android, switch between paired servers, reopen the app, check the last successful endpoint and cancel a retry sequence. With the server offline, check that automatic attempts stop after three. Pairing should still require manual initiation.

## Dev.10 verification

The Android controller and standalone keyboard use version code 10. The Windows host stays at dev.7. Neither Android permissions nor the wire format changed.

The keyboard suite passed 243,595 checks across 140 profiles, plus the composition, preference, Hangul, kana and Pinyin suites. Layout tests cover the row above the letters, 5+5 digit split, modifier availability, duplicate keys and access to both punctuation marks on each page. The 14 keyboard UI tests per package include actual EditText commits for Finnish, French, Japanese and Polish, plus the earlier haptic and navigation tests. Images in the typing guide show simulated Android 15 keyboard views.

All 36 controller UI tests passed. Simulated game rotation vector, rotation vector and gyroscope samples verified the sign of the outgoing vertical movement, identical horizontal deltas, unchanged landscape deltas, a fresh origin on orientation changes and the opt-out. The controller motion and mapping checks also passed.

For the hardware check, unfold the Fold8, hold the air mouse button in portrait, tip the top edge up, then down and check that the pointer follows. Repeat in landscape, test left and right, then try the cover display. Check both pointing and tilt. For typing, try Finnish Shift+1, AltGr+2 and the Compact and Split question mark. Check the physical keyboard strip and bottom navigation keys in both orientations. Sensor feel and Samsung's system overlays still require physical testing.

## Dev.9 verification

The Android controller and standalone keyboard now use version code 9. Both update the corresponding dev.8 package. The Windows host remains at dev.7. No input protocol or Android permission changes are required.

The two keyboard packages each passed 11 UI tests, including the default-on behavior with saved layout preferences, changing the switch with an open keyboard, restoring the preference, two-finger shortcuts, Raw navigation keys, modifiers, toolbar actions and composition candidates. Tests also cover moving and cancelling touches, releasing keys, repeatable keys and the reserved navigation strip. The controller passed its 33 UI tests. The keyboard and controller Java checks ran separately.

Robolectric records requests to Android's haptic API. On a device with keyboard vibration enabled in system settings, check a single tap, Ctrl plus a second key, and a held Backspace. A hold should vibrate only at the start. Turn **Vibrate on keypress** off and repeat. Reopen keyboard setup to check the saved value. Physical motor response is device-dependent.

## Dev.8 verification

The updated Android controller and standalone keyboard share one input view. Version code 8 uses the same signing certificate as the dev.7 controller and dev.5 standalone keyboard. There are no Windows or protocol changes.

- On a simulated 1160 × 1536 display, the earlier keyboard occupied 434 px even with an 80 px overlay. With the update it occupies 514 px, preserving every navigation key’s height. Repeated inset dispatches do not grow the panel. Returning both insets to zero restores its original size.
- Automated checks exercise a gesture handle plus a larger caption bar, the top status bar, the IME’s own reported height, an edge cutout, side navigation, and windows where the parent has reserved some or all of the strip. They cover Compact, Split, PC, symbols, numpad and the language picker. Raw touch input reaches Home, End and each arrow. The simulated system strip accepts no key presses.
- Both APKs passed the keyboard view tests. The controller also passed its 33 view tests. The keyboard and controller Java checks ran separately.

A separate simulated Android 10 check passed on the controller using the legacy gesture insets. The image below is an Android 15 render of the input view alone. The empty 80 px at the bottom is reserved for Android to draw its own controls.

![Compact layout with system space below the navigation row](screens/keyboard-insets.png)

For a physical One UI check, use gesture navigation, enable both keyboard navigation buttons and open the test field in keyboard setup. Check Home, End, all four arrows, the system switcher and the system hide button. Repeat with the switcher on the other side, each option alone and both off. Test the cover and inner displays, portrait and landscape, plus three-button navigation. Check that the normal gap returns after hiding the strip. The simulated layouts cannot verify the exact insets a Samsung device supplies.

## Dev.7 verification

Windows and Android controller 0.1.0-dev.7 share the existing wire format. The standalone keyboard stays at dev.5. The controller APK uses version code 7 and the same test certificate as dev.4 through dev.6.

| Area | Result |
| --- | --- |
| Motion | 145,001 checks for sensor axes, poses, orientation, resets and rates. Mixed 10,000 samples and exercised 576 mapping combinations, all six activation modes, stale samples, clipping and neutral release. |
| Android UI | 33 controller tests with simulated Android 14, including profiles, exact entry, touch plus motion, centre-button ordering, and release. Separate keyboard tests passed for both variants. The profile and steering images were rendered with simulated inputs. |
| Windows | Self-contained x64 desktop and service published with .NET 10. Passed 91 desktop conversion and ABI checks, 18 encoder checks, 35 focus and preview checks, 43 relay checks and 16,427 Xbox conversion and lifecycle checks with a simulated output device. |
| Simultaneous clients | Direct TCP and the optional relay passed with four simulated phones. Covered independent pad reports, duplicate routes, admission limit, owner-only input and preview, priority changes, pairing, revocation, reconnection, held-key cleanup and the three-second silent-owner timeout. |
| Storage | Separate portable checks with SQLite on Linux exercised migration from the earlier table, priority persistence and reopening. The Windows system SQLite provider still needs an on-device check. |

### Hardware acceptance for dev.7

1. On Windows 11 with ViGEmBus, connect two phones at different priorities. In joy.cpl check each controller's independent steering, pedals and release. Check Steam and a local multiplayer game, then repeat with Moonlight and available XInput slots. Ensure a missing driver reports a failure without generating fallback keys.
2. While driving on both phones, change the owner in the Windows UI. Only the new owner should move the mouse or type. Test gyro mouse on the standby phone. Confirm both sticks and triggers continue reporting. Drop a redundant path, then disconnect the owner completely.
3. On the cover and unfolded displays, test rotation lock, recentering with a button held, trigger gating, keyboard dismissal, loss of focus and motion drift. Test each user's preferred neutral position and sensitivity.

## Earlier verification history

Dev.6 updates the controller and Windows host. The standalone keyboard stays at dev.5. The Android and Windows checks were rerun, including the direct and relay transport tests using JDK TLS. The separate Conscrypt exercise below is historical. The new native UI layout was also rendered at five simulated sizes.

| Check | Result |
| --- | --- |
| Controller and standalone APKs | Controller version code 6 and standalone version code 5. The new controller matches the dev.4 and dev.5 test certificate. Verified v3 signatures, alignment, package names, launcher and IME declarations. The standalone app has no network permission. |
| Android controller UI | 23 Robolectric tests covering text composition, suffix correction, Enter, Unicode deletion, stale edits, touch routing, multi-finger ownership, keyboard suspension, focus loss and mode changes. |
| Air mouse | All four display orientations, sign checks for tilt mode, roll rejection, stale-sample reset, near-vertical fallback, scaling and fractional motion. |
| Gamepad layout | 440 screen and density combinations, 5,000 dual-stick samples, button masks, analog travel, ownership and neutral release. |
| Windows focus and capture | 35 checks on editor metadata, password and read-only exclusions, re-offering and debouncing, preview selection and limits. |
| Sensitivity | All 276 whole percentages from 25 through 300, invalid strings, independent pointer and scroll gains and reset default checked in Java. |
| QR images | 32 synthetic scanner cases covering rotation, strides and filtering. Windows QRCoder PNGs decoded by the Java scanner for both IPv4 and IPv6. |
| QR enrollment | TLS through the test relay with simulated approval. Checks cancellation, expiry, altered tickets, wrong mode, denial, invalid or missing final confirmation, success and replay rejection. |
| Keyboard module | 205,391 layout and key dispatch checks across 140 profiles, plus 980 preference checks, 11,239 Hangul and kana checks, 123 Mandarin lookup checks and 834 composition checks |
| Android keyboard UI | Four tests for each APK using Android 14 under Robolectric. Includes native-name search, German selection, restoration, the quick picker, cancellation, US/Albanian switching, Finnish modifiers and selecting a Chinese character into an editor. |
| Controller | 104 distinct Windows key mappings plus ISO, ABNT and OEM_8, 10,000 coordinate round trips and 20,000 relative motion samples |
| Windows desktop | Cross-compiled win-x64. 91 checks covering structures, input conversions and viewport calculations |
| Drawing | 2,001 local fade samples, ten contacts, cancellation, clearing and 1,000 transformed coordinates |
| Preview | 15 header, AVC and HEVC parameter extraction, bandwidth pacing and adaptive sizing checks. 18 NV12 and Annex B encoder checks. |
| Monitor changes | A simulated capture remains blocked while a key stays down, a display disappears and another appears. The test verifies an input heartbeat during that stall, stale contact rejection, acceptance on the new revision, video failure isolation and key-up without reconnect. |
| Optional TCP service | Cross-compiled win-x64. 43 checks including readiness, capacity, traffic and cancellation |
| Session and TLS | Java SSLEngine against the actual C# session implementation, directly and through the service relay, with both standard JDK TLS and Conscrypt for OpenJDK 2.5.2 |
| Fault cases | All 376 single-bit flips of a 47-byte sample rejected. Wrong PIN, wrong PC key, revocation, stale input, sequence gaps, duplicate input, path loss and silent timeout covered. A 120,000-byte simulated preview crossed TLS. |

The tests use local sockets, a test certificate, in-memory peers and simulated input and capture. The Bluetooth substitute fragments encrypted reads into at most 11 bytes. The sample preview exercises byte transfer. It is not a real Windows screen image. The test runner deliberately logs rejected requests and closed connections. A successful run ends with two cross-platform pass lines. For the additional provider run, set REMOTE_CONSCRYPT_JAR to a local Conscrypt OpenJDK Uber 2.5.2 JAR and run tests/check-transport.sh again.

Set `REMOTE_QR_PAIRS=75` before running `tools/verify.sh` to exercise 150 additional fresh QR images. The scanner tests operate on generated pixels. Network tests use loopback sockets. The production QR parser rejects loopback, so the test relay maps the advertised network address to a local socket. Real camera optics, screen rendering and radio links are outside this harness.

The protocol rejects traffic once a session has gone 3000 ms without fresh input. A 25 ms polling period and OS scheduling affect observed release timing. No hard real-time deadline is claimed.

The Windows build was cross-compiled. Additional development checks used a simulated Media Foundation transform and generated test access units. The portable suite does not initialize WGC, D3D11, a Windows hardware encoder or Android MediaCodec.

## Still requires hardware

For live typing, explicitly try File Explorer search and Notepad, repeat clicks in a still-focused field, dismiss and reopen the IME, and check one Return per Enter. Test the cover and inner displays in both orientations. Aim right and up, roll the phone without changing its pointing direction, then release and re-grip. Hold the on-screen left stick while opening the keyboard, check key-up on Windows and dismiss the IME. Check both capture paths with an active Moonlight stream as described in DRAWING.md.

Follow the [Sunshine and Apollo coexistence acceptance test](DRAWING.md) to check performance, display changes, fallback and local drawing. Hardware results have not been measured.

1. Try QR pairing over Wi-Fi and a VPN. Check scanning at different Windows display scales and phone orientations. Repeat with camera permission denied, PIN pairing, a code allowed to expire, and a PC denial. Confirm no new device was saved after a failed attempt.
2. On Android slide to each endpoint and enter 137 with the keyboard. Check invalid values, Cancel, Apply, Done, individual reset and persistence after restarting. Compare pointer, scrolling and gyro speeds in the default touchpad mode.
3. On a regular Windows 11 x64 desktop, verify the host starts, saves its CNG key, opens the local database, prompts for approval and remembers the same phone after restart. Check denial, revocation and reconnection.
4. On Android verify rotation, cover and inner screens, left-handed positioning, gyroscope axes, multi-contact gestures and keyboard selection with the system keyboard and each included IME. Check held key release when hiding the keyboard and leaving the app. Follow the [keyboard device checks](../android/keyboard/README.md#verification) for the Finnish and US key labels, Unicode and Raw mode.
5. Pair an actual RFCOMM adapter and test each path independently, then jointly. Disable each path in turn during a drag. Check typing duplication, stuck input and the disconnect deadline. Repeat over a routed VPN.
6. Test display sharing in a blank canvas under 100% and fractional Windows scaling. Check every corner with and without local zoom. Verify contact cancellation when preview stops and automatic keyboard behavior in ordinary fields and password fields.
7. Check native touchpad availability, gamepad fallback and game-specific behavior. Treat the signed MSIX path as experimental. Register the optional relay only if needed. No Windows service was installed or tested under the real Service Control Manager during this build.
