package eu.pulzargames.remote;

import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import static android.view.KeyEvent.*;
import static android.view.MotionEvent.*;

/** One physical controller at a time. Reset on unplug even when no further events arrive. */
final class HardwarePad implements InputManager.InputDeviceListener {
    private final Link link;
    private int device = -1, buttons, hat;
    private float lx, ly, rx, ry, lt, rt;
    private boolean digitalLeft, digitalRight;
    boolean enabled;

    HardwarePad(Link link) { this.link = link; }

    private boolean accepts(int id) {
        return enabled && link.connected() && id >= 0 && (device == -1 || device == id);
    }

    boolean key(KeyEvent e) {
        if (!accepts(e.getDeviceId()) || e.getDevice() == null ||
                (!e.getDevice().supportsSource(InputDevice.SOURCE_GAMEPAD) &&
                 !e.getDevice().supportsSource(InputDevice.SOURCE_JOYSTICK))) return false;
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
        device = e.getDeviceId();
        if (e.getRepeatCount() > 0 && e.getAction() == KeyEvent.ACTION_DOWN) return true;
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (e.getKeyCode() == KEYCODE_BUTTON_L2) digitalLeft = down;
        if (e.getKeyCode() == KEYCODE_BUTTON_R2) digitalRight = down;
        buttons = down ? buttons | bit : buttons & ~bit;
        send();
        return true;
    }

    private float axis(MotionEvent e, int type) {
        InputDevice.MotionRange range = e.getDevice().getMotionRange(type, e.getSource());
        float value = e.getAxisValue(type);
        if (!Float.isFinite(value) || Math.abs(value) <= (range == null ? .06f : range.getFlat())) return 0;
        return Math.max(-1, Math.min(1, value));
    }

    boolean motion(MotionEvent e) {
        if (!accepts(e.getDeviceId()) || !e.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || e.getActionMasked() != MotionEvent.ACTION_MOVE || e.getDevice() == null) return false;
        device = e.getDeviceId();
        lx = axis(e, AXIS_X); ly = -axis(e, AXIS_Y);
        rx = axis(e, AXIS_Z); ry = -axis(e, AXIS_RZ);
        lt = Math.max(0, Math.max(axis(e, AXIS_LTRIGGER), axis(e, AXIS_BRAKE)));
        rt = Math.max(0, Math.max(axis(e, AXIS_RTRIGGER), axis(e, AXIS_GAS)));
        float x = axis(e, AXIS_HAT_X), y = axis(e, AXIS_HAT_Y);
        hat = (y < -.5 ? 64 : y > .5 ? 128 : 0) | (x < -.5 ? 256 : x > .5 ? 512 : 0);
        send();
        return true;
    }

    private void send() {
        link.gamepad(buttons | hat, lx, ly, rx, ry,
                lt == 0 && digitalLeft ? 1 : lt, rt == 0 && digitalRight ? 1 : rt);
    }

    void reset() {
        buttons = hat = 0;
        lx = ly = rx = ry = lt = rt = 0;
        digitalLeft = digitalRight = false;
        if (device != -1 && link.connected()) send();
        device = -1;
    }

    @Override public void onInputDeviceRemoved(int id) { if (id == device) reset(); }
    @Override public void onInputDeviceChanged(int id) { if (id == device) reset(); }
    @Override public void onInputDeviceAdded(int id) {}
}
