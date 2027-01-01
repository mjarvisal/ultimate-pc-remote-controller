# Gaming inputs

## Xbox 360 output

The portable desktop app can use the installed ViGEmBus driver directly. [Apollo](https://github.com/ClassicOldSong/Apollo/blob/master/src/platform/windows/input.cpp) uses this driver for Xbox 360 emulation. [Sunshine](https://docs.lizardbyte.dev/projects/sunshine/v2026.1206.211850/md_docs_2getting__started.html) supports it alongside a separate Virtual HID Broker option. Having a streaming server installed does not guarantee ViGEmBus is present.

- If ViGEmBus already works on the game PC or VM, retain that installation. Otherwise review the [end-of-life notice](https://docs.nefarius.at/projects/ViGEm/End-of-Life/) and [official archived setup 1.22.0](https://github.com/nefarius/ViGEmBus/releases/tag/v1.22.0). Consider the implications of using an unmaintained driver before installing it. The remote includes the client library only.
- Set **Gamepad output → Xbox 360 (ViGEmBus)**, start listening and connect your phones. Each authenticated phone gets an independent virtual device when capacity permits. Check the per-phone status for a missing driver or unavailable slot. Correct the issue and reconnect the affected phone. The rest of the remote stays usable. No keyboard mapping runs in Xbox mode.
- On Android dev.6 or dev.7 enable **Virtual gamepad on touchpad** in Touchpad mode, or use **Forward a connected gamepad**. Both send the same button mask, two sticks with positive Y up and independent analog triggers. The virtual overlay takes precedence over forwarding a USB or Bluetooth pad. Hide the phone keyboard to resume using the overlay. Android dev.7 adds [gyro profiles](../../docs/GYRO.md). Motion mapped to sticks and triggers works independently on each Xbox controller. Motion mapped to the mouse requires desktop ownership.
- Windows [XInput](https://learn.microsoft.com/en-us/windows/win32/xinput/getting-started-with-xinput) has four slots shared with other controllers. One existing XInput device can leave room for three phones. A Moonlight session can keep its own devices. This host never takes over their targets. Slot detection is best effort. Windows and games decide the order. The priority number controls the shared desktop independently of player order.
- [Steam Input](https://partner.steamgames.com/doc/features/steam_controller/device/x360_controller) supports Xbox 360 controllers. The game must support the desired number of local players. Desktop mappings in Steam or a third-party remapper can turn any controller into a mouse or keyboard. Disable such mappings if only the desktop owner should produce those actions. Rumble forwarding to Android is outside this build.

## Verify the controllers

1. Run `joy.cpl` before connecting phones and note existing devices. Connect one phone at a time. Check that the device count increases by one each time. Adding the Bluetooth backup for the same phone should leave the count unchanged.
2. Open Properties for each new pad. Test both sticks, buttons and triggers. Verify the other phones leave its controls idle. Test the two independent triggers in an XInput-aware game. Open Steam's controller settings and confirm recognition before launching the game.
3. Hold a stick on one phone and a desktop modifier on another. Change desktop priority on the PC. The modifier should release and the stick should continue to work. Disconnect only the newly elected desktop owner. Verify that only its controller disappears.
4. Repeat with Moonlight active. If there are insufficient slots, disconnect unused controllers or disable unused controller forwarding in your streaming software. Reconnect any affected phone. Do not remove a working driver to test failure handling.

## Optional Windows injection and keyboard fallback

The **Windows injection + key fallback** option works only for the current desktop owner. On the first controller report, the host requests the Windows virtual gamepad API. If it is unavailable the desktop status reports keyboard mapping. Assume this fallback for the unsigned portable build. It discards analog precision, including trigger travel.

| Android controller | Keyboard fallback |
| --- | --- |
| Left stick | W, A, S, D |
| Right stick or D-pad | Arrow keys |
| A, B, X, Y | Space, C, R, F |
| Left, right shoulder | Q, E |
| Left, right trigger | Z, X |
| Left, right stick click | Left Shift, left Ctrl |
| Menu, View | Esc, Tab |

The host uses a 0.4 stick threshold and 0.5 trigger threshold. Test a controller in an ordinary editor first. Some games ignore synthetic inputs. Avoid simultaneous gamepad and manual holds on the same fallback key because both sources share one Windows key state.

## Optional developer packaging

Microsoft documents the restricted `inputInjectionBrokered` capability for [InputInjector](https://learn.microsoft.com/uwp/api/windows.ui.input.preview.injection.inputinjector). The source includes an experimental MSIX manifest and packaging helper that declare this capability and desktop full trust. They require a Windows 11 SDK, .NET 10 SDK and an existing trusted code-signing certificate in the current user's store. Run the command from a developer PowerShell with MakeAppx.exe and SignTool.exe on PATH. Supply your own certificate thumbprint.

```powershell
.\windows\Package\Build-Package.ps1 -Thumbprint 'YOUR_40_HEX_DIGIT_THUMBPRINT'
```

The script packages the desktop and signs and verifies the MSIX. It does not install anything, modify certificate trust or obtain restricted capability approval. The packaged path has not been run on Windows. Package permissions and Windows version determine whether it works. Keep the optional Windows service separate.

Test the virtual controller in Windows game controller settings, Steam controller settings, and each target game before relying on it. [Steam Input](https://partner.steamgames.com/doc/features/steam_controller/device) can remap recognized controllers. Hardware, input protocols and title support determine what appears. No game-specific integration or kernel driver is included. This build makes no universal compatibility claim.
