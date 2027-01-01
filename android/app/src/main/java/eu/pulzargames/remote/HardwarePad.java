package eu.pulzargames.remote;

import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import static android.view.KeyEvent.*;
import static android.view.MotionEvent.*;

/** One physical controller at a time. Reset on unplug even when no further events arrive. */
final class HardwarePad implements InputManager.InputDeviceListener {
    final GamepadMotion motion;
    private final MainActivity activity;
    private final Link link;
    private GyroProfile profile;
    private int device = -1, buttons, hat;
    private float lx, ly, rx, ry, lt, rt;
    private boolean digitalLeft, digitalRight;
    private boolean enabled;

    HardwarePad(MainActivity activity) {
        this.activity = activity;
        link = activity.link;
        // The overlay stays hidden when a physical pad owns the Xbox slot.
        motion = new GamepadMotion(activity.controls.air,link);
    }

    void configure(boolean forward, GyroProfile next) {
        if (!forward || profile != next) reset();
        enabled = forward;
        profile = next;
    }

    // Only the first recognized input claims the device. Pairing alone must
    // never produce gyro reports, nor should a missing sensor block the pad.
    private void claim(int id) {
        if (device != -1) return;
        device = id;
        if (profile == null) return;
        if (motion.start(profile)) {
            activity.stopAir();
            activity.updateMotionButton();
        } else activity.toast("No phone motion sensor available. Forwarding gamepad without gyro.");
    }

    private boolean accepts(int id) {
        return enabled && link.connected() && id >= 0 && (device == -1 || device == id);
    }

    boolean key(KeyEvent e) {
        int bit = switch (e.getKeyCode()) {
            case KEYCODE_BUTTON_START -> 1;
            case KEYCODE_BUTTON_SELECT -> 2;
            case KEYCODE_BUTTON_A -> 4;
            case KEYCODE_BUTTON_B -> 8;
            case KEYCODE_BUTTON_X -> 16;
            case KEYCODE_BUTTON_Y -> 32;
            case KEYCODE_DPAD_UP -> 64;
            case KEYCODE_DPAD_DOWN -> 128;
            case KEYCODE_DPAD_LEFT -> 256;
            case KEYCODE_DPAD_RIGHT -> 512;
            case KEYCODE_BUTTON_L1 -> 1024;
            case KEYCODE_BUTTON_R1 -> 2048;
            case KEYCODE_BUTTON_THUMBL -> 4096;
            case KEYCODE_BUTTON_THUMBR -> 8192;
            case KEYCODE_BUTTON_L2, KEYCODE_BUTTON_R2 -> 0;
            default -> -1;
        };
        if (bit < 0) return false;
        InputDevice source = e.getDevice();
        if (source == null || (!source.supportsSource(InputDevice.SOURCE_GAMEPAD) &&
                !source.supportsSource(InputDevice.SOURCE_JOYSTICK))) return false;
        // A composite device can also advertise a keyboard. Do not leak a
        // paused or second gamepad's D-pad to Windows as keyboard arrows.
        if (!accepts(e.getDeviceId())) return true;
        if (e.getRepeatCount() > 0 && e.getAction() == KeyEvent.ACTION_DOWN) return true;
        if (device == -1 && e.getAction() != KeyEvent.ACTION_DOWN) return true;
        claim(e.getDeviceId());
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (e.getKeyCode() == KEYCODE_BUTTON_L2) digitalLeft = down;
        if (e.getKeyCode() == KEYCODE_BUTTON_R2) digitalRight = down;
        buttons = down ? buttons | bit : buttons & ~bit;
        send();
        return true;
    }

    private float axis(InputDevice source, MotionEvent e, int type) {
        InputDevice.MotionRange range = source.getMotionRange(type, e.getSource());
        float value = e.getAxisValue(type);
        if (!Float.isFinite(value) || Math.abs(value) <= (range == null ? .06f : range.getFlat())) return 0;
        return Math.max(-1, Math.min(1, value));
    }

    boolean motion(MotionEvent e) {
        if (!accepts(e.getDeviceId()) || !e.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || e.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
        InputDevice source = e.getDevice();
        if (source == null) return false;
        claim(e.getDeviceId());
        lx = axis(source,e,AXIS_X); ly = -axis(source,e,AXIS_Y);
        rx = axis(source,e,AXIS_Z); ry = -axis(source,e,AXIS_RZ);
        lt = Math.max(0, Math.max(axis(source,e,AXIS_LTRIGGER), axis(source,e,AXIS_BRAKE)));
        rt = Math.max(0, Math.max(axis(source,e,AXIS_RTRIGGER), axis(source,e,AXIS_GAS)));
        float x = axis(source,e,AXIS_HAT_X), y = axis(source,e,AXIS_HAT_Y);
        hat = (y < -.5 ? 64 : y > .5 ? 128 : 0) | (x < -.5 ? 256 : x > .5 ? 512 : 0);
        send();
        return true;
    }

    private void send() {
        float left = lt == 0 && digitalLeft ? 1 : lt;
        float right = rt == 0 && digitalRight ? 1 : rt;
        // One source of reports at a time. Retain the unmodified controls in
        // the mixer so sensor-only samples can update a stationary stick.
        if (motion.configured())
            motion.mixer().report(buttons | hat, lx, ly, rx, ry, left, right);
        else link.gamepad(buttons | hat, lx, ly, rx, ry, left, right);
    }

    void reset() {
        buttons = hat = 0;
        lx = ly = rx = ry = lt = rt = 0;
        digitalLeft = digitalRight = false;
        if (motion.configured()) {
            motion.stop(); // Clears both the physical input and gyro in one report.
            activity.controls.air.setPressed(false);
            activity.updateMotionButton();
        } else if (device != -1 && link.connected()) send();
        device = -1;
    }

    @Override public void onInputDeviceRemoved(int id) { if (id == device) reset(); }
    @Override public void onInputDeviceChanged(int id) { if (id == device) reset(); }
    @Override public void onInputDeviceAdded(int id) {}
}
