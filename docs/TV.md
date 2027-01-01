# TV Remote · 0.6.0 test build

Use your phone on the same trusted local network as an LG webOS or Samsung Tizen TV. Your TV may be wired to the router. No Windows host, vendor login, IR emitter or cloud relay is required for TV mode. The Windows 0.5.0 host remains compatible with PC mode.

## Choose a build

On `feature/tv-remote-0.6.0`, choose the mode at build time. The two apps install side by side and keep separate pairings, settings and favorites. Hybrid uses the existing controller identity. TV only includes the LG and Samsung remote and omits the Windows client, PC keyboard and QR scanner.

| Build | Android, from `android/` | iOS, after [project generation](../ios/README.md#build-and-verification) |
| --- | --- | --- |
| TV only | `./gradlew :app:assembleDebug -PremoteMode=tv` | `xcodebuild -scheme UltimateTV` |
| Hybrid | `./gradlew :app:assembleDebug -PremoteMode=hybrid` | `xcodebuild -scheme UltimateRemote` |

Gradle defaults to hybrid. The [Android direct SDK build](../tools/build-android-local.sh) also accepts `tv` or `hybrid` from the repository root. After building both APKs, run `python3 tools/check-android-modes.py` to verify their launchers, permissions and packaged classes. The [iOS instructions](../ios/README.md#build-and-verification) include the complete unsigned device build command.

## First connection

1. Turn the TV on. Enable mobile control or LG Connect Apps if the TV offers that setting. On Samsung, check Device Connection Manager if a previous request was denied.
2. The TV-only app opens directly to the remote. In the hybrid app on Android, tap the TV icon at the upper left or choose **Menu → TV Remote**. On iPhone or iPad, use **TV Remote** on the connection screen or in the PC mode menu. Allow local network access.
3. Choose a discovered TV, or enter its brand and private IPv4 address. Manual entry is useful on networks that filter multicast. It cannot overcome Wi-Fi client isolation.
4. Approve only the connection you requested on the TV. Enter the TV PIN if requested. The controller remembers that TV. Some Samsung models ask again on subsequent connections.
5. For a new TV or after a reset, check its address and identity first. If you see a changed certificate warning, verify the TV before forgetting it and pairing again. Forgetting a TV removes its saved pairing and favorites. You can also revoke access in the TV's own settings.

Discovery uses local SSDP. Command traffic requires secure WebSockets on port 3001 for LG or 8002 for Samsung. Older televisions limited to unencrypted connections or legacy Samsung PIN protocols are outside this build. Saved TVs are keyed by brand and address. A DHCP reservation helps keep the address stable.

## Controls

- Use the arrows and OK for navigation. When the TV grants pointer access, use the touchpad for pointing, tapping and scrolling. On Android, hold the aim button for half a second and move the phone. On iOS, choose **Pointer** and hold **Hold to aim**. Release to reset your grip. Swipes are available for directional navigation on TVs without pointer support.
- Open a text field on the TV, choose **Keyboard**, then type and send. Text injection depends on the active TV app. Use the on-screen TV keyboard if remote typing is unavailable. Only send text you intend to share with that TV.
- Open **Apps** or **Inputs** to use the entries returned by the TV. Use the star to save a shortcut. You can also save an app ID for TVs that omit their app list. Select **123** for channel numbers. Android has **Favorite channel** under **Favorites** and iOS offers a star in **123**.
- Samsung HDMI keys, app lists, pointer events and keyboard support vary by model. Use **Source** and arrows if a direct input key has no effect. LG may report volume, mute, channel and active app. These values depend on the subscriptions the TV allows. The controller does not mirror TV video.
- Configure wake using the MAC address of the TV's active Ethernet or Wi-Fi interface. On Android, use **Manage TVs → Edit**. On iOS, use **TV options** while connected. Enable network standby or **Power On with Mobile** on the TV if available. Wake works only when the TV keeps its network interface listening. Some sets wake reliably only over Ethernet.

## While gaming or using the PC in hybrid mode

Pair a TV, then return to **PC**. The TV remains connected. Connect to your PC as usual. While both are connected, tap the TV icon for volume, mute, input and a shortcut to the full remote. Quick controls leave the gamepad active. Opening the full remote releases held PC inputs so that the TV gestures do not move the PC pointer. Return to the PC without pairing again.

Android can route the hardware volume buttons to a connected TV while the app is in the foreground. Enable **Phone volume keys control TV** in the remote. On iOS use the on-screen volume buttons. Leaving the app closes live sessions. Reopening TV mode uses the saved pairing.

## iOS installation

The device IPA is unsigned and needs signing and provisioning before installation. The Simulator archive runs in Xcode Simulator. To use SSDP and broadcast Wake-on-LAN on a device, the signed app and provisioning profile must include Apple's [multicast networking entitlement](https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.developer.networking.multicast). Manual IP control works with local network permission alone. Direct unicast wake is attempted as well, but sleeping TVs may be unreachable.

## Verification before a public release

The automated tests use simulated devices and recorded protocol messages. Check both brands on real hardware before wider distribution.

1. Accept pairing, reconnect, revoke permission, and verify that an unexpected identity change is blocked.
2. Check volume, mute, channel, source selection, favorites, text, D-pad, pointer and gyro in a supported app. Test both a phone cover display and an unfolded or tablet layout.
3. Keep a controller button held while using quick mute. Open the full remote and verify that Windows sees neutral input. Disconnect each endpoint separately, then test changing TVs and backgrounding the phone.
4. Try wake after five minutes of standby with the correct MAC address. Check that the TV reconnects or shows a clear failure.
