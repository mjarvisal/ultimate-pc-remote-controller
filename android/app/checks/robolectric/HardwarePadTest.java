package eu.pulzargames.remote;

import static android.view.InputDevice.SOURCE_GAMEPAD;
import static android.view.InputDevice.SOURCE_JOYSTICK;
import static android.view.KeyEvent.*;
import static android.view.MotionEvent.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Queue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.InputDeviceBuilder;
import org.robolectric.shadows.ShadowSensor;
import org.robolectric.shadows.ShadowSensorManager;

/** Dispatch controller events and phone sensor updates through to the outgoing PC packets. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class HardwarePadTest {
    private static final int PAD = 27;
    private static final int YAW_Y = 1, ROLL_Z = 2;  // Quaternion vector components in portrait.
    private static final float HALF_ROLL = (.5f - .04f) / .96f;
    private final byte[] session = new byte[16];
    private MainActivity activity;
    private Queue<byte[]> frames;
    private ShadowSensorManager sensors;
    private Sensor orientation;
    private InputDevice device;
    private long sequence, time = 1_000_000_000L;

    @Before public void setup() throws Exception {
        activity = Robolectric.buildActivity(MainActivity.class).setup().windowFocusChanged(true).get();
        device = InputDeviceBuilder.newBuilder().setId(PAD).setName("Bluetooth gamepad")
                .setExternal(true).setSources(SOURCE_GAMEPAD | SOURCE_JOYSTICK).build();
        sensors = shadowOf(activity.getSystemService(SensorManager.class));
        orientation = ShadowSensor.newInstance(Sensor.TYPE_GAME_ROTATION_VECTOR);
        sensors.addSensor(orientation);

        Link link = activity.link;
        setField(link,"session",session);
        var ctor = Class.forName(Link.class.getName() + "$Path").getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object path = ctor.newInstance(link,"localhost",47381,null,null,false,null);
        setField(path,"ready",true);
        List<Object> paths = getField(link,"paths");
        paths.add(path);
        frames = getField(path,"queue");
    }

    private boolean listening() {
        return sensors.getListeners().stream().anyMatch(GamepadMotion.class::isInstance);
    }

    private void configure(String profile, boolean inject) {
        activity.prefs.edit().putBoolean("gamepad",true).putBoolean("virtualPad",false)
                .putBoolean("hardwareGyro",inject).apply();
        var profiles = GyroProfiles.load(activity.prefs);
        profiles.selected = profile;
        profiles.save(activity.prefs);
        activity.applyOptions();
    }

    private void key(int code, boolean down) {
        key(device,SOURCE_GAMEPAD,code,down);
    }

    private void key(InputDevice device, int source, int code, boolean down) {
        long now = SystemClock.uptimeMillis();
        KeyEvent e = new KeyEvent(now,now,down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP,
                code,0,0,device.getId(),0,0,source);
        shadowOf(e).setDevice(device);
        assertTrue(activity.dispatchKeyEvent(e));
    }

    private void sticks(float lx, float rx, float lt) {
        var p = new PointerProperties();
        p.id = 0;
        var c = new PointerCoords();
        c.setAxisValue(AXIS_X,lx);
        c.setAxisValue(AXIS_Z,rx);
        c.setAxisValue(AXIS_LTRIGGER,lt);
        long now = SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now,now,ACTION_MOVE,1,new PointerProperties[]{p},
                new PointerCoords[]{c},0,0,1,1,PAD,0,SOURCE_JOYSTICK,0);
        shadowOf(e).setDevice(device);
        try { assertTrue(activity.dispatchGenericMotionEvent(e)); }
        finally { e.recycle(); }
    }

    private void rotate(int axis, double degrees) {
        var e = ShadowSensorManager.createSensorEvent(4);
        e.sensor = orientation;
        e.timestamp = time += 20_000_000L;
        double half = Math.toRadians(degrees) / 2;
        e.values[axis] = (float)-Math.sin(half);
        e.values[3] = (float)Math.cos(half);
        sensors.sendSensorEventToListeners(e);
    }

    private ByteBuffer next(int kind) throws Exception {
        assertFalse("Expected packet " + kind,frames.isEmpty());
        Wire report = Wire.read(new DataInputStream(new ByteArrayInputStream(frames.remove())),session,++sequence);
        assertEquals(kind,report.kind);
        return ByteBuffer.wrap(report.body);
    }

    private void pad(int buttons, float lx, float rx, float lt) throws Exception {
        ByteBuffer data = next(11);
        assertEquals(buttons,data.getInt());
        for (float axis : new float[]{lx,0,rx,0,lt,0}) assertEquals(axis,data.getFloat(),.001f);
        assertTrue("Unexpected raw or duplicate gamepad packet",frames.isEmpty());
    }

    @Test public void wheelMixesLatestPhysicalStateEvenBetweenControllerEvents() throws Exception {
        configure("wheel",true);
        rotate(ROLL_Z,0);
        rotate(ROLL_Z,-30);
        assertTrue(frames.isEmpty()); // Wait for input from an actual controller.
        sticks(.25f,-.2f,.4f);
        pad(0,.25f,-.2f,.4f);
        rotate(ROLL_Z,0);
        rotate(ROLL_Z,22.5);
        pad(0,.25f+HALF_ROLL,-.2f,.4f);
        key(KEYCODE_BUTTON_A,true);
        pad(4,.25f+HALF_ROLL,-.2f,.4f);
        sticks(.8f,.3f,.6f);
        pad(4,1,.3f,.6f);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(260));
        pad(4,.8f,.3f,.6f); // Sensor timeout leaves the held button and real axes alone.
    }

    @Test public void physicalTriggerActivatesScopeAndReleasesToActualStick() throws Exception {
        configure("scope",true);
        sticks(.2f,.3f,0);
        pad(0,.2f,.3f,0);
        rotate(YAW_Y,0);
        rotate(YAW_Y,1.8);
        assertTrue(frames.isEmpty());
        sticks(.2f,.3f,.65f);
        pad(0,.2f,.3f,.65f);
        rotate(YAW_Y,0);
        rotate(YAW_Y,1.8); // 90 degrees per second, half scale before dead zone and sensitivity.
        pad(0,.2f,.3f+.85f*(.5f-.01f)/.99f,.65f);
        sticks(.2f,.3f,0);
        pad(0,.2f,.3f,0);
    }

    @Test public void removingAPressedControllerNeutralizesMotionAndDisarmsIt() throws Exception {
        configure("wheel",true);
        key(KEYCODE_BUTTON_A,true);
        pad(4,0,0,0);
        rotate(ROLL_Z,0);
        rotate(ROLL_Z,22.5);
        pad(4,HALF_ROLL,0,0);
        thumb(MotionEvent.ACTION_DOWN); // ZERO removes steering but keeps A pressed.
        thumb(MotionEvent.ACTION_UP);
        pad(4,0,0,0);
        rotate(ROLL_Z,22.5);
        rotate(ROLL_Z,0);
        pad(4,-HALF_ROLL,0,0);
        activity.gamepad.onInputDeviceRemoved(PAD);
        pad(0,0,0,0);
        assertFalse(listening());
        rotate(ROLL_Z,-15);
        assertTrue(frames.isEmpty());
        key(KEYCODE_BUTTON_B,true);
        pad(8,0,0,0);
        rotate(ROLL_Z,-15);
        assertTrue(frames.isEmpty()); // First pose after reconnection is the new neutral.
    }

    @Test public void rightShoulderGatesSubtractionFromPhysicalTrigger() throws Exception {
        var profiles = GyroProfiles.load(activity.prefs);
        String id = "fc668942-5fb7-4827-92bc-5a4156a19fbd";
        var route = new GyroProfile.Route(GyroProfile.Axis.ROLL,GyroProfile.Signal.ANGLE,
                GyroProfile.Target.LT,GyroProfile.Polarity.POSITIVE,GyroProfile.Mix.SUBTRACT,100,0);
        profiles.profiles.add(new GyroProfile(id,"Brake",GyroProfile.Activation.RB,List.of(route),false));
        profiles.save(activity.prefs);
        configure(id,true);
        sticks(0,0,.7f);
        pad(0,0,0,.7f);
        key(KEYCODE_BUTTON_R1,true);
        pad(2048,0,0,.7f);
        rotate(ROLL_Z,0);
        rotate(ROLL_Z,22.5);
        pad(2048,0,0,.2f);
        sticks(0,0,.3f);
        pad(2048,0,0,0);
        key(KEYCODE_BUTTON_R1,false);
        pad(0,0,0,.3f);
    }

    private void thumb(int action) {
        long now = SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now,now,action,10,10,0);
        try { assertTrue(activity.controls.air.dispatchTouchEvent(e)); }
        finally { e.recycle(); }
    }

    @Test public void holdRoutesYawToMouseWhilePhysicalButtonsRemainPressed() throws Exception {
        configure("hold",true);
        key(KEYCODE_BUTTON_A,true);
        pad(4,0,0,0);
        thumb(MotionEvent.ACTION_DOWN);
        rotate(YAW_Y,0);
        rotate(YAW_Y,1.8);
        thumb(MotionEvent.ACTION_UP);
        rotate(YAW_Y,3.6);
        key(KEYCODE_BUTTON_A,false); // Drains the relative mouse delta before button release.
        ByteBuffer delta = next(2);
        assertEquals(18,delta.getInt());
        assertEquals(0,delta.getInt());
        pad(0,0,0,0);
    }

    @Test public void keyboardAndFocusLossReleasePadAndRequireFreshInput() throws Exception {
        configure("wheel",true);
        key(KEYCODE_BUTTON_A,true);
        pad(4,0,0,0);
        activity.imeVisibility(true);
        pad(0,0,0,0);
        assertFalse(listening());
        activity.imeVisibility(false);
        key(KEYCODE_BUTTON_A,false); // Stale release from before opening the keyboard.
        assertFalse(listening());
        key(KEYCODE_BUTTON_B,true);
        pad(8,0,0,0);
        assertTrue(listening());
        activity.onWindowFocusChanged(false);
        assertArrayEquals(new byte[28],next(11).array());
        next(7); // Global input release.
        assertFalse(listening());
        assertTrue(frames.isEmpty());
    }

    @Test public void failedPhoneSensorStillForwardsController() throws Exception {
        sensors.setForceListenersToFail(true);
        configure("wheel",true);
        sticks(-.5f,.2f,.4f);
        pad(0,-.5f,.2f,.4f);
        key(KEYCODE_BUTTON_B,true);
        pad(8,-.5f,.2f,.4f);
        activity.gamepad.onInputDeviceRemoved(PAD);
        pad(0,0,0,0);
    }

    @Test public void secondGamepadCannotLeakDpadAsKeyboardArrows() throws Exception {
        configure("wheel",true);
        key(KEYCODE_BUTTON_A,true);
        pad(4,0,0,0);
        InputDevice other = InputDeviceBuilder.newBuilder().setId(PAD+1).setName("Composite controller")
                .setExternal(true).setSources(SOURCE_GAMEPAD | InputDevice.SOURCE_KEYBOARD).build();
        key(other,InputDevice.SOURCE_KEYBOARD,KEYCODE_DPAD_UP,true);
        key(other,InputDevice.SOURCE_KEYBOARD,KEYCODE_DPAD_UP,false);
        assertTrue(frames.isEmpty());
        sticks(.25f,0,0);
        pad(4,.25f,0,0); // The first player still holds A.
    }

    @Test public void disabledInjectionLeavesPlainForwardingUntouched() throws Exception {
        configure("wheel",false);
        sticks(.25f,-.2f,.4f);
        pad(0,.25f,-.2f,.4f);
        rotate(ROLL_Z,0);
        rotate(ROLL_Z,22.5);
        key(KEYCODE_BUTTON_A,true);
        pad(4,.25f,-.2f,.4f);
        key(KEYCODE_BUTTON_A,false);
        pad(0,.25f,-.2f,.4f);
    }
}
