package eu.pulzargames.remote;

import java.util.Arrays;

/**
 * Display-relative motion. Hold any pose to calibrate. Turning the face of the
 * display to the right (looking through it), raising its top edge, and turning
 * it clockwise give positive yaw, pitch and roll. The display frame keeps
 * these controls independent even when held flat.
 */
final class MotionAxes {
    static final int YAW = 0, PITCH = 1, ROLL = 2;
    final float[] angles = new float[3]; // degrees relative to the neutral pose
    final float[] rates = new float[3];  // body angular velocity in degrees per second

    private static final long GAP_NS = 100_000_000L;
    private static final double ANGLE_NOISE = .075, RATE_NOISE = .7;
    private final double[] neutral = new double[9], sample = new double[9];
    private final double[] previous = new double[9], pose = new double[9], step = new double[9];
    private long lastTime = -1;
    private int display;
    private boolean raw;

    void reset() {
        lastTime = -1;
        Arrays.fill(angles, 0);
        Arrays.fill(rates, 0);
        Arrays.fill(previous, 0);
        previous[0] = previous[4] = previous[8] = 1;
    }

    private boolean invalid() {
        reset();
        return false;
    }

    private double elapsed(boolean gyro, int rotation, long timeNs) {
        if (lastTime != -1 && raw == gyro && display == rotation && timeNs <= lastTime) return -1;
        if (lastTime == -1 || raw != gyro || display != rotation || timeNs - lastTime > GAP_NS) reset();
        double dt = lastTime == -1 ? 0 : (timeNs - lastTime) * 1e-9;
        raw = gyro;
        display = rotation;
        lastTime = timeNs;
        return dt;
    }

    // Row-major device-to-world orientation from SensorManager.getRotationMatrixFromVector.
    boolean orientation(float[] matrix, int rotation, long timeNs) {
        if (matrix == null || matrix.length != 9 || rotation < 0 || rotation > 3 || timeNs < 0)
            return invalid();
        // Display right is +X,+Y,-X,-Y. Display up is +Y,-X,-Y,+X.
        int right = rotation & 1;
        int rs = rotation < 2 ? 1 : -1;
        int us = rotation == 0 || rotation == 3 ? 1 : -1;
        for (int i = 0; i < 9; i += 3) {
            sample[i] = rs * matrix[i + right];
            sample[i+1] = us * matrix[i + 1 - right];
            sample[i+2] = matrix[i+2];
        }
        if (!validBasis(sample)) return invalid();
        double dt = elapsed(false, rotation, timeNs);
        if (dt < 0) return false;
        if (dt == 0) {
            System.arraycopy(sample, 0, neutral, 0, 9);
            return true;
        }
        multiply(neutral, sample, pose, true); // neutral transpose cancels world heading and tilt
        multiply(previous, pose, step, true);
        // Extract the short rotation between samples. Differencing Euler angles
        // instead produces rate spikes around the +/-180 seam and vertical pitch.
        double x = step[7] - step[5], y = step[2] - step[6], z = step[3] - step[1];
        double n = Math.sqrt(x*x + y*y + z*z);
        double scale = n < 1e-10 ? 0 : Math.toDegrees(Math.atan2(n, step[0]+step[4]+step[8]-1)) / (n*dt);
        publish(-y*scale, x*scale, -z*scale);
        return true;
    }

    // Gyroscope samples use Android's device axes and radians per second.
    // Relative integration can drift without a fused orientation sensor.
    boolean gyro(float x, float y, float z, int rotation, long timeNs) {
        if (rotation < 0 || rotation > 3 || timeNs < 0 ||
                !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) return invalid();
        double dt = elapsed(true, rotation, timeNs);
        if (dt < 0) return false;
        if (dt == 0) return true;
        double a = quiet(switch (rotation) { case 0 -> x; case 1 -> y; case 2 -> -x; default -> -y; });
        double b = quiet(switch (rotation) { case 0 -> y; case 1 -> -x; case 2 -> -y; default -> x; });
        double c = quiet(z);
        // Rodrigues' formula. Integrate in the moving frame to avoid cross-axis
        // drift from treating three simultaneous rotations as independent totals.
        double speed = Math.sqrt(a*a+b*b+c*c);
        if (speed == 0) {
            Arrays.fill(rates, 0);
            return true;
        }
        double s = Math.sin(speed*dt)/speed, v = (1-Math.cos(speed*dt))/(speed*speed);
        step[0] = 1-v*(b*b+c*c); step[1] = v*a*b-s*c;     step[2] = v*a*c+s*b;
        step[3] = v*a*b+s*c;     step[4] = 1-v*(a*a+c*c); step[5] = v*b*c-s*a;
        step[6] = v*a*c-s*b;     step[7] = v*b*c+s*a;     step[8] = 1-v*(a*a+b*b);
        multiply(previous, step, pose, false);
        publish(Math.toDegrees(-b), Math.toDegrees(a), Math.toDegrees(-c));
        return true;
    }

    private static double quiet(double rad) {
        return Math.abs(rad) < Math.toRadians(RATE_NOISE) ? 0 : rad;
    }

    private void publish(double yawRate, double pitchRate, double rollRate) {
        // pose = Ry(-yaw) Rx(pitch) Rz(-roll). At vertical pitch use the
        // previous yaw, since only a combination of yaw and roll is observable.
        double cos = Math.hypot(pose[3], pose[4]);
        double pitch = Math.toDegrees(Math.atan2(-pose[5], cos));
        double yaw, roll;
        if (cos < 1e-5) {
            yaw = angles[YAW];
            roll = Math.toDegrees(Math.atan2(pose[1], pose[0])) + Math.signum(pitch)*yaw;
        } else {
            yaw = Math.toDegrees(Math.atan2(-pose[2], pose[8]));
            roll = Math.toDegrees(Math.atan2(-pose[3], pose[4]));
            // Choose the equivalent Euler solution nearest the last pose. A
            // pitch sweep through 90 degrees must not flip both other axes.
            double flips = Math.abs(wrap(yaw-angles[YAW])) + Math.abs(wrap(roll-angles[ROLL]));
            if (360 - flips + Math.abs(wrap(180 - pitch - angles[PITCH])) <
                    flips + Math.abs(wrap(pitch - angles[PITCH]))) {
                yaw += 180;
                pitch = 180 - pitch;
                roll += 180;
            }
        }
        output(YAW, yaw, yawRate);
        output(PITCH, pitch, pitchRate);
        output(ROLL, roll, rollRate);
        System.arraycopy(pose, 0, previous, 0, 9);
    }

    private static double wrap(double degrees) {
        return degrees - 360*Math.floor((degrees + 180)/360);
    }

    private void output(int axis, double value, double rate) {
        value = wrap(value);
        boolean atRest = Math.abs(value) < ANGLE_NOISE;
        rates[axis] = Math.abs(rate) < RATE_NOISE || (atRest && angles[axis] == 0) ? 0 : (float)rate;
        angles[axis] = atRest ? 0 : (float)value;
    }

    private static boolean validBasis(double[] m) {
        for (int i=0; i<3; i++) {
            double length = m[i]*m[i]+m[i+3]*m[i+3]+m[i+6]*m[i+6];
            if (!(Math.abs(length-1) < .002)) return false;
        }
        // The third column must be the cross product of the first two.
        return Math.abs(m[3]*m[7] - m[6]*m[4] - m[2]) < .002 &&
                Math.abs(m[6]*m[1] - m[0]*m[7] - m[5]) < .002 &&
                Math.abs(m[0]*m[4] - m[3]*m[1] - m[8]) < .002;
    }

    private static void multiply(double[] a, double[] b, double[] out, boolean transposeA) {
        for (int row = 0; row < 3; row++) {
            int k = transposeA ? row : 3*row, s = transposeA ? 3 : 1;
            for (int j = 0; j < 3; j++)
                out[3*row+j] = a[k]*b[j]+a[k+s]*b[j+3]+a[k+2*s]*b[j+6];
        }
    }
}
