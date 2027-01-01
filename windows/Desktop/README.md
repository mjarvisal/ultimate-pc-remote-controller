# Windows desktop agent

[Download the Windows x64 ZIP for 0.5.0](https://github.com/mjarvisal/ultimate-pc-remote-controller/releases/download/v0.5.0/UltimateRemote-Windows-x64-0.5.0.zip). Extract the entire archive and open **Desktop/UltimateRemote.exe** on Windows 11 build 22621 or later. It runs in the signed-in user’s desktop session. The ZIP includes the .NET runtime and a separate optional relay.

## First connection

1. Open **UltimateRemote.exe** as a standard user. Select the local Wi-Fi, Ethernet or VPN address. For the [optional Windows service](../Service/README.md), select **Use service relay**. This switches to the local endpoint 127.0.0.1 on port 47382. The direct TCP default is 47381. Limit inbound firewall access to your trusted network or VPN.
2. Select any optional features before starting. Bluetooth requires a compatible radio and system-level pairing. Screen sharing includes visible content on the display selected under **Share screen**. You can change the target while connected. Keyboard hints report whether an editable, non-password control appears focused. Choose **Xbox 360 (ViGEmBus)** for independent gamepads or **Off** to disable them. The separate injection and key fallback option may generate keyboard events for the desktop owner.
3. Choose **Start listening**, then **Pair with QR**. Opening pairing pauses shared desktop input and preview. Existing Xbox gamepads remain active. With the optional service, select the relay's actual network address and external port. Scan the code from the Android app using **Scan PC QR code**. Compare the complete phone code on both screens. If it matches, check **The phone codes match** and choose **Approve**. Deny any unexpected request. The QR code is single-use and expires after 90 seconds.
4. For Bluetooth or a phone without camera access, choose **Pair with PIN** instead. Connect manually on Android and compare every group of the PC fingerprint. If the fingerprints differ, choose **Deny**. If they match and you initiated the connection, enter the eight digits shown by Android on the PC and choose **Approve**.
5. Select an entry under **Paired devices** to change its priority or revoke only that device. **Stop listening** disconnects clients and allows you to adjust permissions. A screen lock, user switch or sleep can stop the listener. Restart it explicitly when ready. Display reconfiguration only invalidates the preview and absolute contacts.

A paired controller can operate the current desktop. Only pair devices you control. Keep the phone locked when you leave it unattended. Screen sharing and automatic keyboard hints are off by default. Local settings apply to all accepted clients while the listener is running.

## Startup and tray

After starting the listener, select **Start with Windows** and optionally **Start minimized to tray**. Leave **Restore previous configuration** checked to resume the listener at sign-in. **Stop listening** before exiting if you prefer the next launch to start idle. Pairing requires an explicit action.

Closing the window keeps the agent running in the tray. Double-click its icon to reopen the window or right-click and choose **Exit** to stop the process. See the [startup guide](../../README.md#startup-and-reconnect) for crash recovery and administrator mode.

## Desktop priority

Pair up to four connected phones. Select a phone, set **Desktop priority (0–100)** and click **Apply priority**. Higher values win immediately. Ties favor the earliest active connection. The priority is saved against the full public-key fingerprint. Existing approvals begin at 0. Revoking removes the priority and disconnects only that phone.

**Owner** has mouse, keyboard, gyro mouse, touchscreen, drawing and screen sharing. **Standby** retains its independent Xbox controller, including all gyro-to-stick and gyro-to-trigger mappings. **Paused** appears during local pairing or permission dialogs. The phone app currently shows connection status only, so check the Windows list for ownership. A lower-priority phone can take over when higher priorities disconnect. Authorize only trusted devices.

[Setup and test Xbox controllers](../Package/README.md) before launching a game.

## FFmpeg detection

Enable **Share screen**, leave **GDI compatibility** off and choose **Preview encoder → FFmpeg (CPU)**. The agent searches in the background and shows the source and resolved path. The default preview uses JPEG. Install FFmpeg separately for H.264 (libx264) or HEVC (libx265) at up to 30 fps. See [software video setup](../../docs/DRAWING.md#software-video-on-windows).

The first available local `ffmpeg.exe` wins in this order.

1. The file set with **Choose ffmpeg.exe**. **Restore previous configuration** restores that choice on the next launch.
2. WinGet aliases under `%LOCALAPPDATA%\Microsoft\WinGet\Links` and `%ProgramFiles%\WinGet\Links`.
3. Absolute directories in the desktop app’s PATH.
4. Gyan.FFmpeg and BtbN.FFmpeg package folders under `%LOCALAPPDATA%\Microsoft\WinGet\Packages` and `%ProgramFiles%\WinGet\Packages`, including versioned builds and their `bin` folders.
5. The folder containing `UltimateRemote.exe`, its `ffmpeg\bin` subfolder, `%ProgramFiles%\ffmpeg\bin` and `ffmpeg\bin` at the root of the Program Files drive.

**Auto-detect** removes a manual override and searches again. Use it after an installation or upgrade. If a saved file disappears, the next search checks the remaining locations. If nothing is found, the host uses JPEG. A custom installation outside these locations can be selected with **Choose ffmpeg.exe**.

Only use a trusted installation. Discovery checks the file name, location and executable header without launching candidates. It resolves local file links, skips directory junctions and excludes network and removable drives. It cannot verify the publisher or codecs. In administrator mode, review the path and use **Choose ffmpeg.exe** to approve the exact target for the current session. Until then the preview stays on JPEG.

## Windows behavior

- Mouse, key events and committed Unicode use [SendInput](https://learn.microsoft.com/windows/win32/api/winuser/nf-winuser-sendinput). Windows privilege isolation limits input to eligible applications. Applications that read hardware events directly may ignore synthetic input. Enabling **Run as administrator (UAC)** requests elevation at the next launch. The agent cannot switch to UAC, sign-in or other secure desktops.
- Choose the Windows primary display or pin a specific physical or virtual monitor. The app maps absolute coordinates to the selected display, including negative desktop origins. Removing a pinned monitor suspends preview. Display changes invalidate active absolute touch contacts. Held keys and relative input keep their existing connection.
- Windows Graphics Capture uses a D3D11 frame pool, GPU cropping and Direct2D downscaling. GDI serves as fallback. Check **GDI compatibility** while sharing to bypass Windows Graphics Capture and use JPEG up to 15 fps. This changes only the preview backend. **Hardware video** permits Media Foundation H.264 or HEVC and may compete with another game stream for a hardware encoder. See [drawing and coexistence](../../docs/DRAWING.md).
- [Touchscreen injection](https://learn.microsoft.com/windows/win32/api/winuser/nf-winuser-injecttouchinput) supports ten contacts, including pressure values when Android exposes them. It emits touch contacts. Apps restricted to active-pen events may require a separate pen backend.
- [Precision Touchpad](https://learn.microsoft.com/windows/win32/input-precisiontouchpad/precision-touchpad-guide) mode sends up to five fingers on an emulated 100 × 60 mm surface. Microsoft marks parts of this API as preliminary. The agent probes the installed OS and displays a fallback notice when unavailable. Fallback mode supports mouse motion, one- and two-finger taps and two-finger wheel scrolling. Advanced gestures depend on the Windows build, user settings and target app.
- A background worker checks [UI Automation focus](https://learn.microsoft.com/dotnet/api/system.windows.automation.automationelement.focusedelement) every 175 ms when enabled and connected. It considers nested search controls and checks native Edit and RichEdit caret ownership as a fallback. Only an eligibility bit goes to the phone. A new remote click can offer the keyboard again. Turn **Keyboard hints** on or off during the session. Provider support varies. The user can always request the keyboard manually.
- A service can relay transport traffic. Keep input, screen capture, focus checks and approval prompts in the user's session. [Session 0 isolation](https://learn.microsoft.com/windows/win32/services/interactive-services) prevents a service from acting as the interactive agent.

## Verification

Run the following commands at the repository root with .NET 10 SDK installed.

```powershell
dotnet run --project windows/Desktop.Tests
dotnet publish windows/Desktop/UltimateRemote.csproj -c Release -r win-x64 --self-contained true
```

The portable tests check x64 structure sizes and offsets, Unicode including supplementary characters, virtual-key flags, invalid arguments, viewport geometry and FFmpeg discovery in temporary installation folders. They do not execute Win32 APIs. Use a disposable document during a real-device test.

1. With sharing disabled, verify that a preview request is denied. Enable sharing and check that the existing input session stays connected.
2. In Notepad, try Finnish, Albanian, combining accents, emoji, Ctrl+A, arrows, both Enter keys and the numpad. Evaluate the installed keyboard layout with both Num Lock settings.
3. Hold a modifier or mouse button, then cut all active links. Verify release and the three-second watchdog. Repeat with a single path interrupted while redundancy is active.
4. In a touch-enabled app test two-finger pan and zoom, a stationary hold, and cancellation mid-gesture. Check all four corners after zooming, including at a non-100% Windows display scale.
5. Try a password box and a regular text box in a UI Automation-aware app. Confirm no hint appears for a password field. Test lock, sleep, display rotation and revocation separately.
