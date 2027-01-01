package eu.pulzargames.remote;

import android.content.res.Configuration;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.view.Display;
import android.view.View;

final class AirMouse implements SensorEventListener {
    private final SensorManager sensors;
    private final View display;
    private final Link link;
    private final AimProjection projection = new AimProjection();
    private final float[] matrix = new float[9];
    private Sensor active;
    private boolean lastPortrait, lastCover, invertedY;
    float gain;
    boolean point = true;
    boolean invertPortraitY = true;
    boolean invertLandscapeY;
    boolean invertCoverPortraitY;
    boolean invertCoverLandscapeY = true;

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

    void stop() {
        if (active != null) sensors.unregisterListener(this);
        active = null;
        projection.reset();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    static boolean isGalaxyFold() {
        return Build.MODEL.startsWith("SM-F9");
    }

    private static boolean onCover(Display screen) {
        if (!isGalaxyFold() || screen.getDisplayId() != Display.DEFAULT_DISPLAY) return false;
        // Both panels can share the logical display ID. The cover is phone-shaped
        // and the inner panel is nearly square. Read physical pixels so split
        // screen, the keyboard, display zoom and a 90° turn don't change panels.
        Display.Mode mode = screen.getMode();
        int w = mode.getPhysicalWidth(), h = mode.getPhysicalHeight();
        int shorter = Math.min(w, h);
        return shorter > 0 && Math.max(w, h) >= 1.6f * shorter;
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (active == null || event.sensor != active || !link.connected()) return;
        Display screen = display.getDisplay();
        if (screen == null) return;
        int rotation = screen.getRotation();
        boolean cover = onCover(screen);
        boolean portrait = display.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        boolean invert = cover ? (portrait ? invertCoverPortraitY : invertCoverLandscapeY)
                               : (portrait ? invertPortraitY : invertLandscapeY);
        // Changing panels can change the sensor frame even when rotation and
        // the user's chosen direction are unchanged. Discard the previous aim.
        if (cover != lastCover || portrait != lastPortrait || invertedY != invert) {
            lastCover = cover;
            lastPortrait = portrait;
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
        if (projection.x != 0 || projection.y != 0)
            link.move(projection.x, invertedY ? -projection.y : projection.y);
    }
}
