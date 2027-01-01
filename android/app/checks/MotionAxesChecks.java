package eu.pulzargames.remote;

import static eu.pulzargames.remote.MotionAxes.*;

public final class MotionAxesChecks {
    private static final long DT = 10_000_000L;
    private static int checked;

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checked++;
    }

    private static void near(float got, double expected, double tolerance, String label) {
        check(Math.abs(got-expected) < tolerance, label + " expected " + expected + ", got " + got);
    }

    private static void zero(MotionAxes m) {
        for (int i=0; i<3; i++)
            check(m.angles[i]==0 && m.rates[i]==0, "neutral axis " + i);
    }

    // Independent rotations of the visible screen relative to the neutral pose.
    private static double[] axis(int control, double degrees) {
        double c = Math.cos(Math.toRadians(degrees)), s = Math.sin(Math.toRadians(degrees));
        return switch(control) {
            case YAW -> new double[]{c,0,-s, 0,1,0, s,0,c};
            case PITCH -> new double[]{1,0,0, 0,c,-s, 0,s,c};
            case ROLL -> new double[]{c,s,0, -s,c,0, 0,0,1};
            default -> throw new AssertionError();
        };
    }

    private static double[] product(double[] a, double[] b) {
        double[] r = new double[9];
        for (int i=0; i<3; i++)
            for (int j=0; j<3; j++)
                for (int k=0; k<3; k++) r[i*3+j] += a[i*3+k]*b[k*3+j];
        return r;
    }

    private static double[] pose(double yaw, double pitch, double roll) {
        return product(product(axis(YAW,yaw),axis(PITCH,pitch)),axis(ROLL,roll));
    }

    private static float[] device(double[] neutral, double[] relative, int rotation) {
        double[] world = product(product(neutral,relative),axis(ROLL,rotation*90));
        float[] r = new float[9];
        for (int i=0; i<9; i++) r[i]=(float)world[i];
        return r;
    }

    private static void sample(MotionAxes m, double[] neutral, double[] rel, int rotation, long t) {
        check(m.orientation(device(neutral,rel,rotation),rotation,t),"valid orientation");
    }

    private static void axisOnly(MotionAxes m, int axis, double angle, double rate) {
        for (int i=0; i<3; i++) {
            near(m.angles[i],i==axis ? angle : 0,.002,"angle " + axis + "/" + i);
            near(m.rates[i],i==axis ? rate : 0,.005,"rate " + axis + "/" + i);
        }
    }

    private static void sweep(double[] neutral, int rotation, int control) {
        MotionAxes m = new MotionAxes();
        sample(m,neutral,pose(0,0,0),rotation,0);
        zero(m);
        // Cross both Euler poles and the wrap seam in each direction.
        long t=0;
        for (int sign : new int[]{1,-1}) {
            for (int j=1; j<=180; j++) {
                int degrees=sign*2*j;
                sample(m,neutral,axis(control,degrees),rotation,t+=DT);
                int expected=Math.floorMod(degrees+180,360)-180;
                // Either sign denotes exactly 180 degrees after float conversion.
                if (expected==-180 && m.angles[control] > 0) expected=180;
                axisOnly(m,control,expected,sign*200);
            }
        }
        sample(m,neutral,pose(0,0,0),rotation,t+=DT);
        zero(m);
    }

    private static void compound(double[] neutral, int rotation) {
        MotionAxes m=new MotionAxes();
        sample(m,neutral,pose(0,0,0),rotation,0);
        sample(m,neutral,pose(32,-19,7),rotation,DT);
        sample(m,neutral,pose(32,-19,9),rotation,2*DT);
        near(m.angles[YAW],32,.002,"compound yaw");
        near(m.angles[PITCH],-19,.002,"compound pitch");
        near(m.angles[ROLL],9,.002,"compound roll");
        near(m.rates[YAW],0,.005,"wheel yaw");
        near(m.rates[PITCH],0,.005,"wheel pitch");
        near(m.rates[ROLL],200,.005,"wheel rate");
        // Preserve the measured yaw when pitch passes through a pole.
        for(int p=-20;p>=-120;p--){
            sample(m,neutral,pose(32,p,9),rotation,(long)(-p-17)*DT);
            near(m.angles[YAW],32,.002,"pole yaw");
            near(m.angles[PITCH],p,.002,"pole pitch");
            near(m.angles[ROLL],9,.002,"pole roll");
        }
    }

    private static void raw(int rotation, int axis) {
        MotionAxes m=new MotionAxes();
        double[] display = axis(ROLL,-rotation*90);
        int column = axis==PITCH ? 0 : axis==YAW ? 1 : 2;
        double speed=Math.toRadians(axis==PITCH ? 100 : -100);
        float x=(float)(speed*display[column]),y=(float)(speed*display[3+column]),z=(float)(speed*display[6+column]);
        check(m.gyro(x,y,z,rotation,0),"raw anchor");
        zero(m);
        for(int i=1;i<=200;i++) {
            check(m.gyro(x,y,z,rotation,DT*i),"raw sample");
            int expected = i>180 || (i==180 && m.angles[axis]<0) ? i-360 : i;
            axisOnly(m,axis,expected,100);
        }
        check(m.gyro(.001f,-.002f,.003f,rotation,201*DT),"resting noise");
        axisOnly(m,axis,-160,0);
        check(m.gyro(x,y,z,rotation,230*DT),"raw gap");
        zero(m);
    }

    private static void discontinuities() {
        MotionAxes m = new MotionAxes();
        double[] flat=pose(0,0,0);
        sample(m,flat,pose(0,0,179),0,0);
        sample(m,flat,pose(0,0,-179),0,DT);
        axisOnly(m,ROLL,2,200);
        check(!m.orientation(device(flat,flat,0),0,DT),"duplicate");
        check(!m.orientation(device(flat,flat,0),0,DT-1),"out of order");
        sample(m,flat,pose(0,0,-178),0,2*DT);
        axisOnly(m,ROLL,3,100);
        sample(m,flat,pose(0,0,-178),1,3*DT);
        zero(m);
        sample(m,flat,pose(80,45,20),1,25*DT);
        zero(m);
        sample(m,flat,pose(80,45,20.01),1,26*DT);
        zero(m);
        check(m.gyro(1,2,3,1,27*DT),"switch to gyro");
        zero(m);
        sample(m,flat,pose(5,2,3),1,28*DT);
        zero(m);
        float[] bad=device(flat,flat,0);
        bad[1]=Float.NaN;
        for(float[] invalid:new float[][]{null,bad,new float[0],new float[9],{1,0,0,0,1,0,0,0,-1}}){
            check(!m.orientation(invalid,0,29*DT),"malformed orientation");
            zero(m);
        }
        check(!m.gyro(0,Float.POSITIVE_INFINITY,0,0,DT),"nonfinite gyro");
        check(!m.gyro(0,0,0,-1,DT),"bad rotation");
        check(!m.orientation(device(flat,flat,0),0,-1),"bad time");
        sample(m,flat,pose(0,0,0),0,30*DT);
        sample(m,flat,pose(-15,0,0),0,31*DT);
        m.reset();
        zero(m);
        sample(m,flat,pose(20,30,40),0,32*DT);
        zero(m);
    }

    public static void main(String[] args) {
        for(int r=0;r<4;r++) {
            for(double[] hold:new double[][]{pose(0,0,0),pose(0,90,0),pose(35,47,-23),pose(-67,-62,142)}) {
                for(int axis=0;axis<3;axis++) sweep(hold,r,axis);
                compound(hold,r);
            }
            for(int axis=0;axis<3;axis++) raw(r,axis);
        }
        discontinuities();
        System.out.println("PASS: "+checked+" motion checks for display axes, arbitrary holds, seams, rates, gyro and resets");
    }
}
