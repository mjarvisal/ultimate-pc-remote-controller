package eu.pulzargames.remote;

/**
 * Intersect the ray through the centre of the display's top edge with a plane
 * perpendicular to the initial aim. All vectors are in Android world axes.
 * Releasing and holding again anchors a new plane at the current cursor.
 */
final class AimProjection {
    private int orientation = -1;
    private float fx, fy, fz, rx, ry, rz, ux, uy, uz, lastX, lastY;
    private long previous;
    private float carryX, carryY;
    int x, y;

    void reset() {
        orientation = -1;
        previous = 0;
        carryX = carryY = 0;
        x = y = 0;
    }

    private float step(long time, int rotation) {
        float dt = (time - previous) * 1e-9f;
        boolean anchor = previous == 0 || rotation != orientation || dt <= 0 || dt > .1f;
        previous = time;
        orientation = rotation;
        x = y = 0;
        if (anchor) carryX = carryY = 0;
        return anchor ? 0 : dt;
    }

    private void delta(float dx, float dy, float gain) {
        carryX += dx * 1100f * gain;
        carryY += dy * 1100f * gain;
        x = Math.round(carryX);
        y = Math.round(carryY);
        carryX -= x;
        carryY -= y;
    }

    void aim(float[] m, int rotation, long time, float gain) {
        // At rotations 0/90/180/270 the visible top is +Y/-X/-Y/+X.
        int col = 1 - (rotation & 1);
        int sign = rotation == 0 || rotation == 3 ? 1 : -1;
        float a = sign*m[col], b = sign*m[col+3], c = sign*m[col+6];
        if (!Float.isFinite(a+b+c)) { reset(); return; }
        float depth = a*fx + b*fy + c*fz;
        if (step(time,rotation) != 0 && depth > .60f) {
            float px = (a*rx + b*ry + c*rz) / depth;
            float py = -(a*ux + b*uy + c*uz) / depth;
            float dx = px-lastX, dy = py-lastY;
            if (dx*dx + dy*dy < .16f) {
                lastX = px;
                lastY = py;
                delta(dx,dy,gain);
                return;
            }
        }
        // New hold, display rotation, stale sensor or projection approaching
        // its horizon. Reset locally instead of warping the desktop cursor.
        fx = a; fy = b; fz = c;
        float horizontal = (float)Math.hypot(a,b);
        if (horizontal > .18f) {
            rx = b/horizontal; ry = -a/horizontal; rz = 0;
        } else {
            // At the zenith, gravity cannot distinguish left from right.
            int right = 1-col, rsign = rotation < 2 ? 1 : -1;
            rx = rsign*m[right]; ry = rsign*m[right+3]; rz = rsign*m[right+6];
        }
        ux = ry*c - rz*b; uy = rz*a - rx*c; uz = rx*b - ry*a;
        lastX = lastY = carryX = carryY = 0;
    }

    /** Angular fallback for devices without a fused orientation sensor. */
    void tilt(float pitch, float yaw, int rotation, long time, float gain) {
        float dt = step(time,rotation);
        if (dt == 0 || !Float.isFinite(pitch+yaw) || pitch*pitch+yaw*yaw < .00015f) return;
        float dx = yaw, dy = -pitch;
        switch (rotation) {
            case 1: dx = -pitch; dy = -yaw; break;
            case 2: dx = -yaw; dy = pitch; break;
            case 3: dx = pitch; dy = yaw; break;
        }
        delta(dx*dt,dy*dt,gain);
    }
}
