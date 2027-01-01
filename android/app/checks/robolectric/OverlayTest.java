package eu.pulzargames.remote;

import static android.view.MotionEvent.*;
import static eu.pulzargames.remote.VirtualPadState.Key.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

import android.app.AlertDialog;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Switch;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowBuild;
import org.robolectric.shadows.ShadowDisplayManager;
import org.robolectric.shadows.ShadowSensor;

/** Exercise Android's child dispatch and pointer splitting through to encoded outbound reports. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en-rUS-w411dp-h860dp")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class OverlayTest {
    private ActivityController<MainActivity> controller;
    private MainActivity activity;
    private Controls root;
    private VirtualPadState pad;
    private Queue<byte[]> frames;
    private final byte[] session = new byte[16];
    private long sequence, downTime;

    @Before public void setup() throws Exception {
        controller = Robolectric.buildActivity(MainActivity.class).setup().windowFocusChanged(true);
        activity = controller.get();
        root = activity.controls;
        pad = getField(root.virtualPad, "pad");
        // Attach a ready output queue without starting a socket, timer or writer.
        Link link = activity.link;
        setField(link, "session", session);
        var ctor = Class.forName(Link.class.getName() + "$Path").getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object path = ctor.newInstance(link, "localhost", 47381, null, null, false, null);
        setField(path, "ready", true);
        List<Object> paths = getField(link, "paths");
        paths.add(path);
        frames = getField(path, "queue");
        activity.prefs.edit().putBoolean("virtualPad", true).putBoolean("autoIme", true).commit();
        activity.applyOptions();
        layout(411, 860);
    }

    private void layout(int w, int h) {
        root.setPadding(activity.dp(8), activity.dp(20), activity.dp(5), activity.dp(24));
        root.measure(View.MeasureSpec.makeMeasureSpec(activity.dp(w), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(activity.dp(h), View.MeasureSpec.EXACTLY));
        root.layout(0, 0, activity.dp(w), activity.dp(h));
    }

    private record Finger(int id, float x, float y) {}

    private Finger button(int id, VirtualPadState.Key key) {
        var c = pad.get(key);
        return new Finger(id, root.virtualPad.getLeft() + c.x, root.virtualPad.getTop() + c.y);
    }

    private Finger center(int id, View view) {
        return new Finger(id, view.getLeft()+view.getWidth()/2f, view.getTop()+view.getHeight()/2f);
    }

    private void send(int action, Finger... fingers) {
        int n = fingers.length;
        var props = new PointerProperties[n];
        var coords = new PointerCoords[n];
        for (int i = 0; i < n; i++) {
            props[i] = new PointerProperties();
            props[i].toolType = TOOL_TYPE_FINGER;
            props[i].id = fingers[i].id;
            coords[i] = new PointerCoords();
            coords[i].x = fingers[i].x;
            coords[i].y = fingers[i].y;
            coords[i].pressure = coords[i].size = 1;
        }
        long now = SystemClock.uptimeMillis();
        if (action == ACTION_DOWN) downTime = now;
        MotionEvent event = MotionEvent.obtain(downTime, now, action, n, props, coords, 0, 0, 1, 1,
                0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            root.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private byte[] next(int kind) throws Exception {
        assertFalse("Expected report kind " + kind, frames.isEmpty());
        Wire report = Wire.read(new DataInputStream(new ByteArrayInputStream(frames.remove())), session, ++sequence);
        assertEquals(kind, report.kind);
        return report.body;
    }

    private void buttons(int... states) throws Exception {
        for (int state : states) assertArrayEquals(ByteBuffer.allocate(28).putInt(state).array(), next(11));
        assertTrue("Unexpected input after gamepad reports", frames.isEmpty());
    }

    @Test public void insetsAndOrientationKeepTheKeyboardAirMouseAndMenuClear() {
        checkGamepadClearance();
    }

    private void checkGamepadClearance() {
        for (int[] size : new int[][]{{411,860}, {860,411}, {720,800}, {320,568}, {568,320}}) {
            layout(size[0], size[1]);
            assertEquals(View.VISIBLE, root.virtualPad.getVisibility());
            for (var c : pad.controls) {
                assertTrue(c.key.name(), root.virtualPad.hit(c.x, c.y));
                Finger center = button(0, c.key);
                for (View reserved : List.of(root.keyboard, root.air, root.menu, root.tv)) {
                    Rect bounds = new Rect();
                    reserved.getHitRect(bounds);
                    assertFalse(c.key.name(), bounds.intersects((int)(center.x-c.w), (int)(center.y-c.h),
                            (int)Math.ceil(center.x+c.w), (int)Math.ceil(center.y+c.h)));
                }
            }
        }
    }

    private static final int SECOND_DOWN = ACTION_POINTER_DOWN | (1 << ACTION_POINTER_INDEX_SHIFT);
    private static final int SECOND_UP = ACTION_POINTER_UP | (1 << ACTION_POINTER_INDEX_SHIFT);

    private static void advance(long ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private void normalAirMouse() {
        shadowOf(activity.getSystemService(SensorManager.class))
                .addSensor(ShadowSensor.newInstance(Sensor.TYPE_GAME_ROTATION_VECTOR));
        activity.prefs.edit().putBoolean("virtualPad",false).apply();
        activity.applyOptions();
        advance(50); // Finish the overlay transition before timing a press.
        layout(411,860);
    }

    private Rect bounds(View view) {
        Rect rect = new Rect();
        view.getHitRect(rect);
        return rect;
    }

    @Test public void airTapClicksOnceButAHoldCancelOrFocusLossNeverClicks() throws Exception {
        normalAirMouse();
        Finger air = center(7,root.air);
        send(ACTION_DOWN,air);
        assertTrue(frames.isEmpty());
        send(ACTION_UP,air);
        assertArrayEquals(new byte[]{1,1},next(3));
        assertArrayEquals(new byte[]{1,0},next(3));
        send(ACTION_DOWN,air);
        advance(500);
        assertTrue(root.air.isPressed());
        send(ACTION_UP,air);
        send(ACTION_DOWN,air);
        send(ACTION_CANCEL,air);
        advance(600);
        assertFalse(shadowOf(activity.getSystemService(SensorManager.class)).hasListener(activity.air));
        send(ACTION_DOWN,air);
        activity.onWindowFocusChanged(false);
        next(7); // Global input release.
        advance(600);
        assertFalse(shadowOf(activity.getSystemService(SensorManager.class)).hasListener(activity.air));
        send(ACTION_UP,air);
        assertFalse(root.air.isPressed());
        assertTrue(frames.isEmpty());
    }

    @Test public void thumbDriftAndSharpTiltDuringTapDoNotMoveButtonOrPointer() throws Exception {
        normalAirMouse();
        Sensor sensor = activity.getSystemService(SensorManager.class)
                .getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        Rect start = bounds(root.air);
        Finger aim = center(7,root.air);
        send(ACTION_DOWN,aim);
        airSample(sensor,false);
        advance(50);
        airSample(sensor,true);
        send(ACTION_MOVE,new Finger(7,aim.x-activity.dp(15),aim.y-activity.dp(25)));
        advance(30);
        send(ACTION_UP,new Finger(7,aim.x-activity.dp(13),aim.y-activity.dp(22)));
        activity.link.reset();
        assertArrayEquals(new byte[]{1,1},next(3));
        assertArrayEquals(new byte[]{1,0},next(3));
        next(7);
        assertTrue(frames.isEmpty());
        assertEquals(start,bounds(root.air));
        assertFalse(activity.prefs.contains("airButtonX"));
        assertFalse(activity.prefs.contains("airButtonY"));
    }

    @Test public void secondPressGetsItsOwnFullAimDelay() throws Exception {
        normalAirMouse();
        var sensors = shadowOf(activity.getSystemService(SensorManager.class));
        Finger aim = center(7,root.air);
        send(ACTION_DOWN,aim);
        advance(100);
        send(ACTION_UP,aim);
        next(3);
        next(3);
        advance(100);
        send(ACTION_DOWN,aim);
        advance(499); // Past the first press's deadline.
        assertFalse(sensors.hasListener(activity.air));
        advance(1);
        assertTrue(sensors.hasListener(activity.air));
        send(ACTION_UP,aim);
        assertFalse(sensors.hasListener(activity.air));
        assertTrue(frames.isEmpty());
    }

    @Test public void tapWithLargePhoneMovementOnlyClicksAndNeverArmsLater() throws Exception {
        normalAirMouse();
        SensorManager manager = activity.getSystemService(SensorManager.class);
        Sensor sensor = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        Rect home = bounds(root.air);
        Finger aim = center(7,root.air);
        send(ACTION_DOWN,aim);
        airSample(sensor,false);
        advance(499);
        airSample(sensor,true);
        assertFalse(shadowOf(manager).hasListener(activity.air));
        send(ACTION_UP,aim);
        // Button commands also flush pending relative motion.
        assertArrayEquals(new byte[]{1,1},next(3));
        assertArrayEquals(new byte[]{1,0},next(3));
        advance(1000);
        assertFalse(shadowOf(manager).hasListener(activity.air));
        airSample(sensor,false);
        activity.link.reset();
        next(7);
        assertTrue(frames.isEmpty());
        assertEquals(home,bounds(root.air));
    }

    @Test public void quickReleaseDiscardsPendingMotionAndKeepsPointerStillUntil500ms() throws Exception {
        normalAirMouse();
        Finger aim = center(7,root.air);
        activity.link.move(0,50); // A relative delta still waiting for the writer.
        send(ACTION_DOWN,aim);
        activity.link.move(0,40);
        advance(80);
        send(ACTION_UP,aim);
        assertArrayEquals(new byte[]{1,1},next(3));
        assertArrayEquals(new byte[]{1,0},next(3));
        advance(419);
        activity.link.move(0,30);
        activity.link.reset();
        next(7); // Drains the motion queue before the reset.
        advance(1);
        activity.link.move(0,20);
        activity.link.reset();
        ByteBuffer delta = ByteBuffer.wrap(next(2));
        assertEquals(0,delta.getInt());
        assertEquals(20,delta.getInt());
        next(7);
        assertTrue(frames.isEmpty());
    }

    @Test public void airAimStartsAt500msFromANewAnchor() throws Exception {
        normalAirMouse();
        SensorManager manager = activity.getSystemService(SensorManager.class);
        Sensor sensor = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        Finger aim = center(7,root.air);
        send(ACTION_DOWN,aim);
        advance(499);
        assertFalse(shadowOf(manager).hasListener(activity.air));
        airSample(sensor,true);
        advance(1);
        assertTrue(shadowOf(manager).hasListener(activity.air));
        // A batched sample measured before registration must not set the anchor.
        var stale = org.robolectric.shadows.ShadowSensorManager.createSensorEvent(4);
        stale.sensor = sensor;
        stale.timestamp = SystemClock.elapsedRealtimeNanos()-1_000_000L;
        stale.values[0] = -.05f;
        stale.values[3] = (float)Math.sqrt(1-.05f*.05f);
        activity.air.onSensorChanged(stale);
        motionTime = SystemClock.elapsedRealtimeNanos();
        airMotionAfterAnchor(sensor); // Fresh neutral, then a real motion packet.
        send(ACTION_UP,aim);
        assertFalse(shadowOf(manager).hasListener(activity.air));
        assertTrue(frames.isEmpty());
    }

    @Test public void buttonWaitsOneSecondAndDiscardsEarlyThumbTravel() {
        normalAirMouse();
        Rect home = bounds(root.air);
        Finger aim = center(7,root.air);
        Finger drift = new Finger(7,aim.x-activity.dp(25),aim.y-activity.dp(30));
        send(ACTION_DOWN,aim);
        advance(999);
        send(ACTION_MOVE,drift);
        assertEquals(home,bounds(root.air));
        send(ACTION_UP,drift);
        assertFalse(activity.prefs.contains("airButtonX"));
        assertFalse(activity.prefs.contains("airButtonY"));

        send(ACTION_DOWN,aim);
        advance(999);
        send(ACTION_MOVE,drift);
        advance(1);
        send(ACTION_MOVE,drift);
        assertEquals("No jump at the drag threshold",home,bounds(root.air));
        Finger drag = new Finger(7,drift.x-activity.dp(40),drift.y-activity.dp(80));
        send(ACTION_MOVE,drag);
        send(ACTION_UP,drag);
        home.offset(-activity.dp(40),-activity.dp(80));
        assertEquals(home,bounds(root.air));
        assertTrue(frames.isEmpty());
    }

    @Test public void airDragKeepsThumbOffsetAndPersistsOnlyCompletedDrags() throws Exception {
        normalAirMouse();
        Rect start = bounds(root.air);
        assertTrue(start.left >= root.keyboard.getRight());
        assertEquals(root.keyboard.getBottom(),start.bottom);
        int dx = start.width()/4, dy = start.height()/3;
        send(ACTION_DOWN,new Finger(7,start.left+dx,start.top+dy));
        advance(1000);
        // A second move after layout must still use the original grab point.
        for (int y : new int[]{550,370}) {
            send(ACTION_MOVE,new Finger(7,activity.dp(150)+dx,activity.dp(y)+dy));
            layout(411,860);
            assertEquals(activity.dp(150),bounds(root.air).left,1);
            assertEquals(activity.dp(y),bounds(root.air).top,1);
        }
        send(ACTION_UP,new Finger(7,activity.dp(150)+dx,activity.dp(370)+dy));
        layout(411,860);
        Rect saved = bounds(root.air);
        assertEquals(activity.dp(150),saved.left,1);
        assertEquals(activity.dp(370),saved.top,1);
        send(ACTION_DOWN,new Finger(7,saved.centerX(),saved.centerY()));
        assertTrue("The touch target must move with the icon",root.air.isPressed());
        advance(1000);
        send(ACTION_MOVE,new Finger(7,activity.dp(100),activity.dp(280)));
        send(ACTION_CANCEL,new Finger(7,activity.dp(100),activity.dp(280)));
        layout(860,411);
        layout(411,860);
        assertEquals(saved,bounds(root.air));
        assertTrue(frames.isEmpty());
        activity = controller.recreate().get();
        root = activity.controls;
        layout(411,860);
        assertEquals(saved,bounds(root.air));
    }

    @Test public void airDragStaysInsideInsetsAndClearOfOtherButtons() {
        normalAirMouse();
        send(ACTION_DOWN,center(7,root.air));
        advance(1000);
        for (Finger target : List.of(new Finger(7,-100,-100),center(7,root.keyboard),center(7,root.menu))) {
            send(ACTION_MOVE,target);
            layout(411,860);
            Rect air = bounds(root.air);
            assertTrue(bounds(root.pad).contains(air));
            assertFalse(Rect.intersects(air,bounds(root.keyboard)));
            assertFalse(Rect.intersects(air,bounds(root.menu)));
        }
        send(ACTION_UP,center(7,root.menu));
        assertTrue(frames.isEmpty());
    }

    @Test public void slightWobbleClicksInPlaceAndASecondFingerDoesNotDoubleClick() throws Exception {
        normalAirMouse();
        var sensor = activity.getSystemService(SensorManager.class).getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        Finger aim = center(7,root.air);
        send(ACTION_DOWN,aim);
        airSample(sensor,false);
        var wobble = org.robolectric.shadows.ShadowSensorManager.createSensorEvent(4);
        wobble.sensor = sensor;
        wobble.timestamp = motionTime += 20_000_000L;
        wobble.values[2] = .002f;
        wobble.values[3] = 1;
        activity.air.onSensorChanged(wobble);
        send(ACTION_UP,aim);
        assertArrayEquals(new byte[]{1,1},next(3));
        assertArrayEquals(new byte[]{1,0},next(3));
        send(ACTION_DOWN,aim);
        Finger blank = center(3,root.pad);
        send(SECOND_DOWN,aim,blank);
        send(SECOND_UP,aim,blank);
        send(ACTION_UP,aim);
        assertArrayEquals(new byte[]{1,1},next(3));
        assertArrayEquals(new byte[]{1,0},next(3));
        assertTrue(frames.isEmpty());
    }

    @Test public void draggingAndResizingKeepAimButNeverSaveAnInterruptedDrag() throws Exception {
        normalAirMouse();
        var manager = activity.getSystemService(SensorManager.class);
        Sensor sensor = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        Rect home = bounds(root.air);
        send(ACTION_DOWN,center(7,root.air));
        advance(1000);
        send(ACTION_MOVE,center(7,root.pad));
        assertTrue(shadowOf(manager).hasListener(activity.air));
        airMotionAfterAnchor(sensor);
        layout(860,411);
        assertTrue(root.air.isPressed());
        assertTrue(shadowOf(manager).hasListener(activity.air));
        send(ACTION_UP,center(7,root.pad));
        assertFalse(shadowOf(manager).hasListener(activity.air));
        layout(411,860);
        assertEquals(home,bounds(root.air));
        assertTrue(frames.isEmpty());
    }

    @Test public void dragMirrorsWithHandednessAndCanResetToOriginalCorner() {
        normalAirMouse();
        Rect home = bounds(root.air);
        Finger moved = new Finger(7,activity.dp(118),activity.dp(400));
        send(ACTION_DOWN,center(7,root.air));
        advance(1000);
        send(ACTION_MOVE,moved);
        send(ACTION_UP,moved);
        Rect saved = bounds(root.air);
        activity.prefs.edit().putBoolean("left",true).apply();
        activity.applyOptions();
        layout(411,860);
        assertEquals(root.pad.getLeft()+root.pad.getRight()-saved.right,root.air.getLeft(),1);
        assertEquals(saved.top,root.air.getTop());
        activity.options.show();
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog sheet = ShadowAlertDialog.getLatestAlertDialog();
        var matches = new ArrayList<View>();
        sheet.getWindow().getDecorView().findViewsWithText(matches,"Reset air mouse position",View.FIND_VIEWS_WITH_TEXT);
        matches.stream().filter(v -> v instanceof android.widget.Button).findFirst().orElseThrow().performClick();
        sheet.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        layout(411,860);
        assertEquals(home.bottom,root.air.getBottom());
        assertTrue(root.air.getRight() <= root.keyboard.getLeft());
        activity.prefs.edit().putBoolean("left",false).apply();
        activity.applyOptions();
        layout(411,860);
        assertEquals(home,bounds(root.air));
        assertTrue(frames.isEmpty());
    }

    private byte[] previewRequest() { return getField(activity.link,"viewport"); }

    private void previewFrame() {
        root.pad.showFrame(android.graphics.Bitmap.createBitmap(160,90,
                android.graphics.Bitmap.Config.ARGB_8888),0,0,1,1);
    }

    @Test public void touchpadPreviewIsOptInAndResetRestoresTheFivePercentMargin() {
        normalAirMouse();
        assertNull(previewRequest());
        previewFrame();
        assertNull(getField(root.pad,"desktop"));
        activity.showPreviewSettings();
        AlertDialog settings = ShadowAlertDialog.getLatestAlertDialog();
        var views = new ArrayList<View>();
        View window = settings.getWindow().getDecorView();
        window.findViewsWithText(views,"Show preview on touchpad",View.FIND_VIEWS_WITH_TEXT);
        Switch touchpad = (Switch)views.get(0);
        assertFalse(touchpad.isChecked());
        touchpad.setChecked(true);
        views.clear();
        window.findViewsWithText(views,"Preview margin",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        android.widget.SeekBar margin = (android.widget.SeekBar)views.get(0);
        assertEquals(5,margin.getProgress());
        margin.setProgress(0);
        assertNull(previewRequest());
        settings.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(activity.prefs.getBoolean("touchpadPreview",false));
        assertEquals(0,PreviewSettings.margin(activity.prefs));
        assertNotNull(previewRequest());
        previewFrame();
        assertNotNull(getField(root.pad,"desktop"));
        Viewport v = getField(root.pad,"view");
        assertEquals(0,v.left,.001f);
        assertEquals(root.pad.getWidth(),v.width,.001f);
        assertEquals(16f/9,v.width/v.height,.001f);

        activity.showPreviewSettings();
        settings = ShadowAlertDialog.getLatestAlertDialog();
        settings.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        settings.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(activity.prefs.getBoolean("touchpadPreview",true));
        assertEquals(5,PreviewSettings.margin(activity.prefs));
        assertNull(previewRequest());
        assertNull(getField(root.pad,"desktop"));
        previewFrame(); // Late callback from an old pull must not restore it.
        assertNull(getField(root.pad,"desktop"));
    }

    @Test public void touchpadPreviewKeepsRelativeInputDuringExpiryAndDisplayChanges() throws Exception {
        normalAirMouse();
        activity.prefs.edit().putBoolean("touchpadPreview",true).apply();
        activity.applyOptions();
        previewFrame();
        Finger one = center(7,root.pad);
        Finger two = new Finger(7,one.x+activity.dp(32),one.y);
        send(ACTION_DOWN,one);
        send(ACTION_MOVE,two);
        send(ACTION_UP,two);
        send(ACTION_DOWN,one);
        send(ACTION_UP,one);
        assertTrue(ByteBuffer.wrap(next(2)).getInt()>0);
        assertArrayEquals(new byte[]{1,1},next(3));
        assertArrayEquals(new byte[]{1,0},next(3));
        send(ACTION_DOWN,one);
        advance(1600);
        assertArrayEquals(new byte[]{1,1},next(3));
        assertNull(getField(root.pad,"desktop"));
        previewFrame();
        activity.displayChanged();
        assertNull(getField(root.pad,"desktop"));
        assertNotNull(previewRequest());
        assertTrue(frames.isEmpty());
        send(ACTION_UP,one);
        assertArrayEquals(new byte[]{1,0},next(3));
        assertTrue(frames.isEmpty());
    }

    @Test public void previewMarginAppliesToAllModesWithoutChangingTouchCoordinatesOrLosingZoom() {
        normalAirMouse();
        for (RemotePad.Mode mode : RemotePad.Mode.values()) {
            root.pad.previewOptions(true,5);
            root.pad.select(mode);
            layout(411,860);
            previewFrame();
            Viewport v = getField(root.pad,"view");
            assertEquals(root.pad.getWidth()*.05f,v.left,.01f);
            if (mode == RemotePad.Mode.DRAW)
                v.zoomPan(v.left+v.width/2,v.top+v.height/2,v.left+v.width/2,v.top+v.height/2,4);
            byte[] before = previewRequest();
            root.pad.previewOptions(true,0);
            assertSame(before,previewRequest());
            assertEquals(0,v.left,.01f);
            assertEquals(.5f,v.desktopX(root.pad.getWidth()/2f),.001f);
            assertEquals(.5f,v.desktopY(root.pad.getHeight()/2f),.001f);
            assertEquals(mode == RemotePad.Mode.DRAW ? .25f : 1f,v.extent,.001f);
            layout(860,411);
            assertEquals(0,v.top,.01f);
            assertEquals(root.pad.getHeight(),v.height,.01f);
            root.pad.previewOptions(true,25);
            assertEquals(root.pad.getHeight()*.25f,v.top,.01f);
        }
        root.pad.select(RemotePad.Mode.PAD);
        assertEquals(1f,ByteBuffer.wrap(previewRequest()).getFloat(8),0f);
        activity.link.disconnect();
        advance(10);
        assertNull(previewRequest());
        assertNull(getField(root.pad,"desktop"));
    }

    private Viewport drawingPreview() {
        root.pad.select(RemotePad.Mode.DRAW);
        layout(411,860);
        root.pad.showFrame(android.graphics.Bitmap.createBitmap(160,90,
                android.graphics.Bitmap.Config.ARGB_8888),0,0,1,1);
        layout(411,860);
        setField(activity.link,"displayed",1); // Allow actual absolute-touch packets.
        return getField(root.pad,"view");
    }

    private Finger previewPoint(Viewport v, int id, float u, float w) {
        return new Finger(id,root.pad.getLeft()+v.left+v.width*u,root.pad.getTop()+v.top+v.height*w);
    }

    @Test public void drawingPanKeepsZoomMovesTheRequestedCropAndNeverInks() throws Exception {
        Viewport v = drawingPreview();
        Finger left = previewPoint(v,2,.4f,.5f), right = previewPoint(v,7,.6f,.5f);
        send(ACTION_DOWN,left);
        send(SECOND_DOWN,left,right);
        send(ACTION_MOVE,previewPoint(v,2,.3f,.5f),previewPoint(v,7,.7f,.5f));
        assertEquals(.5f,v.extent,.0001f);
        // Transition from pinch to parallel movement. A small change in
        // finger spacing should not change zoom or the point under the midpoint.
        left = previewPoint(v,2,.39f,.6f);
        right = previewPoint(v,7,.81f,.6f);
        send(ACTION_MOVE,left,right);
        send(SECOND_UP,left,right);
        send(ACTION_MOVE,previewPoint(v,2,.49f,.65f));
        send(ACTION_UP,left);
        assertEquals(.5f,v.extent,.0001f);
        assertEquals(.2f,v.x,.0001f);
        assertEquals(.2f,v.y,.0001f);
        ByteBuffer crop = ByteBuffer.wrap((byte[])getField(activity.link,"viewport"));
        assertEquals(v.x,crop.getFloat(),0);
        assertEquals(v.y,crop.getFloat(),0);
        assertEquals(v.extent,crop.getFloat(),0);
        assertEquals(v.extent,crop.getFloat(),0);
        assertTrue(root.pad.ink.empty());
        assertTrue(frames.isEmpty());

        Finger point = previewPoint(v,4,.6f,.6f);
        send(ACTION_DOWN,point);
        send(ACTION_UP,point);
        ByteBuffer down = ByteBuffer.wrap(next(8));
        assertEquals(0,down.get(1));
        assertEquals(.5f,down.getFloat(2),.0001f);
        assertEquals(.5f,down.getFloat(6),.0001f);
        assertEquals(2,next(8)[1]);
        assertTrue(frames.isEmpty());
    }

    @Test public void drawingPanThroughLetterboxDoesNotDriftAndCancelAllowsFreshPinch() {
        Viewport v = drawingPreview();
        v.zoomPan(v.left+v.width/2,v.top+v.height/2,v.left+v.width/2,v.top+v.height/2,4);
        Finger left = previewPoint(v,2,.4f,.5f), right = previewPoint(v,7,.6f,.5f);
        send(ACTION_DOWN,left);
        send(SECOND_DOWN,left,right);
        send(ACTION_MOVE,previewPoint(v,2,.4f,1.1f),previewPoint(v,7,.6f,1.1f));
        send(ACTION_MOVE,previewPoint(v,2,.4f,1.2f),previewPoint(v,7,.6f,1.2f));
        assertEquals(.2f,v.y,.0001f);
        assertEquals(.25f,v.extent,.0001f);
        send(ACTION_CANCEL,left,right);
        send(ACTION_DOWN,left);
        send(SECOND_DOWN,left,right);
        send(ACTION_MOVE,previewPoint(v,2,.3f,.5f),previewPoint(v,7,.7f,.5f));
        assertEquals(.125f,v.extent,.0001f);
        send(ACTION_CANCEL,left,right);
        assertTrue(root.pad.ink.empty());
        assertTrue(frames.isEmpty());
    }

    @Test public void drawingKeepsNativeMultitouchWhenLocalZoomIsOff() throws Exception {
        Viewport v = drawingPreview();
        root.pad.localZoom = false;
        Finger left = previewPoint(v,2,.4f,.5f), right = previewPoint(v,7,.6f,.5f);
        send(ACTION_DOWN,left);
        send(SECOND_DOWN,left,right);
        send(SECOND_UP,left,right);
        send(ACTION_UP,left);
        for (int phase : new int[]{0,0,2,2}) assertEquals(phase,next(8)[1]);
        assertTrue(frames.isEmpty());
    }

    @Test public void customPlacementKeepsPreviewAndGamepadUsableAndReturnsOnTouchpad() {
        normalAirMouse();
        Finger middle = center(7,root.pad);
        send(ACTION_DOWN,center(7,root.air));
        advance(1000);
        send(ACTION_MOVE,middle);
        send(ACTION_UP,middle);
        Rect saved = bounds(root.air);
        assertTrue(saved.contains((int)middle.x,(int)middle.y));
        for (RemotePad.Mode mode : List.of(RemotePad.Mode.DRAW,RemotePad.Mode.TOUCH)) {
            root.pad.select(mode);
            for (int[] size : new int[][]{{411,860},{860,411},{720,800}}) {
                layout(size[0],size[1]);
                root.pad.showFrame(android.graphics.Bitmap.createBitmap(160,90,
                        android.graphics.Bitmap.Config.ARGB_8888),0,0,1,1);
                layout(size[0],size[1]);
                Viewport view = getField(root.pad,"view");
                Rect preview = new Rect((int)view.left,(int)view.top,
                        (int)Math.ceil(view.left+view.width),(int)Math.ceil(view.top+view.height));
                preview.offset(root.pad.getLeft(),root.pad.getTop());
                assertFalse(Rect.intersects(bounds(root.air),preview));
                if (mode == RemotePad.Mode.DRAW)
                    assertFalse(Rect.intersects(bounds(root.air),bounds(root.pen)));
            }
        }
        root.pad.select(RemotePad.Mode.PAD);
        activity.prefs.edit().putBoolean("virtualPad",true).apply();
        activity.applyOptions();
        checkGamepadClearance();
        activity.prefs.edit().putBoolean("virtualPad",false).apply();
        activity.applyOptions();
        layout(411,860);
        assertEquals(saved,bounds(root.air));
    }

    @Test public void airClickRetiresLiveCompositionAndWorksWithoutGyro() throws Exception {
        normalAirMouse();
        shadowOf(activity.getSystemService(SensorManager.class)).setForceListenersToFail(true);
        var old = root.pad.onCreateInputConnection(new android.view.inputmethod.EditorInfo());
        assertTrue(old.setComposingText("abc",1));
        next(5);
        Finger aim = center(7,root.air);
        send(ACTION_DOWN,aim);
        send(ACTION_UP,aim);
        assertArrayEquals(new byte[]{1,1},next(3));
        assertArrayEquals(new byte[]{1,0},next(3));
        assertFalse(old.commitText("XYZ",1));
        assertTrue(frames.isEmpty());
    }

    @Test public void independentButtonsSurvivePointerReindexingAndReleaseOnCancel() throws Exception {
        Finger a = button(7, A), b = button(2, B);
        send(ACTION_DOWN, a);
        send(SECOND_DOWN, a, b);
        send(ACTION_POINTER_UP, a, b);
        assertTrue(root.virtualPad.engaged());
        send(ACTION_CANCEL, b);
        assertFalse(root.virtualPad.engaged());
        buttons(4, 12, 8, 0);
    }

    @Test public void gamepadTakesPriorityOverGyroRegardlessOfWhichTouchBeganFirst() throws Exception {
        var sensors = shadowOf(activity.getSystemService(SensorManager.class));
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_GYROSCOPE));
        advance(50);
        Finger air = center(7, root.air), b = button(3, B);
        send(ACTION_DOWN, air);
        send(SECOND_DOWN, air, b);
        send(SECOND_UP, air, b);
        advance(500);
        assertFalse(sensors.hasListener(activity.air));
        send(ACTION_UP, air);
        buttons(8,0);
        send(ACTION_DOWN, air);
        advance(500);
        assertTrue(sensors.hasListener(activity.air));
        send(SECOND_DOWN, air, b);
        assertFalse(sensors.hasListener(activity.air));
        assertFalse(root.air.isPressed());
        send(SECOND_UP, air, b);
        assertFalse(sensors.hasListener(activity.air));
        send(ACTION_UP, air);
        send(ACTION_DOWN, b);
        send(SECOND_DOWN, b, air);
        assertFalse(sensors.hasListener(activity.air));
        send(ACTION_CANCEL, b, air);
        buttons(8, 0, 8, 0);
    }

    @Test public void displayChangeKeepsStickActiveButFocusLossReleasesIt() throws Exception {
        Finger left = button(3, LEFT);
        send(ACTION_DOWN, left);
        send(ACTION_MOVE, new Finger(left.id, left.x + pad.get(LEFT).w, left.y));
        assertEquals(1f, ByteBuffer.wrap(next(11)).getFloat(4), 0);
        activity.displayChanged();
        assertTrue(root.virtualPad.engaged());
        assertTrue(frames.isEmpty());
        activity.onWindowFocusChanged(false);
        assertFalse(root.virtualPad.engaged());
        assertArrayEquals(new byte[28], next(11));
        next(7); // Global input release.
        send(ACTION_UP, left);
        buttons();
    }

    @Test public void unusedSpaceTapsNormallyButNeverLeaksDuringGamepadUse() throws Exception {
        Finger blank = center(2, root.pad), a = button(8, A);
        send(ACTION_DOWN, blank);
        send(ACTION_UP, blank);
        assertArrayEquals(new byte[]{1,1}, next(3));
        assertArrayEquals(new byte[]{1,0}, next(3));
        send(ACTION_DOWN, blank);
        send(SECOND_DOWN, blank, a);
        send(SECOND_UP, blank, a);
        send(ACTION_UP, blank);
        buttons(4, 0);
        send(ACTION_DOWN, a);
        send(SECOND_DOWN, a, blank);
        send(SECOND_UP, a, blank);
        send(ACTION_UP, a);
        buttons(4, 0);
    }

    // Stub both transports at the socket boundary. The TV driver handles commands
    // normally, but never opens the test socket or starts a discovery thread.
    private TvClient tv(boolean lg) throws Exception {
        TvClient tv = getField(activity.tv,"client");
        tv.selected = new TvClient.Device("192.168.10.20",lg,"Living room","");
        tv.connected = true;
        var socket = new TvSocket(TvProtocol.endpoint(tv.selected.host,lg,""),"",
                new android.os.Handler(Looper.getMainLooper()),tv);
        setField(tv,"primary",socket);
        return tv;
    }

    @Test public void tvVolumeAndQuickControlsDoNotReleaseHeldGamepad() throws Exception {
        TvClient tv = tv(false);
        shadowOf(Looper.getMainLooper()).idle();
        layout(411,860);
        Finger x = button(9,X), toggle = center(3,root.tv);
        send(ACTION_DOWN,x);
        send(SECOND_DOWN,x,toggle);
        send(SECOND_UP,x,toggle);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(View.VISIBLE,root.tvQuick.getVisibility());
        assertTrue("After opening TV controls",root.virtualPad.engaged());
        Finger mute = new Finger(4,root.tvQuick.getLeft()+root.tvQuick.getWidth()*.30f,
                root.tvQuick.getTop()+root.tvQuick.getHeight()*.50f);
        send(SECOND_DOWN,x,mute);
        send(SECOND_UP,x,mute);
        var vol = new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_VOLUME_UP);
        assertFalse(activity.tv.volumeKey(vol));
        activity.prefs.edit().putBoolean("tvVolumeKeys",true).apply();
        assertTrue(activity.dispatchKeyEvent(vol));
        assertTrue(root.virtualPad.engaged());
        assertTrue(activity.link.connected());
        assertTrue(tv.connected);
        send(ACTION_UP,x);
        buttons(16,0);
        tv.disconnect();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(activity.tv.volumeKey(vol));
        assertEquals(View.INVISIBLE,root.tvQuick.getVisibility());
        assertTrue(activity.link.connected());
    }

    @Test public void fullTvRemotePreservesDrawingAndIgnoresPcDisconnect() throws Exception {
        TvClient tv = tv(true);
        root.pad.select(RemotePad.Mode.DRAW);
        layout(411,860);
        assertFalse(Rect.intersects(bounds(root.pen),bounds(root.tv)));
        root.tv.performLongClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(activity.tv.showing());
        assertEquals(RemotePad.Mode.DRAW, root.pad.mode);
        assertTrue(activity.link.connected());
        activity.link.disconnect();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(tv.connected);
        assertTrue(activity.tv.showing());
        android.app.Dialog dialog = getField(activity.tv,"panel");
        dialog.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(activity.tv.showing());
        assertTrue(tv.connected);
    }

    @Test public void keyboardClickWorksDuringAPressAndPadStaysOffUntilImeHides() throws Exception {
        layout(860,411);
        Finger x = button(9, X), keyboard = center(3, root.keyboard);
        send(ACTION_DOWN, x);
        send(SECOND_DOWN, x, keyboard);
        send(SECOND_UP, x, keyboard);
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(root.virtualPad.engaged());
        assertEquals(View.GONE, root.virtualPad.getVisibility());
        send(ACTION_UP, x);
        buttons(16, 0);
        activity.imeVisibility(true);
        layout(860,411);
        assertTrue(root.keyboard.isSelected());
        assertFalse(root.virtualPad.hit(x.x-root.virtualPad.getLeft(), x.y-root.virtualPad.getTop()));
        send(ACTION_DOWN, x);
        send(ACTION_CANCEL, x);
        buttons();
        activity.imeVisibility(false);
        layout(860,411);
        send(ACTION_DOWN, x);
        send(ACTION_UP, x);
        buttons(16, 0);
    }

    @Test public void windowsKeyboardHintAlsoReleasesHeldButtons() throws Exception {
        Finger y = button(12, Y);
        send(ACTION_DOWN, y);
        activity.keyboardHint(true);
        assertFalse(root.virtualPad.engaged());
        assertEquals(View.GONE, root.virtualPad.getVisibility());
        buttons(32, 0);
        activity.imeVisibility(true);
        activity.imeVisibility(false);
        assertEquals(View.VISIBLE, root.virtualPad.getVisibility());
    }

    @Test public void clickingElsewhereRetiresLiveCorrectionsBeforeMovingCaret() throws Exception {
        var old = root.pad.onCreateInputConnection(new android.view.inputmethod.EditorInfo());
        assertTrue(old.setComposingText("abc",1));
        assertArrayEquals(new byte[]{97,98,99},next(5));
        Finger blank = center(2, root.pad);
        send(ACTION_DOWN, blank);
        send(ACTION_UP, blank);
        next(3);
        next(3);
        assertFalse(old.commitText("XYZ",1));
        assertTrue(frames.isEmpty());
    }

    @Test public void manualKeyboardSurvivesOptionalFocusHints() throws Exception {
        activity.prefs.edit().putBoolean("autoIme",false).commit();
        activity.keyboardHint(true);
        assertEquals(View.VISIBLE,root.virtualPad.getVisibility());
        root.keyboard.performClick();
        activity.imeVisibility(true);
        activity.prefs.edit().putBoolean("autoIme",true).commit();
        activity.keyboardHint(true);
        activity.keyboardHint(false);
        assertTrue(frames.isEmpty());
        assertEquals(View.GONE,root.virtualPad.getVisibility());
        activity.imeVisibility(false);
        assertEquals(View.VISIBLE,root.virtualPad.getVisibility());
    }

    @Test public void overlayOnlyAppearsOnConnectedTouchpad() throws Exception {
        root.pad.select(RemotePad.Mode.TOUCH);
        assertEquals(View.GONE,root.virtualPad.getVisibility());
        root.pad.select(RemotePad.Mode.DRAW);
        assertEquals(View.GONE,root.virtualPad.getVisibility());
        root.pad.select(RemotePad.Mode.PAD);
        assertEquals(View.VISIBLE,root.virtualPad.getVisibility());
        activity.link.disconnect();
        activity.refreshOverlay();
        assertEquals(View.GONE,root.virtualPad.getVisibility());
    }

    private Sensor orientation;
    private long motionTime = 1_000_000_000L;

    private void airSample(Sensor sensor, boolean moved) {
        var e = org.robolectric.shadows.ShadowSensorManager.createSensorEvent(4);
        e.sensor = sensor;
        motionTime = Math.max(motionTime,SystemClock.elapsedRealtimeNanos());
        e.timestamp = motionTime += 20_000_000L;
        // Express the same rightward and downward excursion in the sensor
        // frame for each rotation. (rx, ry) is the screen's right edge.
        int rotation = root.getDisplay().getRotation();
        int rx = rotation == 0 ? 1 : rotation == 2 ? -1 : 0;
        int ry = rotation == 1 ? 1 : rotation == 3 ? -1 : 0;
        if (sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            e.values[0] = -rx - 2*ry;
            e.values[1] = -ry + 2*rx;
        } else {
            e.values[0] = moved ? -.04f*rx : 0;
            e.values[1] = moved ? -.04f*ry : 0;
            e.values[2] = moved ? -.06f : 0;
            e.values[3] = moved ? (float)Math.sqrt(1 - .04f*.04f - .06f*.06f) : 1;
        }
        activity.air.onSensorChanged(e);
    }

    private ByteBuffer airMotionAfterAnchor(Sensor sensor) throws Exception {
        airSample(sensor,false);
        activity.link.reset();
        next(7); // The first sample must not generate a jump.
        airSample(sensor,true);
        activity.link.reset();
        ByteBuffer motion = ByteBuffer.wrap(next(2));
        next(7);
        assertTrue(frames.isEmpty());
        return motion;
    }

    private void checkAirPitch(int type) throws Exception {
        var sensor = ShadowSensor.newInstance(type);
        shadowOf(activity.getSystemService(SensorManager.class)).addSensor(sensor);
        var config = root.getResources().getConfiguration();
        int original = config.orientation;
        try {
            assertTrue(activity.air.start());
            assertTrue(activity.air.inverted(AirMouse.Direction.INNER_PORTRAIT));
            int x = 0, y = 0;
            // Keep the sensor rotation constant to model a change in display
            // shape while the button stays held. Every switch must re-anchor.
            for (int i=0; i<4; i++) {
                config.orientation = i % 2 == 0 ? Configuration.ORIENTATION_LANDSCAPE
                        : Configuration.ORIENTATION_PORTRAIT;
                if (i == 3) {
                    activity.prefs.edit().putBoolean("invertPortraitY",false).apply();
                    activity.applyOptions();
                    assertFalse(activity.air.inverted(AirMouse.Direction.INNER_PORTRAIT));
                    activity.air.stop();
                    assertTrue(activity.air.start());
                }
                var motion = airMotionAfterAnchor(sensor);
                if (i == 0) {
                    x = motion.getInt(0);
                    y = motion.getInt(4);
                    assertTrue(x > 0 && y > 0);
                }
                assertEquals(x,motion.getInt(0));
                assertEquals(i == 1 ? -y : y,motion.getInt(4));
            }
        } finally {
            activity.air.stop();
            config.orientation = original;
        }
    }

    @Test public void portraitAirMouseChangesOnlyPitch() throws Exception {
        checkAirPitch(Sensor.TYPE_GAME_ROTATION_VECTOR);
    }

    @Test public void portraitAirMouseSupportsRotationVector() throws Exception {
        checkAirPitch(Sensor.TYPE_ROTATION_VECTOR);
    }

    @Test public void portraitAirMouseSupportsGyroFallback() throws Exception {
        checkAirPitch(Sensor.TYPE_GYROSCOPE);
    }

    private void foldScreen(boolean cover, int rotation) {
        // SM-F971B cover = 1972 / 1248 = 1.58, below dev.12's 1.6 cutoff.
        // Keep the display ID and activity bounds fixed. Exercise both orders
        // of the physical dimensions independently of the visible orientation.
        var display = root.getDisplay();
        int shorter = cover ? 1248 : 1848;
        int longer = cover ? 1972 : 2448;
        var mode = ShadowDisplayManager.ModeBuilder.modeBuilder(display.getMode().getModeId())
                .setWidth(rotation < 2 ? shorter : longer)
                .setHeight(rotation < 2 ? longer : shorter).setRefreshRate(60f).build();
        ShadowDisplayManager.setSupportedModes(display.getDisplayId(),mode);
        shadowOf(display).setRotation(rotation);
        root.getResources().getConfiguration().orientation = (rotation & 1) != 0
                ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
    }

    private void assertFoldMotion(Sensor sensor, boolean cover, int rotation, int x, int y)
            throws Exception {
        foldScreen(cover,rotation);
        var motion = airMotionAfterAnchor(sensor);
        String context = (cover ? "cover" : "inner") + " at " + rotation*90;
        assertEquals(context + " horizontal",x,motion.getInt(0));
        assertEquals(context + " vertical",y,motion.getInt(4));
    }

    private void checkFoldPitch(int type) throws Exception {
        ShadowBuild.setManufacturer("samsung");
        ShadowBuild.setModel("SM-F971B");
        Sensor sensor = ShadowSensor.newInstance(type);
        shadowOf(activity.getSystemService(SensorManager.class)).addSensor(sensor);
        foldScreen(false,1);
        assertTrue(activity.air.start());
        try {
            var innerLandscape = airMotionAfterAnchor(sensor);
            int x = innerLandscape.getInt(0), y = innerLandscape.getInt(4);
            assertTrue(x > 0 && y > 0);
            assertFoldMotion(sensor,true,1,x,-y);
            assertFoldMotion(sensor,true,3,x,-y);
            assertFoldMotion(sensor,false,3,x,y);
            assertFoldMotion(sensor,false,2,x,-y);
            assertFoldMotion(sensor,true,2,x,y);
            assertFoldMotion(sensor,true,0,x,y);
            assertFoldMotion(sensor,false,0,x,-y);

            // Both portrait modes now share a polarity. Folding still needs a
            // fresh anchor, and the override must leave inner landscape alone.
            activity.prefs.edit().putBoolean("invertCoverPortraitY",true).apply();
            activity.applyOptions();
            assertFoldMotion(sensor,true,0,x,-y);
            assertFoldMotion(sensor,false,1,x,y);
            activity.prefs.edit().putBoolean("invertCoverLandscapeY",false)
                    .putBoolean("invertLandscapeY",true).apply();
            activity.applyOptions();
            assertFoldMotion(sensor,true,1,x,y);
            assertFoldMotion(sensor,false,1,x,-y);
        } finally {
            activity.air.stop();
        }
    }

    @Test public void foldCoverPitchWithGameRotationVector() throws Exception {
        checkFoldPitch(Sensor.TYPE_GAME_ROTATION_VECTOR);
    }

    @Test public void foldCoverPitchWithRotationVector() throws Exception {
        checkFoldPitch(Sensor.TYPE_ROTATION_VECTOR);
    }

    @Test public void foldCoverPitchWithGyroFallback() throws Exception {
        checkFoldPitch(Sensor.TYPE_GYROSCOPE);
    }

    private ByteBuffer aimWithThumb(Sensor sensor) throws Exception {
        Finger aim = center(7,root.air);
        send(ACTION_DOWN,aim);
        try {
            assertTrue(root.air.isPressed());
            advance(500);
            assertTrue(shadowOf(activity.getSystemService(SensorManager.class)).hasListener(activity.air));
            return airMotionAfterAnchor(sensor);
        } finally {
            send(ACTION_UP,aim);
            assertTrue("Aiming must not click on release",frames.isEmpty());
        }
    }

    private static void assertActive(AlertDialog sheet, String label, boolean inverted) {
        var matches = new ArrayList<View>();
        String text = "Active · " + label + (inverted ? " · inverted" : " · normal");
        sheet.getWindow().getDecorView().findViewsWithText(matches,text,View.FIND_VIEWS_WITH_TEXT);
        assertTrue(text,matches.stream().anyMatch(v -> v instanceof TextView t && text.contentEquals(t.getText())));
    }

    private void checkCoverSwitch(int rotation) throws Exception {
        ShadowBuild.setManufacturer("samsung");
        ShadowBuild.setModel("SM-F971B");
        var sensor = ShadowSensor.newInstance(Sensor.TYPE_GAME_ROTATION_VECTOR);
        shadowOf(activity.getSystemService(SensorManager.class)).addSensor(sensor);
        foldScreen(false,rotation);
        ByteBuffer inner = aimWithThumb(sensor);
        foldScreen(true,rotation);
        ByteBuffer before = aimWithThumb(sensor);

        activity.options.show();
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog sheet = ShadowAlertDialog.getLatestAlertDialog();
        String label = rotation == 0 ? "Cover screen · portrait" : "Cover screen · landscape";
        var matches = new ArrayList<View>();
        sheet.getWindow().getDecorView().findViewsWithText(matches,label,View.FIND_VIEWS_WITH_TEXT);
        Switch direction = (Switch)matches.stream().filter(v -> v instanceof Switch).findFirst().orElseThrow();
        assertEquals(rotation == 1,direction.isChecked());
        assertActive(sheet,label,direction.isChecked());
        direction.performClick();
        assertActive(sheet,label,direction.isChecked());
        sheet.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(activity.options.showing());

        ByteBuffer after = aimWithThumb(sensor);
        assertTrue(before.getInt(0) > 0 && before.getInt(4) != 0);
        assertEquals(label,before.getInt(0),after.getInt(0));
        assertEquals(label,-before.getInt(4),after.getInt(4));
        foldScreen(false,rotation);
        assertEquals(inner,aimWithThumb(sensor));
    }

    @Test public void fold8PortraitSwitchReversesOnlyVerticalMotionOnCover() throws Exception {
        checkCoverSwitch(0);
    }

    @Test public void fold8LandscapeSwitchReversesOnlyVerticalMotionOnCover() throws Exception {
        checkCoverSwitch(1);
    }

    @Test public void screenOverrideSelectsTheSameDirectionInTheMenuAndMousePackets() throws Exception {
        ShadowBuild.setModel("SM-F971B");
        Sensor sensor = ShadowSensor.newInstance(Sensor.TYPE_GAME_ROTATION_VECTOR);
        shadowOf(activity.getSystemService(SensorManager.class)).addSensor(sensor);
        foldScreen(false,0);
        ByteBuffer inner = aimWithThumb(sensor);
        activity.options.show();
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog sheet = ShadowAlertDialog.getLatestAlertDialog();
        assertActive(sheet,"Inner screen · portrait",true);
        foldScreen(true,1);
        activity.onConfigurationChanged(root.getResources().getConfiguration());
        shadowOf(Looper.getMainLooper()).idle();
        assertActive(sheet,"Cover screen · landscape",true);
        foldScreen(false,0);
        activity.onConfigurationChanged(root.getResources().getConfiguration());
        shadowOf(Looper.getMainLooper()).idle();
        var matches = new ArrayList<View>();
        sheet.getWindow().getDecorView().findViewsWithText(matches,"Air mouse screen",View.FIND_VIEWS_WITH_TEXT);
        matches.stream().filter(v -> v instanceof android.widget.Button).findFirst().orElseThrow().performClick();
        shadowOf(Looper.getMainLooper()).idle();
        var list = ShadowAlertDialog.getLatestAlertDialog().getListView();
        assertEquals("Cover screen",list.getItemAtPosition(1));
        list.performItemClick(list.getAdapter().getView(1,null,list),1,1);
        shadowOf(Looper.getMainLooper()).idle();
        assertActive(sheet,"Cover screen · portrait",false);
        sheet.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        ByteBuffer forced = aimWithThumb(sensor);
        assertEquals(inner.getInt(0),forced.getInt(0));
        assertEquals(-inner.getInt(4),forced.getInt(4));
        activity.prefs.edit().putInt(AirMouse.PANEL_KEY, AirMouse.AUTO).apply();
        activity.applyOptions();
        assertEquals(inner,aimWithThumb(sensor));
    }

    private void profile(String id) {
        orientation = ShadowSensor.newInstance(Sensor.TYPE_GAME_ROTATION_VECTOR);
        shadowOf(activity.getSystemService(SensorManager.class)).addSensor(orientation);
        var profiles = GyroProfiles.load(activity.prefs);
        profiles.selected = id;
        profiles.save(activity.prefs);
        activity.applyOptions();
        layout(411,860);
        assertTrue(root.virtualPad.motion.configured());
    }

    private void pose(double yaw, double roll) {
        var e = org.robolectric.shadows.ShadowSensorManager.createSensorEvent(4);
        e.sensor = orientation;
        e.timestamp = motionTime += 20_000_000L;
        e.values[1] = (float)Math.sin(-Math.toRadians(yaw)/2);
        e.values[2] = (float)Math.sin(-Math.toRadians(roll)/2);
        e.values[3] = (float)Math.cos(Math.toRadians(yaw+roll)/2);
        root.virtualPad.motion.onSensorChanged(e);
    }

    @Test public void wheelMixesHandsAndSensorThenReturnsToNeutral() throws Exception {
        profile("wheel");
        pose(0,0);
        pose(0,22.5);
        var wheel = ByteBuffer.wrap(next(11));
        assertEquals(0,wheel.getInt());
        assertEquals(.47917f,wheel.getFloat(),.001f);
        Finger b = button(8,B), center = center(7,root.air);
        send(ACTION_DOWN,b);
        var mixed = ByteBuffer.wrap(next(11));
        assertEquals(8,mixed.getInt());
        assertEquals(.47917f,mixed.getFloat(),.001f);
        send(SECOND_DOWN,b,center);
        buttons(8);
        send(SECOND_UP,b,center);
        pose(0,22.5);
        buttons();
        pose(0,-25);
        assertEquals(-1f,ByteBuffer.wrap(next(11)).getFloat(4),.0001f);
        send(ACTION_UP,b);
        assertEquals(-1f,ByteBuffer.wrap(next(11)).getFloat(4),.0001f);
        activity.imeVisibility(true);
        assertFalse(root.virtualPad.motion.configured());
        buttons(0);
        pose(0,0);
        buttons();
        activity.imeVisibility(false);
        assertTrue(root.virtualPad.motion.configured());
        pose(0,20);
        buttons(); // first sample after resuming establishes the new neutral
    }

    @Test public void holdMouseStillAimsWhenFiringAndSuspendsOnRelease() throws Exception {
        profile("hold");
        Finger aim = center(7,root.air), fire = button(8,A);
        send(ACTION_DOWN,aim);
        send(SECOND_DOWN,aim,fire);
        assertTrue(root.air.isPressed());
        assertTrue(root.virtualPad.motion.mixer().active());
        buttons(4);
        pose(0,0);
        pose(1.8,0);
        send(SECOND_UP,aim,fire); // drains the mouse before submitting button release
        var motion = ByteBuffer.wrap(next(2));
        assertTrue(motion.getInt()>0);
        assertEquals(0,motion.getInt());
        buttons(0);
        send(ACTION_UP,aim);
        assertFalse(root.virtualPad.motion.mixer().active());
        pose(3.6,0);
        activity.link.reset();
        next(7);
        assertTrue(frames.isEmpty());
    }

    @Test public void failedSensorLeavesManualControlsUsable() throws Exception {
        shadowOf(activity.getSystemService(SensorManager.class)).setForceListenersToFail(true);
        var profiles = GyroProfiles.load(activity.prefs);
        profiles.selected = "wheel";
        profiles.save(activity.prefs);
        activity.applyOptions();
        assertFalse(root.virtualPad.motion.configured());
        Finger b = button(8,B);
        send(ACTION_DOWN,b);
        send(ACTION_UP,b);
        buttons(8,0);
    }

    @Test public void sensorLossStopsSteeringWhileKeepingHeldButtons() throws Exception {
        profile("wheel");
        Finger a = button(5,A);
        send(ACTION_DOWN,a);
        buttons(4);
        pose(0,0);
        pose(0,-12);
        assertTrue(ByteBuffer.wrap(next(11)).getFloat(4)<0);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(260));
        buttons(4);
        send(ACTION_UP,a);
        buttons(0);
    }
}
