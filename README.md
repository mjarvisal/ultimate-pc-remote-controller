# Ultimate PC Remote

**Mobile 0.6.0 draft · Android 10+, iOS and iPadOS 17+ · Windows host 0.5.0**

[TV Remote](docs/TV.md) connects directly to supported LG webOS and Samsung Tizen TVs. Use it on its own or keep the PC connected and adjust the TV from the gamepad, touchpad or drawing screen. The mobile draft is available to repository collaborators in GitHub Releases. [iPhone and iPad setup](ios/README.md)

This branch builds two mobile apps. **TV only** opens directly into the LG and Samsung remote. **Hybrid** keeps the existing app ID and supports simultaneous PC and TV connections. [Choose a build on Android or iOS](docs/TV.md#choose-a-build).

Use your phone as a touchpad, air mouse, keyboard, gamepad or zoomable drawing surface for a signed-in Windows desktop. Connect over Wi-Fi, VPN or Bluetooth. [Set up a first connection](#connect-in-five-steps) on a trusted network.

## Published 0.5.0 downloads

| File | When to install it |
| --- | --- |
| [UltimateRemote-Windows-x64-0.5.0.zip](https://github.com/mjarvisal/ultimate-pc-remote-controller/releases/download/v0.5.0/UltimateRemote-Windows-x64-0.5.0.zip) | Extract the entire ZIP on your PC. Run **Desktop/UltimateRemote.exe**. The .NET runtime and optional relay are included. |
| [UltimateRemote-0.5.0.apk](https://github.com/mjarvisal/ultimate-pc-remote-controller/releases/download/v0.5.0/UltimateRemote-0.5.0.apk) | Install the controller on Android. It includes the optional PC Keyboard. You can also use your current keyboard. |
| [PCKeyboard-0.5.0.apk](https://github.com/mjarvisal/ultimate-pc-remote-controller/releases/download/v0.5.0/PCKeyboard-0.5.0.apk) | Install only if you want the standalone keyboard or already use it separately. |

**Upgrading from dev.13** — Exit the old host from the Windows tray and start the new one under the same Windows account. Install the matching APK over your existing app to preserve settings and pairings. The Windows binaries are unsigned. The APKs use the existing development certificate. See [verification and device checks](docs/VERIFY.md).

## What changed since dev.13

- **Automatic FFmpeg detection.** Enable **Share screen** and choose **Preview encoder → FFmpeg (CPU)**. The Windows host looks for a local installation, including WinGet. **Choose ffmpeg.exe** saves a manual override. **Auto-detect** clears it and searches again. [Setup and troubleshooting](docs/DRAWING.md#software-video-on-windows)
- **Software video.** A separate FFmpeg installation enables H.264 and HEVC at up to 30 fps without requesting a hardware encoder. JPEG remains the default and fallback.
- **Touchpad and drawing.** Under **Menu → Screen preview, FPS and margins**, turn on **Show preview on touchpad** for a live background with relative mouse control. It starts off. Set the margin from 0% to 25% per side, initially 5%. In drawing mode, pinch to zoom and slide two fingers together to pan.
- **Air mouse.** Tap to left-click. Motion pauses for the first 500 ms of each press. Keep holding to aim. After one second, slide the button and lift to save its position. Restore the original corner with **Menu → Touchpad and air mouse → Reset air mouse position**. [Button behavior](android/app/README.md#air-mouse-button)
- **Phone gyro with physical gamepads.** Pair a Bluetooth controller with Android or plug in a USB controller. Turn off **Virtual gamepad on touchpad**, then enable **Forward a connected gamepad** and **Mix phone gyro into connected gamepad**. Try **Precision aim on LT** or **Steering wheel**. [Setup and calibration](docs/GYRO.md#bluetooth-or-usb-gamepad)

## Galaxy Fold8 cover screen

The dev.12 detector mistook the Fold8 cover for the inner panel, so the cover switches had no effect.

Open **Menu → Touchpad and air mouse → Invert vertical air mouse**. With the phone closed, the active line should read **Cover screen** and highlight the matching orientation. If you changed the switches while testing dev.12, tap **Restore cover defaults**. This leaves the inner screen settings alone. If detection is wrong, choose **Air mouse screen → Cover screen**. Select **Automatic** to follow folding again. See [air mouse settings](android/app/README.md#air-mouse-direction).

## Startup and reconnect

1. Exit the old host and extract the full Windows ZIP to a permanent folder. Run **Desktop/UltimateRemote.exe** normally under the same Windows account. Remove any older startup shortcut or scheduled task to avoid duplicate launches.
2. Select the address, port and input settings. Click **Start listening**, then enable **Start with Windows** and optionally **Start minimized to tray**. Leave **Restore previous configuration** checked to resume listening at sign-in. If the saved address is unavailable, the host waits up to one minute before showing the window. Pairing stays closed until you open it.
3. On Android, open **Menu → Paired servers** to switch PCs. The last successful primary connection becomes the automatic target. Each saved connection gets up to three attempts. **Disconnect** or **Stop connection attempts** cancels retries. The app releases inputs when backgrounded. Bluetooth and TCP addresses may appear separately. If the old saved address was untrusted, select a paired server once. Automatic retries never replay pairing codes.

Closing or minimizing the Windows window hides it. Double-click the tray icon to reopen it. Right-click for connected phones, launch settings, **Restart server** or **Exit**. Choose **Stop listening** before exiting to launch stopped next time. Locking, disconnecting the Windows session or sleeping stops the listener. Restart it manually when you return.

**Restart after a crash** uses a second process to watch the server. An abnormal exit triggers a restart after five seconds. Recovery rearms after one stable minute. **Run as administrator (UAC)** applies on the next launch and permits paired phones to operate elevated programs. Windows may prompt at each sign-in. Keep it off for ordinary use. Declining UAC returns to standard mode. Test the setup locally before relying on unattended startup.

## PC Keyboard

If your selected keyboard is **PC Keyboard · Remote**, install the updated **Ultimate Remote** APK over the previous version. The standalone **PC Keyboard** APK is only for a separate installation.

**Compact, Split and PC** show a number row directly above the letters. Shift and AltGr follow the selected language. On Finnish, Shift+1 gives `!` and AltGr+2 gives `@`. If the visible keys cannot type `?` or `!` with any of the available character modifiers, a dedicated key appears beside Space. Hold a key with a small digit to enter that digit in text mode. See the [keyboard guide](android/keyboard/README.md#numbers-and-punctuation).

**Vibrate on keypress** starts enabled for both new installs and upgrades. To change it, open **Menu → Set up the included PC keyboard** in Ultimate Remote or open the standalone **PC Keyboard** app. The keyboard requests a short pulse for each key you touch, including simultaneous presses. Holding a key to repeat it gives one pulse. Android controls whether and how strongly the phone vibrates.

The keyboard keeps the keys above the Android keyboard switcher, hide button and gesture handle. Keep your preferred Samsung One UI settings. Try the test field in keyboard setup, then tap Home, the arrows and End. See [keyboard testing](docs/VERIFY.md#dev10-verification).

## Multiple players on Windows

Paired phones keep their credentials. New devices start at priority 0.

1. For Xbox output, use an existing [ViGEmBus](https://github.com/nefarius/ViGEmBus/releases/tag/v1.22.0) installation on the Windows machine running the game. The driver is [retired](https://docs.nefarius.at/projects/ViGEm/End-of-Life/). The desktop app includes its client library and makes no driver or Sunshine/Apollo configuration changes.
2. Select **Gamepad output → Xbox 360 (ViGEmBus)**, then **Start listening**. Connect up to four phones. Pair each new phone separately. The Windows host requests one Xbox 360 device per connected phone, even before the game launches. Xbox mode never converts controller reports to keyboard events.
3. On each phone choose **Touchpad** and enable **Virtual gamepad on touchpad**, or forward an attached gamepad. Verify each phone in **Paired devices** and in Windows with `joy.cpl`. Physical gamepads and streaming sessions share the four XInput slots. Check for driver or slot errors before starting a game.
4. Select a paired phone, enter **Desktop priority (0–100)** and choose **Apply priority**. Higher values win. At equal priority the earliest connected phone wins. The current **Owner** gets the mouse, gyro mouse, keyboard, touch, drawing and preview. Other phones retain their own Xbox inputs. Changing owners releases the old desktop holds. An owner's disconnect or three-second silent timeout hands control to the next eligible phone.

Only pair trusted phones. Any paired phone can become the desktop owner when higher-priority peers leave. A separate application like Steam may also map a gamepad to desktop actions. Review those bindings if you need strict desktop separation.

See [gamepad setup and tests](windows/Package/README.md) for controller mapping, driver details and limitations.

## Android controller

**To drive**, select Touchpad and enable **Virtual gamepad on touchpad**. Open **Gyro profiles → Steering wheel → Apply**. Hold the phone in landscape and tap **ZERO**. Rotate it like a steering wheel. Touch and tilt add together. Choose **Steering wheel + pedals** to also control the triggers with pitch. All players can use motion on their own Xbox controller. Gyro mouse follows desktop priority.

See [motion profiles and editor](docs/GYRO.md) for all eight presets, exact sensitivity settings, dead zones, activation controls and custom mappings.

![Android gamepad with steering and throttle](docs/screens/steering.png)

Start listening in the Windows desktop app and choose **Connect** on Android.

| To try | Settings and behavior |
| --- | --- |
| Type into a Windows search box | Check **Keyboard hints** on Windows. Android **Follow Windows text focus** and **Send text while composing** default on. The host checks for focused editors including nested search controls. Tap the keyboard manually if the app exposes no usable signal. |
| Air mouse | Tap the pointer button to left-click. Hold one second before sliding it to reposition. Aim the top edge of the display at your cursor, hold the button and pivot the phone. Release to re-centre your hand. A new hold starts from the current cursor. Turn **Aim with the phone’s top edge** off to use tilt controls with the horizontal direction reversed from dev.5. |
| Virtual controller | Choose **Xbox 360 (ViGEmBus)** before starting the Windows listener. On Android select **Touchpad** and enable **Virtual gamepad on touchpad**. Uncovered space works as a touchpad. Pressing a gamepad control cancels touchpad gestures and ordinary air-mouse aiming. Gamepad motion stays active. Opening the keyboard releases all virtual controls until it closes. [Gamepad mappings](windows/Package/README.md) |
| Preview tuning | In any mode open **Menu → Screen preview, FPS and margins**. Set the margin, frame rate and maximum long edge. To investigate a border during Moonlight streaming, toggle **GDI compatibility** on Windows with **Share screen** enabled. |

## Choose your second keyboard layout

Open **PC Keyboard → Alternate layout → Change**. In the controller, open **Menu → Set up the included PC keyboard** to reach these options. Search by language, native name, region or code. US English stays fixed. Finnish is the initial alternative. The two apps remember their choices independently.

While typing, tap the current language key to switch between US and your choice. Hold it to pick and activate another layout without leaving the remote session. [Browse all 139 alternatives](docs/KEYBOARDS.md) or see the [typing guide](android/keyboard/README.md).

For a controller on dev.3 or earlier, keep the controller installed and use the standalone keyboard for Unicode input. If you have the original dev.1 standalone keyboard, remove that keyboard package first. Replacing a pre-dev.4 controller itself requires uninstalling it because of the change of signing certificate. This clears settings and pairing. Revoke its old Windows pairing and pair again.

## Connect in five steps

1. Extract the entire Windows ZIP onto a Windows 11 x64 PC, build 22621 or later. Run **Desktop/UltimateRemote.exe** as your regular user. The desktop app includes its .NET runtime. Leave **Use service relay** off for the first connection.
2. Select your LAN or VPN interface and TCP port **47381**. Enable **Share screen** for preview and drawing or **Keyboard hints** for automatic keyboard prompts if needed. Choose **Start listening**. Limit inbound access to trusted peers on the intended network. Keep the listener off the public internet.
3. Install **Ultimate PC Remote** on Android 10 or later. The included keyboard is optional. To try it, open the top-right menu, select **Set up the included PC keyboard**, and follow the Android enable and select prompts before connecting. The standalone keyboard APK is for a separate installation. The controller also accepts the phone's existing IME.
4. Choose **Pair with QR** on Windows. On Android open the top-right menu and tap **Scan PC QR code**. Allow camera access and scan the code on the PC. Compare the three groups of the phone code on both screens. Only if they match, check **The phone codes match** and select **Approve** on Windows. Finish within 90 seconds. Deny any unexpected request.
5. Check the mint menu icon and use the touchpad. Tap for a click, hold to drag, move two fingers to scroll and tap two fingers to right-click. Hold the side button to aim with the gyroscope. Tap the keyboard button to type, or hold it to choose another enabled keyboard. Switch handedness in the menu.

For later connections use **Start listening** and **Connect**. Adding another phone pauses shared desktop input and preview during approval. Xbox controllers stay active. Leaving the Android activity ends the connection. Stop the listener on the PC to disconnect immediately. Select a paired device and choose **Revoke** to remove trust.

**Manual pairing** works without a camera and supports Bluetooth. Choose **Pair with PIN** on Windows, enter the PC address and port or choose a bonded PC on Android, then tap **Connect**. Compare all six groups of the PC fingerprint. If they match, tap **Fingerprints match** on Android and enter the phone's eight digits in the Windows approval dialog. Cancel on any mismatch.

## Draw while streaming with Sunshine or Apollo

Enable **Share screen** in the Windows desktop app. Follow the primary display or select a specific physical or virtual monitor. Start with **JPEG (default)** or **FFmpeg (CPU)** to keep the hardware encoder available for Moonlight. The controller starts with a 10 fps preview limit, a 1280-pixel maximum edge and a 4 Mbps target. A display change cancels active screen contacts and refreshes the preview while preserving the input connection.

Choose **Drawing and handwriting** on Android and tap the floating pen in the upper left. Set the local stroke, color and width. Select **Keep**, **Fade** or **Off**. **Clear all local ink** affects the phone only. Set the Windows brush separately in the drawing application. Under **Preview settings** check the actual format and adjust preview limits.

See the [coexistence requirements, drawing controls and hardware test plan](docs/DRAWING.md).

## Adjust sensitivity

Open the Android menu and scroll to **Sensitivity**. Drag a slider or tap its percentage, type a whole number from **25** to **300** and tap **Apply**. For example, entering **125** sets the gain to 1.25 times the default. **Touchpad pointer**, **Air mouse** and **Two-finger scrolling** save independently. Each **Reset** returns just that setting to **100%**. Leave **Windows Precision Touchpad** off to use the Android pointer and scroll gains. Absolute drawing coordinates are unaffected.

## QR pairing details

The PC generates a single-use code for its listening address on your LAN or VPN. The phone decodes it locally. Only use the code on your own PC and keep it private. If it expires, check the clocks and open a fresh code. The optional service requires the relay's external address and port. The PC must be reachable over the network. The code does not change firewall settings.

## First tests

| Try | What to check |
| --- | --- |
| Type in Notepad | Try Ää Öö Åå € Çç Ëë 🙂, Ctrl+A, Home and End. Tap US to switch to FI. Hold AltGr and check that E and M change to € and µ. Press them, release AltGr and verify both symbols in the document. |
| Use the large Android display | Select Split or PC. PC + Pad puts the numpad alongside the keyboard at 720 dp and wider. On narrower displays, Pad switches layers. |
| Draw on a blank canvas | Enable display sharing before listening. Choose Drawing and handwriting. Pinch locally to zoom, then draw with a finger or stylus. Use the regular pad for general navigation. |
| Try a VPN | Use the PC's reachable interface address. The app performs no LAN discovery or internet rendezvous. Pair a new endpoint explicitly. |
| Test Bluetooth | Bond the devices in OS settings, enable the PC Bluetooth listener, and choose a paired PC in the Android menu. For dual paths select the TCP address and add the same PC as the Bluetooth backup. Wait until both are active before disabling one. |
| Test timeout | In a disposable editor, interrupt both paths while a key is held. An orderly disconnect should release immediately. A silent link expires after three seconds plus OS scheduling time. |

## Boundaries of this build

- A paired phone can control the unlocked desktop with the signed-in user's privileges. Trust only devices you control. The portable Windows binaries have no publisher signature. The APKs use a temporary development certificate. Rebuilding with a different certificate requires uninstalling the old test app and pairing again. Revoke its old Windows entry.
- Input and approval run in the interactive desktop. Elevated programs require the administrator option. UAC prompts, the lock screen, protected video and some games remain outside its reliable reach. The optional service only forwards encrypted TCP traffic. Do not install it for a basic test.
- The preview uses Windows Graphics Capture with a GDI fallback, region cropping and up to 2048 pixels per edge over TCP. Bluetooth uses compact JPEG up to 512 pixels per edge. Video needs a compatible Android hardware decoder. Windows can use FFmpeg on the CPU or Media Foundation with compatible drivers and media components. JPEG remains available. High frame rates, HDR fidelity and coexistence on actual hardware are unverified. Absolute drawing uses Windows touch injection.
- Gamepad forwarding uses either the touch overlay or one controller attached to Android. The Xbox 360 option requires an installed ViGEmBus driver. The separate Windows injection option may use a keyboard fallback for the desktop owner. Live Windows and Steam detection still require on-device verification.
- Native Precision Touchpad support depends on the Windows build. The default pad uses Android gestures. Keyboard hints require Windows opt-in and depend on focus metadata supplied by the app. A saved Android opt-out takes precedence.
- The Windows and Android keys stay in the OS key stores. The application stores device labels, public-key fingerprints and settings locally. A paired desktop may show private information on the phone. A selected keyboard can see what you type. Prefer a trusted IME.
- This is a prototype for personal input. No safety certification, independent security audit or production deployment validation has been performed.

## Project guide

- [Protocol, fault handling and limits](docs/PROTOCOL.md)
- [Builds, test coverage and device checks](docs/VERIFY.md)
- [Android controller](android/app/README.md) and [keyboard](android/keyboard/README.md)
- [Desktop host](windows/Desktop/README.md), [optional service](windows/Service/README.md) and [gamepad options](windows/Package/README.md)
