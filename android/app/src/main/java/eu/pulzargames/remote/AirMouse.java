package eu.pulzargames.remote;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.View;

final class AirMouse implements SensorEventListener {
    private final SensorManager sensors;
    private final View display;
    private final Link link;
    private final AimProjection projection = new AimProjection();
    private final float[] matrix = new float[9];
    private Sensor active;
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

    void stop() {
        if (active != null) sensors.unregisterListener(this);
        active = null;
        projection.reset();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override public void onSensorChanged(SensorEvent event) {
        if (active == null || event.sensor != active || !link.connected() || display.getDisplay() == null) return;
        int rotation = display.getDisplay().getRotation();
        if (active.getType() == Sensor.TYPE_GYROSCOPE)
            projection.tilt(event.values[0],event.values[1],rotation,event.timestamp,gain);
        else {
            SensorManager.getRotationMatrixFromVector(matrix,event.values);
            projection.aim(matrix,rotation,event.timestamp,gain);
        }
        if (projection.x != 0 || projection.y != 0) link.move(projection.x,projection.y);
    }
}
