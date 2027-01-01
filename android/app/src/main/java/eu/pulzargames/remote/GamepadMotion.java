package eu.pulzargames.remote;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.view.View;

/** All motion samples and touch reports are processed on the same Android UI thread. */
final class GamepadMotion implements SensorEventListener {
    private final View view;
    private final SensorManager sensors;
    private final GyroMixer mixer;
    private final MotionAxes axes = new MotionAxes();
    private final float[] matrix = new float[9];
    private final Link link;
    private Sensor sensor;
    private GyroProfile profile;
    private int generation = -1;
    private long timestamp, lastEvent;
    private boolean watching;

    GamepadMotion(View view, Link link) {
        this.view = view;
        this.link = link;
        sensors = view.getContext().getSystemService(SensorManager.class);
        mixer = new GyroMixer(new GyroMixer.Sink() {
            @Override public void report(int buttons,float lx,float ly,float rx,float ry,float lt,float rt) {
                if (link.connected()) link.gamepad(buttons,lx,ly,rx,ry,lt,rt);
                if (view instanceof VirtualPad) view.postInvalidateOnAnimation();
            }
            @Override public void move(int x, int y) {
                if (link.connected()) link.move(x,y);
            }
        });
    }

    GyroMixer mixer() { return mixer; }
    boolean configured() { return sensor != null; }
    boolean holdMode() { return configured() && profile.activation == GyroProfile.Activation.HOLD; }

    private boolean listen(int type) {
        Sensor candidate = sensors == null ? null : sensors.getDefaultSensor(type);
        if (candidate == null || !sensors.registerListener(this, candidate, SensorManager.SENSOR_DELAY_GAME))
            return false;
        sensor = candidate;
        return true;
    }

    boolean start(GyroProfile next) {
        if (configured() && profile == next) return true;
        stop();
        if (next == null || next.routes.isEmpty()) return true;
        if (!listen(Sensor.TYPE_GAME_ROTATION_VECTOR) && !listen(Sensor.TYPE_ROTATION_VECTOR)
                && !listen(Sensor.TYPE_GYROSCOPE)) return false;
        profile = next;
        mixer.configure(profile,true);
        return true;
    }

    void stop() {
        if (sensor == null) return;
        sensors.unregisterListener(this);
        sensor = null;
        profile = null;
        view.removeCallbacks(expire);
        watching = false;
        mixer.clear();
        axes.reset();
        timestamp = 0;
    }

    void button(boolean down) {
        if (!configured()) return;
        if (holdMode()) mixer.hold(down);
        else if (down) mixer.center();
    }

    // Neutralize only gyro contributions on an unexpected sensor stall.
    private final Runnable expire = new Runnable() {
        @Override public void run() {
            long remaining = lastEvent + 250 - SystemClock.uptimeMillis();
            if (remaining > 0) { view.postDelayed(this,remaining); return; }
            watching = false;
            if (configured()) mixer.center();
        }
    };

    @Override public void onAccuracyChanged(Sensor sensor,int accuracy) {}

    @Override public void onSensorChanged(SensorEvent event) {
        if (!configured() || event.sensor != sensor || !mixer.active() || !link.connected()
                || !view.hasWindowFocus() || !view.isShown() || view.getDisplay()==null) return;
        if (generation != mixer.generation) {
            axes.reset();
            timestamp = 0;
            generation = mixer.generation;
        }
        int rotation = view.getDisplay().getRotation();
        float dt = (event.timestamp - timestamp)*1e-9f;
        boolean valid;
        if (sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            valid = axes.gyro(event.values[0],event.values[1],event.values[2],rotation,event.timestamp);
        } else {
            SensorManager.getRotationMatrixFromVector(matrix,event.values);
            valid = axes.orientation(matrix,rotation,event.timestamp);
        }
        if (!valid) { mixer.center(); return; }
        lastEvent = SystemClock.uptimeMillis();
        if (!watching) { watching = true; view.postDelayed(expire,250); }
        timestamp = event.timestamp;
        mixer.sample(axes.angles,axes.rates,dt > 0 && dt <= .1f ? dt : .01f);
    }
}
