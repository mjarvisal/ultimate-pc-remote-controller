# Ultimate Remote for iPhone and iPad

Unofficial 0.6.0 preview · build 2 · iOS and iPadOS 17 or newer. The TV branch offers two apps that can be installed together. Each app stores its own pairings, settings and favorites. Both need physical-device testing.

| Xcode scheme | App | Bundle identifier |
| --- | --- | --- |
| `UltimateRemote` | Hybrid PC and TV remote with simultaneous sessions | `eu.pulzargames.ultimateremote` |
| `UltimateTV` | TV remote only, opens directly to TV setup or the last paired TV | `eu.pulzargames.ultimatetv` |

## Downloads

Select the Native iOS workflow artifact for your scheme. The original 0.6.0 draft contains the hybrid app. PC controls use the [Windows 0.5.0 host](https://github.com/mjarvisal/ultimate-pc-remote-controller/releases/tag/v0.5.0) over TCP on a trusted LAN or VPN. iOS does not support Bluetooth transport.

- `UltimateTV-unsigned.ipa` and `UltimateRemote-unsigned.ipa` contain ARM64 device applications. Each needs a valid signature and provisioning profile before iOS can install it. Opening an IPA in Safari will not install it. No Apple credentials belong in this repository.
- `UltimateTV-Simulator.zip` and `UltimateRemote-Simulator.zip` contain apps for Xcode Simulator on a compatible Mac. Unzip, boot an iOS Simulator, then run `xcrun simctl install booted UltimateTV.app` or `xcrun simctl install booted UltimateRemote.app`.
- SHA256SUMS contains both checksums. On Windows use `Get-FileHash .\UltimateRemote-unsigned.ipa` and compare the SHA-256 value.

## TV Remote

In Ultimate TV, select a TV on your local network and approve the connection on its screen. In the hybrid app, choose **TV Remote** from the connection screen or PC mode menu. For simultaneous control, pair your TV and return to PC. Tap the TV icon above the PC surface for volume, mute and Source. Use the on-screen volume buttons on iOS. The device volume buttons retain their system function.

See [TV setup and limitations](../docs/TV.md). For SSDP discovery and broadcast wake, enable Apple's multicast networking entitlement in a provisioning profile that supports it. Manual IPv4 setup works without that entitlement.

## PC pairing and controls in the hybrid app

1. Run Desktop/UltimateRemote.exe on Windows. Select a private interface, start listening and open pairing. Keep the listener off the public internet.
2. Allow local network access. Scan the expiring QR on the PC and match the phone code before approval. If the scanner is unavailable, enter the PC address and port (default 47381). Verify every fingerprint group before entering the phone PIN on Windows.
3. Choose a paired PC to reconnect. The most recent server gets up to three attempts at launch. Swipe to forget only after checking a changed identity. Revoke a lost device in Windows.
4. Tap with one, two or three fingers for left, right or middle. Hold to drag. Two fingers scroll. Hold the floating pointer for half a second to aim, or hold a second and slide to reposition it. Precision mode delegates gestures to Windows.
5. The keyboard icon opens iOS typing. PC opens the scrollable desktop keyboard. Select the alternate layout from Layout and switch with the language button. Raw sends Windows key events while held. Use the iOS keyboard for IME suggestions, complex scripts and composition. The PC keyboard is in-app only. It shares the Android layout tables but lacks the full Android composition engines and system keyboard service.
6. Enable Share screen on the PC before selecting Drawing or Touchscreen. In Drawing pinch to request a closer crop or pan with two fingers. The sliders menu controls local ink and preview settings. Local strokes are temporary and do not set the brush on the PC. Keep retains up to 512 recent strokes. Mode changes, control resets and interruptions can clear ink.
7. For gaming enable Xbox output on Windows. Choose virtual controls or forward the first iOS extended gamepad. Enable motion and select a profile. Custom lets you map angle or rotation rate to sticks, triggers and mouse axes. ZERO recalibrates. Use the PC or TV for gameplay. Desktop preview is intended for pointing and drawing.

## Build and verification

On macOS install Xcode with an iOS 17+ runtime and XcodeGen. From the `ios` folder, generate the project and build the desired scheme. This example builds TV only. Set `scheme=UltimateRemote` for hybrid.

```sh
python3 layouts.py
xcodegen generate
scheme=UltimateTV
xcodebuild -scheme "$scheme" -configuration Release -destination 'generic/platform=iOS' \
  -derivedDataPath build CODE_SIGNING_ALLOWED=NO build
```

For a personal device build open `UltimateRemote.xcodeproj`, select your scheme, and choose your own team and unique bundle identifier. TV only compiles `TVOnly` and `App/TV*.swift`. It omits PC connections, camera permission and keyboard resources. The generated keyboard layouts and their Unicode CLDR license ship with the hybrid app.

GitHub Actions builds each unsigned Release app and runs its XCTest suite on an iPhone Simulator without an Apple account. Both suites verify TV protocol handling, gestures, favorites and the expected app permissions and resources. The hybrid suite also verifies that switching to TV preserves the PC session and releases held inputs.

Test both apps on real devices using the [TV verification checklist](../docs/TV.md#verification-before-a-public-release). In the hybrid app, also check QR and PIN denial, reconnect after a host restart, loss of focus during held input, mismatched pins, both device orientations, iPad multitouch and Pencil, IME corrections, preview resets and all three codecs. Confirm gamepad button and axis mapping in joy.cpl with and without motion. Camera, keychain identity, sensor mapping, hardware gamepads, preview latency and connection to Windows need real-device coverage. iOS cannot guarantee Android-style screenshot exclusion.
