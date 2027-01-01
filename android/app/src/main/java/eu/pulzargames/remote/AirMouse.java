package eu.pulzargames.remote;

import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.Display;
import android.view.View;

import java.util.EnumSet;

final class AirMouse implements SensorEventListener {
    // The menu and the sensor path share the same preference keys and defaults.
    enum Direction {
        COVER_PORTRAIT("Cover screen · portrait", "invertCoverPortraitY", false),
        COVER_LANDSCAPE("Cover screen · landscape", "invertCoverLandscapeY", true),
        INNER_PORTRAIT("Inner screen · portrait", "invertPortraitY", true),
        INNER_LANDSCAPE("Inner screen · landscape", "invertLandscapeY", false);

        final String label, key;
        final boolean initial;
        Direction(String label, String key, boolean initial) {
            this.label = label;
            this.key = key;
            this.initial = initial;
        }
    }

    static final String PANEL_KEY = "airMousePanel";
    static final int AUTO = 0, COVER = 1, INNER = 2;
    private static final int TAP_MS = 250;
    // At default gain 1100 units correspond to one radian near the anchor.
    private static final float TAP_SLOP = 9f; // about half a degree
    private int panel;
    private final EnumSet<Direction> inversions = EnumSet.noneOf(Direction.class);
    private final SensorManager sensors;
    private final View display;
    private final Link link;
    private final AimProjection projection = new AimProjection();
    private final float[] matrix = new float[9];
    private Sensor active;
    private long tapUntil = -1;
    private int pendingX, pendingY;
    private Direction lastDirection;
    private boolean lastCover, invertedY;
    float gain;
    boolean point = true;

    AirMouse(View owner, Link link) {
        display = owner;
        this.link = link;
        sensors = owner.getContext().getSystemService(SensorManager.class);
    }

    private boolean listen(int type) {
        Sensor sensor = sensors.getDefaultSensor(type);
        if (sensor == null || !sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)) return false;
        active = sensor;
        return true;
    }

    boolean start() {
        stop();
        // Prefer short-term relative orientation so a nearby magnet cannot pull aim.
        return (point && (listen(Sensor.TYPE_GAME_ROTATION_VECTOR) || listen(Sensor.TYPE_ROTATION_VECTOR)))
                || listen(Sensor.TYPE_GYROSCOPE);
    }

    boolean startPress(long downTime) {
        boolean listening = start();
        tapUntil = downTime + TAP_MS;
        return listening;
    }

    boolean canTap(long upTime) { return upTime <= tapUntil; }

    void dismissTap() {
        tapUntil = -1;
        pendingX = pendingY = 0;
    }

    void stop() {
        dismissTap();
        if (active != null) sensors.unregisterListener(this);
        active = null;
        projection.reset();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    static boolean isGalaxyFold() {
        return Build.MODEL.startsWith("SM-F9");
    }

    void loadDirections(SharedPreferences prefs) {
        int saved = prefs.getInt(PANEL_KEY, AUTO);
        panel = isGalaxyFold() && (saved == COVER || saved == INNER) ? saved : AUTO;
        inversions.clear();
        for (Direction d : Direction.values())
            if (prefs.getBoolean(d.key,d.initial)) inversions.add(d);
    }

    int panel() { return panel; }
    boolean inverted(Direction direction) { return inversions.contains(direction); }

    private static boolean detectCover(Display screen) {
        if (!isGalaxyFold() || screen == null) return false;
        if (screen.getDisplayId() != Display.DEFAULT_DISPLAY &&
                (screen.getFlags() & Display.FLAG_PRESENTATION) != 0) return false;
        // The Fold8 (SM-F971) cover is 1972/1248 = 1.580, and the inner
        // display is 2448/1848 = 1.325. The old 1.6 cutoff missed the cover.
        // Physical dimensions are independent of rotation and split-screen size.
        Display.Mode mode = screen.getMode();
        int w = mode.getPhysicalWidth(), h = mode.getPhysicalHeight();
        int shorter = Math.min(w, h);
        return shorter > 0 && Math.max(w, h) >= 1.5f * shorter;
    }

    private Direction resolve(boolean detectedCover) {
        boolean cover = panel == COVER || (panel == AUTO && detectedCover);
        boolean portrait = display.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        if (cover) return portrait ? Direction.COVER_PORTRAIT : Direction.COVER_LANDSCAPE;
        return portrait ? Direction.INNER_PORTRAIT : Direction.INNER_LANDSCAPE;
    }

    Direction activeDirection() { return resolve(detectCover(display.getDisplay())); }

    @Override public void onSensorChanged(SensorEvent event) {
        if (active == null || event.sensor != active || !link.connected()) return;
        Display screen = display.getDisplay();
        if (screen == null) return;
        int rotation = screen.getRotation();
        boolean cover = detectCover(screen);
        Direction direction = resolve(cover);
        boolean invert = inverted(direction);
        // Changing panels can change the sensor frame even when rotation and
        // the user's chosen direction are unchanged. Discard the previous aim.
        if (cover != lastCover || direction != lastDirection || invertedY != invert) {
            pendingX = pendingY = 0;
            lastCover = cover;
            lastDirection = direction;
            invertedY = invert;
            projection.reset();
        }
        if (active.getType() == Sensor.TYPE_GYROSCOPE)
            projection.tilt(event.values[0],event.values[1],rotation,event.timestamp,gain);
        else {
            SensorManager.getRotationMatrixFromVector(matrix,event.values);
            projection.aim(matrix,rotation,event.timestamp,gain);
        }
        // Apply pitch exactly once for both the fused and fallback sensor paths.
        int dx = projection.x, dy = invertedY ? -projection.y : projection.y;
        if (tapUntil >= 0) {
            // Absorb the small wobble from tapping the glass. Once aim wins,
            // send the entire displacement and never click on this release.
            pendingX += dx;
            pendingY += dy;
            if (SystemClock.uptimeMillis() <= tapUntil && Math.hypot(pendingX,pendingY) < TAP_SLOP * gain)
                return;
            dx = pendingX;
            dy = pendingY;
            dismissTap();
        }
        if (dx != 0 || dy != 0) link.move(dx,dy);
    }
}
