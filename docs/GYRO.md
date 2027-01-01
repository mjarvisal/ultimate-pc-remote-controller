# Gamepad gyro on Android

## Bluetooth or USB gamepad

Use Android controller dev.15 or later. Pair the gamepad with the phone in Android Bluetooth settings or connect it by USB. The controller can be a standard gamepad with no motion sensors. The app reads the **phone’s motion**. A gamepad connected directly to Windows bypasses the app.

1. Choose **Xbox 360 (ViGEmBus)** on Windows and start listening. Connect Android to the host as usual.
2. Open **Menu → Game controller**. Turn off **Virtual gamepad on touchpad**, then turn on **Forward a connected gamepad** and **Mix phone gyro into connected gamepad**.
3. Choose **Gyro profiles → Precision aim on LT → Apply** and close the menu. Move a stick or press a button to activate the connected controller. The phone’s pointer button changes to **ZERO** or **HOLD**.
4. Hold the left trigger above 10% and turn the phone to adjust the right stick. Release LT to return to the physical stick alone. For racing, select **Steering wheel**, move a stick and tap **ZERO** with the phone in your normal grip. Roll the phone while steering with the left stick.
5. Check the combined axes in Windows with `joy.cpl`. The app uses one Xbox controller per phone. Turning off mixing keeps the original gamepad input and leaves the selected profile available for the virtual pad.

The first gamepad to send input owns that phone’s controller slot. The physical stick, button and trigger values remain available between Bluetooth events. Each gyro sample starts from those values, so the phone keeps adjusting aim while your thumb is still. Buttons, triggers and the D-pad remain usable. Use the same profile editor for both physical and virtual controllers.

## Virtual gamepad

1. On the Windows host, select **Xbox 360 (ViGEmBus)** and start listening. Connect the phone. For driver requirements and multiplayer see the [Windows guide](../windows/Package/README.md).
2. On Android dev.7 or later, open the top-right menu and select **Touchpad**. Under **Game controller**, turn on **Virtual gamepad on touchpad**. Motion starts off.
3. Choose **Gyro profiles → Steering wheel → Apply**. Hold the phone in landscape. Enable **Lock orientation for gamepad gyro** if the screen tends to rotate as you steer. Close the menu.
4. Hold the phone in your natural driving position, then tap **ZERO**. Rotate it clockwise to steer right. Return to the starting position to straighten up. You can steer with your thumb at the same time. The stick and trigger indicators show the combined input.
5. In Windows, run `joy.cpl`, pick the corresponding Xbox controller and open Properties. Check each direction before launching a game. Windows may show both triggers on a shared axis in this view. The app transmits them independently.

![Steering right with the right trigger partly pressed](screens/steering.png)

The wheel uses a 4% dead zone and reaches full steering at 45° with the stick centred. If your game also has a large dead zone, adjust one setting at a time. For a smaller steering arc, try a copy with 150% sensitivity. If you hold the phone still and see unwanted movement, re-centre and raise the dead zone slightly.

## Choose a preset

| Profile | Movement and result |
| --- | --- |
| Steering wheel | Clockwise and counterclockwise roll steer the left stick horizontally. Use the triggers for the pedals. |
| Steering wheel + pedals | Adds forward pitch (top edge down) for RT and backward pitch (top edge up) for LT. Most racing games use RT to accelerate and LT to brake. |
| Right stick aim | Turn right or left and tilt up or down for right-stick movement. Stop turning to return to the thumb input. |
| Precision aim on LT | Hold the left trigger for lower-sensitivity right-stick aim. Release it to stop motion aiming. |
| Gyro mouse | Turn or tilt to move the shared Windows pointer. Requires desktop ownership. |
| Gyro mouse on hold | Press and hold the on-screen **HOLD** control while aiming. Release to reposition your hands. |
| Flight yoke | Roll drives the left stick horizontally, pitch drives it vertically with inverted direction, and yaw drives the right stick horizontally. |
| Lean to strafe | Roll for horizontal left-stick movement with higher sensitivity and a wider dead zone. |

## Edit your own profile

Choose **Edit a copy** on any preset, or **New profile** to start from scratch. Give it a name. Choose when motion is active. The options are always on, holding the on-screen button, either trigger or either shoulder. The trigger threshold is above 10% of the original trigger input. A gyro-controlled trigger cannot activate its own profile. Each activation takes a new neutral reading.

Select **Add mapping** or tap an existing mapping. Adjust the sliders or enter whole percentages. Tap **Add** or **Update**, then **Apply** in the profile list to save your changes on this phone. You can keep up to 24 custom profiles with up to 12 mappings each. Presets remain available.

| Setting | How it works |
| --- | --- |
| Axis | Positive yaw turns right, positive pitch raises the top edge and positive roll turns the phone clockwise as you look at the screen. The axes follow display orientation. |
| Angle | Holds the output at a value relative to the neutral pose. Useful for steering or a throttle. At 100% sensitivity, 45° is full scale. A held angle on a mouse axis produces continuous motion. |
| Rotation rate | Responds to turning speed. At 100% sensitivity, 180° per second is full scale. Use this for aiming. |
| Destination | X or Y of either stick, either analog trigger, or horizontal or vertical mouse movement. |
| Direction | Both directions keeps the sign. Positive only or Negative only uses the magnitude on that side. Use one of each for separate pedals. |
| Add or Subtract | Add is the default. Subtract reverses the selected contribution, so a tilt can ease off a trigger you are holding. |
| Sensitivity | 1–400%. Each mapping has independent gain. |
| Dead zone | 0–40% of the input range. Motion below the threshold is ignored. The remaining range is rescaled. |

For example, hold RT at 70%. A 20% positive pitch contribution set to **Subtract** leaves 50% throttle. **Add** would give 90%. The calculation starts from the latest physical or virtual input on every sample. Holding the same angle keeps output steady. Each stick axis stops at ±100% and triggers stay between 0 and 100%.

![Steering wheel and pedals preset in the Android profile editor](screens/gyro-profiles.png)

## Multiplayer and recovery

- Each phone mixes its own motion with its physical or virtual controls. All Xbox players can steer independently. Only the desktop owner can send relative mouse movement. For multiplayer shooters where every phone should aim, use a right-stick preset.
- The virtual gamepad takes priority over forwarding. Turning it off restores the saved hardware settings. Choose **Off** in the profile list to disable motion for both sources.
- Opening the keyboard, losing app focus or disconnecting the controller releases the controls. Move a stick or press a button again to resume with a fresh neutral pose. Tap **ZERO** after changing your grip. With **HOLD**, release and press again.
- Android uses a game rotation vector, a regular rotation vector or a raw gyroscope, in that order. Raw sensors can drift. Without a usable sensor you can still play by touch or with the connected gamepad. A stalled sensor clears its contribution after about 250 ms if the UI thread is responsive. The Windows host separately enforces a three-second connection timeout.
- The screenshots use simulated sensor and touch input. Check direction, playable range and comfort on your own display and in the game's controller settings.
