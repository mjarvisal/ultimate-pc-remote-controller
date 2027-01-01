# Ultimate PC Remote for Android

Both modes require Android 10 or later. The hybrid includes an optional PC keyboard. Configure it before pairing because opening another activity closes the remote session.

## Build modes

Run Gradle from the `android` directory on `feature/tv-remote-0.6.0`. Omitting `-PremoteMode` selects the hybrid. The two apps can coexist and keep separate device pairings and preferences.

| Mode | Command | Debug APK |
| --- | --- | --- |
| PC and TV | `./gradlew :app:assembleDebug -PremoteMode=hybrid` | `app/build/outputs/apk/debug/app-debug.apk` |
| TV only | `./gradlew :app:assembleDebug -PremoteMode=tv` | `app/build/tv/outputs/apk/debug/app-debug.apk` |

For a direct SDK build from the repository root, run `tools/build-android-local.sh hybrid` or `tools/build-android-local.sh tv`. After building both, run `python3 tools/check-android-modes.py` to verify the APK contents. Run `android/keyboard/checks/robolectric/run.sh --fetch --tv` for the TV launcher and session tests or replace `--tv` with `--remote` for hybrid tests.

## TV Remote

**Ultimate TV Remote** (`eu.pulzargames.remote.tv`) opens directly into the TV controls. The first launch offers TV discovery and manual IP entry. This build uses `src/tv` and the shared classes listed in `tv-sources.txt`. It excludes the PC transport, keyboard service, QR scanner, and camera and Bluetooth permissions.

**Ultimate PC Remote** (`eu.pulzargames.remote`) is the hybrid. Tap the top-left TV icon to control an LG webOS or Samsung Tizen TV on your local network. With both a PC and TV connected, tap for quick controls or hold for the full remote.

Both apps can route hardware volume keys to the TV. See [TV setup, controls and limitations](../../docs/TV.md). The PC instructions below apply to the hybrid.

## Connect a Windows PC

1. On Windows, start the host on the LAN or VPN interface. For Bluetooth, bond the phone and PC in their system settings and enable the Windows Bluetooth listener.
2. Choose **Start listening** and **Pair with QR**. On Android, open the top-right menu, choose **Scan PC QR code** and grant camera access. The phone reads the PC address, port and key fingerprint directly from the QR code. Scanning runs locally. No photos are saved.
3. Compare the three groups of the phone code on both screens. If they match, check **The phone codes match** on Windows and choose **Approve** within 90 seconds. Deny unexpected requests. For an expired or cancelled code, reopen **Pair with QR**.
4. The menu icon turns mint when connected. The app reconnects to the last successful paired server on launch. Use **Menu → Paired servers** to switch PCs or **Connect** to specify an address manually. If the host identity changed, verify it before using **Forget PC identity** and pairing again. To revoke access, remove the phone on Windows.

**Pair without a camera** using **Pair with PIN** on Windows. In the Android menu enter the PC address and port (default 47381) or choose a bonded Bluetooth PC. Tap **Connect**. Compare every PC fingerprint group. Cancel if any differs. If all match, tap **Fingerprints match** and enter the displayed eight-digit PIN on Windows.

**Saved connections** get up to three attempts per sequence. **Stop connection attempts** cancels retries. A successful primary connection becomes the next automatic target. TCP and Bluetooth endpoints can appear separately. If the address retained by an older version was untrusted, choose the desired paired server once. Pairing codes are never replayed.

**Bluetooth backup** can be added during a manual connection. Enter the TCP address, then choose the same PC under **Add a Bluetooth backup**. To remove an optional backup from the form, tap its address. Android requests Nearby Devices permission only for Bluetooth. Switching apps or leaving for keyboard setup closes the session. Returning after leaving an active session starts a new connection attempt.

## Sensitivity

Open the menu and scroll to **Sensitivity**. Use **Touchpad pointer**, **Air mouse** and **Two-finger scrolling** independently. Drag the horizontal slider or tap its percentage and enter any whole number from 25 through 300. Tap **Apply** or press **Done** on the keyboard. Cancelling leaves the previous setting intact. Each slider saves locally and has its own **Reset** to 100%. The pointer and scrolling gains apply to Android gestures. Native Windows touchpad contacts and absolute drawing coordinates bypass those two gains.

The thumb target grows from 54 to 108 dp where space permits. With **Aim with the phone’s top edge** on, the initial direction of the centre of the visible top edge sets the origin. Android fused orientation defines a ray through that edge. The controller projects changes onto a plane perpendicular to the initial direction. Rotating around that ray leaves the cursor still. The phone measures angles only. Sliding the entire phone sideways without pivoting it cannot move the cursor. Sensitivity, OS acceleration and optional pointer compensation affect cursor travel. Re-grip to re-centre. Turning this option off or lacking a rotation vector selects gyro tilt with the horizontal polarity reversed from dev.5.

### Air mouse button

Tap and release within half a second for an immediate left click at the current Windows cursor. Relative mouse movement pauses for 500 ms from the initial press, even if you release sooner. The controller discards motion during this interval.

Keep holding to aim. At 500 ms, the first fresh sensor reading sets the reference. After one full second, slide your thumb to reposition the button while aiming. Earlier thumb movement does not shift the button. Lift to save its position. Releasing after aiming or dragging does not click. To click while aiming, tap the touchpad with a second finger. Gamepad **HOLD** and **ZERO** actions have no delay.

The initial corner follows **Left-handed thumb control**. A saved position scales with the available screen space and mirrors when you switch hands. The button moves clear of the keyboard, menu, pen, desktop preview and virtual controls. Temporary adjustments leave the saved position intact. **Menu → Touchpad and air mouse → Reset air mouse position** restores the original placement. The gamepad **HOLD** and **ZERO** buttons keep their own positions and actions.

### Air mouse direction

Open **Menu → Touchpad and air mouse → Invert vertical air mouse** on the Galaxy Fold. The active line shows the screen, orientation and inversion state used for mouse movement. The matching switch is highlighted. Tip the top edge up while holding the pointer button. If the cursor moves down, flip the highlighted switch. This affects both aiming and tilt. Horizontal movement and touchpad gestures are independent. If the button reads **HOLD** or **ZERO**, adjust the gamepad profile under **Gyro profiles** instead.

| Screen | Portrait inversion | Landscape inversion |
| --- | --- | --- |
| Cover | Off | On |
| Inner | On, or the previous portrait preference | Off |

Upgrades preserve the four settings. **Restore cover defaults** sets the two cover switches to the values above. It leaves the inner switches and screen selection unchanged.

**Air mouse screen** defaults to **Automatic**. Select **Cover screen** or **Inner screen** to override panel detection. The override stays in effect across folds and restarts. The app still selects portrait or landscape automatically. Return to **Automatic** to follow the physical screen again.

For Samsung Fold models with the `SM-F9` prefix, automatic detection uses the physical display dimensions so opening the keyboard or resizing the app cannot change the panel selection. The Fold8 cover measures 1972 × 1248 pixels and the inner display measures 2448 × 1848 pixels in [Samsung’s comparison](https://www.samsung.com/de/support/mobile-devices/what-is-the-difference-between-the-galaxy-z-fold8-ultra-and-z-fold8/). Their long-to-short edge ratios are about 1.58 and 1.32. The controller now classifies a ratio of at least 1.5 as the cover. Changing screen or orientation while aiming sets a fresh reference at the current cursor position.

Other phones retain the previous vertical direction in both orientations. Their portrait and landscape switches are separate.

## Controls

| Gesture | Default action |
| --- | --- |
| Move one finger | Move the mouse |
| Tap once, twice | Click, double-click |
| Hold for a haptic pulse, move, lift | Drag and release |
| Tap two or three fingers | Right or middle click |
| Slide two fingers | Horizontal or vertical scroll |
| Tap the pointer button | Left-click at the cursor |
| Hold the pointer button for 500 ms and rotate the phone | Aim with the gyroscope |
| Hold the pointer button for one second, slide and lift | Move it and save the position |
| Tap the bottom keyboard button | Show or hide the current Android keyboard |
| Long-press the keyboard button | Choose an enabled keyboard |

The menu adjusts handedness, gyro gain, pointer gain, scrolling, long-press drag and tap assignments. **Windows Precision Touchpad** forwards up to five contacts and lets Windows interpret gestures. On systems without the requisite API the host falls back to basic mouse control. Leave it off for customized Android gestures.

## Drawing and screen sharing

Use **Menu → Screen preview, FPS and margins** in any mode. **Show preview on touchpad** is off by default. Turn it on and tap **Apply** to see a live background while retaining relative pointing, clicks, scrolling and drag. A stalled preview leaves the touchpad usable. **Preview margin** adjusts all three modes from 0–25% per side, starting at 5%. At zero, the picture fits the full usable area. Different aspect ratios still leave space on two sides. Floating controls can overlap the image at small margins. Live status reports the capture backend, encoding, resolution and measured throughput once frames arrive. Set 5–120 fps and a maximum long edge from 512 to 2048 pixels. The selected cap applies to the source crop regardless of phone orientation. JPEG is capped at 15 fps. Enabling **GDI compatibility** on Windows selects JPEG and bypasses Windows Graphics Capture. [Coexistence test](../../docs/DRAWING.md)

On Windows turn on **Share screen** and choose the monitor you want to control. For Apollo's virtual display, choose it by name after the stream starts or follow the Windows primary display. Use **JPEG (default)** or **FFmpeg (CPU)** to reserve the hardware encoder for Sunshine or Apollo. For software video select H.264 or HEVC on the phone and follow the [Windows setup](../../docs/DRAWING.md#software-video-on-windows). The Android touchpad, keyboard and air mouse work without a screen preview. Use the regular touchpad for general navigation.

Open the Android menu and choose **Drawing and handwriting**. Draw with a finger or stylus. Pinch with two fingers to zoom up to 16×. Slide both fingers in the same direction to pan at the current zoom. The gesture stays local while **Use two fingers to zoom and pan** is enabled. Windows crops the selected display before scaling the preview, so a zoomed region can recover source detail. Turn off local zoom to pass multiple fingers through to Windows. **Windows touchscreen** is a separate absolute mode that forwards up to ten contacts.

Tap the **floating pen at the upper left** while drawing. The pen effect appears on the phone immediately and follows the same absolute positions as the Windows contacts. It stays aligned to display coordinates when you zoom, pan or rotate the phone. It cannot track the contents of a document if you scroll or move the window on the PC.

| Palette control | Effect |
| --- | --- |
| Pen, Marker, Dashed | Choose a solid round stroke, a translucent square marker or a dashed line. |
| Color and Width | Pick one of eight colors and set a width from 1 to 24 dp. The sample shows the brush on dark and light backgrounds. |
| Fade | After lifting your finger or stylus, wait 0–10 seconds, then fade over 0.2–5 seconds. Defaults are 0.6 seconds and 1.2 seconds. |
| Keep | Keep completed marks in memory for the current drawing session. Older marks in long sessions are flattened to an ink-only image up to 2048 pixels per side. |
| Off | Stop generating new local strokes. Absolute touches still go to Windows. |
| Clear all local ink | Erase all local strokes in one tap. The document on the PC is unaffected. |
| Reset zoom | Return to the full shared display. |
| Preview settings | Adjust the video preview independently from the local pen. |

Brush settings are saved on the phone. Changes affect new strokes. Leaving Drawing or disconnecting discards the in-memory ink. Set your actual brush in the Windows app. It receives ordinary touch contacts with pressure where available, without pen tilt, hover, eraser commands or local brush metadata.

If sharing becomes unavailable or the preview stalls for 1.5 seconds, the app cancels held screen contacts and blocks new absolute touches until fresh frames arrive. A display change resets the viewport, cancels the current contact and requests a fresh preview. The input connection stays open. Completed marks in Keep mode survive these changes in normalized coordinates, so clear the overlay when switching to an unrelated monitor. The Android window excludes screenshots and recent-task previews.

## Keyboard and gamepad

Enable **Keyboard hints** in the Windows desktop app. **Follow Windows text focus** defaults on in Android. Try File Explorer search, dismiss the keyboard, then click the field again. A new click can re-offer a keyboard. A negative hint dismisses only a keyboard requested by a hint. Windows skips recognized password and read-only fields. Some applications report insufficient focus metadata. Use the keyboard button for manual control.

**Send text while composing** displays the changes Android exposes immediately. Corrections replace only the changed word suffix using Backspace. Enter sends Windows Return down and up, including for IME actions. The PC field and its selection remain private. To bound correction traffic, at most 64 Unicode code points of a single uncommitted draft are mirrored. Anything past that limit or a line break or tab waits for commit. Tapping the remote elsewhere retires a live correction so it cannot erase text in a different field.

A keyboard may keep candidates private until selection. Windows editors differ in how they delete combined symbols. Finish any composition before moving the caret. Turn live sending off for commit-only text when using complex IMEs or editors that handle Backspace differently. The included keyboard also has a Raw mode. Use only a trusted keyboard.

**Virtual gamepad on touchpad** adds two analog sticks, an eight-way D-pad, A/B/X/Y, LB/RB, LT/RT, LS/RS, View and Menu. Drag a trigger downward to ease it off. A control owns the finger that pressed it. Empty space remains a touchpad until a gamepad control is pressed. A gamepad press cancels ordinary touchpad and air mouse input. Gamepad gyro stays active. Lift and start a fresh touch to resume. The keyboard button stays above the overlay. Opening the keyboard releases all virtual controls. After dismissal the controls wait for fresh touches. The gamepad is hidden in touchscreen and drawing modes.

**Gyro profiles** offers eight presets and an editor. Enable the overlay, choose **Steering wheel** and tap **Apply**. Close the menu and tap **ZERO** at your neutral position. To control triggers, aim with a stick or use motion as a mouse, see the [profile guide](../../docs/GYRO.md). All players can mix motion with their own Xbox controls. Mouse motion follows desktop ownership.

On Windows dev.7 or later select **Gamepad output → Xbox 360 (ViGEmBus)** before starting the listener. Each of up to four phones can use an independent [Xbox 360 controller](../../windows/Package/README.md) when slots are available. The **Owner** in Windows has exclusive desktop inputs and screen preview. Other phones can still play. The role is shown on Windows. The overlay takes priority over forwarding a physical device. Turn the overlay off to restore the saved hardware preference.

**Forward a connected gamepad** accepts one USB or Bluetooth game controller connected to Android. Enable controller input on the host as well. Left and right sticks, triggers, D-pad, face buttons, stick clicks, shoulders, Start and Select are mapped. Device-specific layouts can differ.

**Mix phone gyro into connected gamepad** adds the selected profile to the forwarded pad. This is off by default. With the virtual overlay off, enable forwarding, turn on mixing and choose a profile under **Gyro profiles**. Close the menu and press a controller button or move a stick. The air mouse button now shows **ZERO** or **HOLD**. The phone supplies the motion, so a controller without a gyroscope also works. [Bluetooth and USB setup](../../docs/GYRO.md#bluetooth-or-usb-gamepad)

## Verification

Run `android/app/checks/run.sh` with JDK 17+ and `ANDROID_HOME` pointing to an SDK with Android platform 36. This JVM check exercises 10,000 crop/zoom transforms, 20,000 motion samples, 276 valid sensitivity settings, invalid input and 104 distinct virtual keys. Local ink checks cover fade timing, clear, cancellation, ten simultaneous contacts and 1,000 positions through zoom, pan and rotation. It does not exercise Android services, rendering or a Windows session.

For a hardware smoke test, use an ordinary, unelevated Windows editor and an empty drawing canvas.

- Verify rejection on PIN mismatch, reconnect after a valid pairing, and identity mismatch handling after host key rotation.
- Commit `Ää Öö Åå € Çç Ëë 🙂` with both the default IME and the bundled keyboard. Test arrows, Home, End, Ctrl+A, both Enter keys, key release and keyboard hiding.
- On both phone orientations, check cursor direction and precision at low speed. Hold the gyro while clicking with another finger, then release.
- Check every display corner, zoom around an identifiable pixel, pan, draw, and interrupt sharing during a held stroke. Confirm the contact is released.
- While streaming with Sunshine or Apollo, draw on the phone with the preview limited to low FPS. Check that the local trail moves with your hand between frames, then fades after lift. Switch to Keep, draw a second color, zoom, reset zoom and clear local ink. Confirm the Windows drawing survives. Change desktop resolution and check that keyboard and relative input remain connected.
- Test Bluetooth and TCP individually. With both active, disconnect either path during a drag and verify a single release. Interrupt both and check host input release within the timeout.
- Unplug a gamepad with a trigger held. Test session exit with a held modifier. Verify both return to neutral.
