package eu.pulzargames.remote;

public final class AimChecks {
    private static void expect(AimProjection p, int x, int y, String note) {
        if (p.x != x || p.y != y)
            throw new AssertionError(note + " expected " + x + "," + y + " got " + p.x + "," + p.y);
    }

    private static float[] pose(int r, double right, double up, double roll) {
        // Start with the visible top of the display facing north (+Y).
        // Construct the device-to-world axes independently for each orientation.
        double a = Math.sin(right), b = Math.cos(right), s = Math.sin(up), c = Math.cos(up);
        double h = Math.sin(roll), k = Math.cos(roll);
        double[] x = {b*k + a*s*h,-a*k+b*s*h,-c*h};
        double[] y = {a*c,b*c,s};
        double[] z = {b*h-a*s*k,-a*h-b*s*k,c*k};
        float[] m = new float[9];
        for (int i=0;i<3;i++) {
            m[3*i] = (float)switch (r) { case 0 -> x[i]; case 1 -> -y[i]; case 2 -> -x[i]; default -> y[i]; };
            m[3*i+1] = (float)switch (r) { case 0 -> y[i]; case 1 -> x[i]; case 2 -> -y[i]; default -> -x[i]; };
            m[3*i+2] = (float)z[i];
        }
        return m;
    }

    public static void main(String[] args) {
        AimProjection p = new AimProjection();
        long t = 0, tick = 10_000_000;
        for (int r=0;r<4;r++) {
            p.aim(pose(r,0,0,0),r,t+=tick,1);
            expect(p,0,0,"anchor");
            p.aim(pose(r,.10,0,0),r,t+=tick,1);
            expect(p,110,0,"right");
            p.aim(pose(r,.10,0,1.3),r,t+=tick,1);
            expect(p,0,0,"roll");
            p.aim(pose(r,0,.10,.7),r,t+=tick,1);
            expect(p,-110,-110,"return to centre and lift");
            p.aim(pose(r,0,-.10,.7),r,t+=tick,1);
            expect(p,0,220,"down");
            p.aim(pose(r,0,0,0),r,t+=tick*14,1);
            expect(p,0,0,"stale sensor");
            p.aim(pose(r,.10,0,0),r,t+=tick,2);
            expect(p,221,0,"sensitivity");
            p.aim(pose(r,1.55,0,0),r,t+=tick,1);
            expect(p,0,0,"horizon");
            p.reset();
            p.aim(pose(r,0,Math.PI/2,0),r,t+=tick,1);
            expect(p,0,0,"vertical");
            p.aim(pose(r,0,Math.PI/2-.1,0),r,t+=tick,1);
            expect(p,0,110,"vertical fallback");
            p.reset();
            p.aim(pose(r,0,0,0),r,t+=tick,1);
            int sum = 0;
            for (int i=1;i<=100;i++) {
                p.aim(pose(r,i*.0001,0,0),r,t+=tick,1);
                sum += p.x;
            }
            if (sum != 11) throw new AssertionError("lost subpixel movement");
            p.reset();
            p.tilt(0,0,r,t+=tick,1);
            p.tilt(1,2,r,t+=tick,1);
            expect(p,new int[]{22,-11,-22,11}[r],new int[]{-11,-22,11,22}[r],"horizontal inversion");
        }
        System.out.println("Aim checks passed in all four display orientations.");
    }
}
