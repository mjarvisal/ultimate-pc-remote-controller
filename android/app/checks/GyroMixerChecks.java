package eu.pulzargames.remote;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static eu.pulzargames.remote.GyroProfile.*;
import static eu.pulzargames.remote.GyroProfile.Axis.*;
import static eu.pulzargames.remote.GyroProfile.Mix.*;
import static eu.pulzargames.remote.GyroProfile.Polarity.*;
import static eu.pulzargames.remote.GyroProfile.Signal.*;
import static eu.pulzargames.remote.GyroProfile.Target.*;

/** Run on the JVM against the same mixer used by the virtual pad. No Android or sensor required. */
public final class GyroMixerChecks implements GyroMixer.Sink {
    private static final float[] ZERO = {0, 0, 0};
    private static final Target[] PAD = {LX, LY, RX, RY, LT, RT};
    private final GyroMixer mixer = new GyroMixer(this);
    private float[] state = new float[6];
    private int buttons, reports, mouseX, mouseY, moves;

    private static void require(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }

    private static void near(float actual, float expected, String reason) {
        if (!(Math.abs(actual-expected) < .00001f))
            throw new AssertionError(reason+" expected "+expected+", got "+actual);
    }

    @Override public void report(int buttons, float lx, float ly, float rx, float ry, float lt, float rt) {
        state = new float[]{lx,ly,rx,ry,lt,rt};
        for (int i=0; i<state.length; i++)
            require(state[i] <= 1 && state[i] >= (i<4 ? -1 : 0), "Out of range "+PAD[i]);
        this.buttons = buttons;
        reports++;
    }

    @Override public void move(int x, int y) {
        // At most 120 ms of motion per sample at 1800 counts per second.
        require(Math.abs(x)<=216 && Math.abs(y)<=216 && (x!=0 || y!=0), "Unbounded or empty mouse event");
        mouseX += x;
        mouseY += y;
        moves++;
    }

    private void expect(int mask, float... values) {
        require(buttons==mask && values.length==6,"Button mask or report size changed");
        for (int i=0; i<6; i++) {
            near(state[i],values[i],"Delivered "+PAD[i]);
            near(mixer.value(PAD[i]),values[i],"Displayed "+PAD[i]);
        }
    }

    private static Route route(Axis axis, Signal signal, Target target) {
        return new Route(axis,signal,target,BOTH,ADD,100,0);
    }

    private static GyroProfile profile(Activation activation, Route... routes) {
        return new GyroProfile("test"," Test ",activation,List.of(routes),false);
    }

    private static void invalid(Class<? extends RuntimeException> error, Runnable construction) {
        try { construction.run(); }
        catch (RuntimeException ex) {
            if (error.isInstance(ex)) return;
            throw ex;
        }
        throw new AssertionError("Expected "+error.getSimpleName());
    }

    private static void profiles() {
        Route first = new Route(ROLL,ANGLE,LX,BOTH,ADD,1,0);
        Route last = new Route(YAW,RATE,MOUSE_X,NEGATIVE,SUBTRACT,400,40);
        var list = new ArrayList<>(Collections.nCopies(MAX_ROUTES,first));
        String name = "a".repeat(MAX_NAME);
        GyroProfile p = new GyroProfile("id"," "+name+" ",Activation.HOLD,list,true);
        list.clear();
        require(p.routes.size()==MAX_ROUTES && p.routes.get(0)==first && p.preset &&
                p.id.equals("id") && p.name.equals(name), "Profile was mutable or lost metadata");
        invalid(UnsupportedOperationException.class, () -> p.routes.set(0,last));
        invalid(IllegalArgumentException.class, () -> new GyroProfile("id","  ",Activation.LT,List.of(first),false));
        invalid(IllegalArgumentException.class, () -> new GyroProfile("id",name+"a",Activation.LT,List.of(first),false));
        invalid(IllegalArgumentException.class, () -> new GyroProfile("id","a",Activation.LT,
                Collections.nCopies(MAX_ROUTES+1,first),false));
        invalid(NullPointerException.class, () -> new GyroProfile("id","a",Activation.LT,
                Collections.singletonList(null),false));
        invalid(NullPointerException.class, () -> profile(null,first));
        invalid(NullPointerException.class, () -> route(null,RATE,LT));
        invalid(NullPointerException.class, () -> route(YAW,null,LT));
        invalid(NullPointerException.class, () -> route(YAW,RATE,null));
        invalid(NullPointerException.class, () -> new Route(YAW,RATE,LX,null,ADD,1,0));
        invalid(NullPointerException.class, () -> new Route(YAW,RATE,LX,BOTH,null,1,0));
        for (int[] pair : new int[][]{{0,0},{401,0},{100,-1},{100,41}})
            invalid(IllegalArgumentException.class, () -> new Route(YAW,RATE,LX,BOTH,ADD,pair[0],pair[1]));
    }

    private static void activations() {
        for (Activation mode : Activation.values()) {
            var c = new GyroMixerChecks();
            var m = c.mixer;
            m.configure(profile(mode,route(PITCH,RATE,RY)),true);
            require(m.active()==(mode==Activation.ALWAYS),"Initial state of "+mode);
            int unrelated = mode==Activation.LB ? 2048 : mode==Activation.RB ? 1024 : 4;
            m.report(unrelated,.25f,0,0,.1f,.1f,.1f);
            m.sample(ZERO,new float[]{0,90,0},.02f);
            c.expect(unrelated,.25f,0,0,mode==Activation.ALWAYS ? .6f : .1f,.1f,.1f);
            int before = m.generation;
            int mask = mode==Activation.LB ? 1024 : mode==Activation.RB ? 2048 : 4;
            float lt = mode==Activation.LT ? Math.nextUp(.1f) : 0;
            float rt = mode==Activation.RT ? Math.nextUp(.1f) : 0;
            if (mode==Activation.HOLD) m.hold(true);
            m.report(mask,.25f,0,0,.1f,lt,rt);
            require(m.active() && m.generation==before+(mode==Activation.ALWAYS?0:1),"Activation "+mode);
            m.sample(ZERO,new float[]{0,90,0},.02f);
            c.expect(mask,.25f,0,0,.6f,lt,rt);
            int frames = c.reports;
            m.report(mask,.25f,0,0,.1f,lt,rt);
            m.sample(ZERO,new float[]{0,90,0},.02f);
            require(c.reports==frames,"Repeated input accumulated or emitted duplicate report");
            m.hold(false);
            m.report(0,.25f,0,0,.1f,0,0);
            require(m.active()==(mode==Activation.ALWAYS),"Release "+mode);
            if (mode!=Activation.ALWAYS) c.expect(0,.25f,0,0,.1f,0,0);
            m.center();
            c.expect(0,.25f,0,0,.1f,0,0);
        }
    }

    private static int routingMatrix() {
        int count = 0;
        for (Axis axis : Axis.values()) for (Signal signal : Signal.values())
        for (Target target : Target.values()) for (Polarity polarity : Polarity.values())
        for (Mix mix : Mix.values()) for (int sign : new int[]{-1,1}) {
            var c = new GyroMixerChecks();
            var m = c.mixer;
            m.configure(profile(Activation.ALWAYS,new Route(axis,signal,target,polarity,mix,100,0)),true);
            m.report(32,0,0,0,0,.5f,.5f);
            float[] sample = new float[3];
            sample[switch(axis) { case YAW -> 0; case PITCH -> 1; case ROLL -> 2; }] =
                    sign*(signal==ANGLE ? 22.5f : 90);
            m.sample(signal==ANGLE ? sample : ZERO,signal==RATE ? sample : ZERO,.02f);
            // Half-travel test vectors, with half-depressed triggers so both signs are observable.
            float contribution = switch (polarity) {
                case BOTH -> sign*.5f;
                case POSITIVE -> sign>0 ? .5f : 0;
                case NEGATIVE -> sign<0 ? .5f : 0;
            };
            if (mix==SUBTRACT) contribution = -contribution;
            float[] expected = {0,0,0,0,.5f,.5f};
            for (int i=0; i<6; i++) if (target==PAD[i]) expected[i]+=contribution;
            c.expect(32,expected);
            float x = target==MOUSE_X ? contribution : 0, y = target==MOUSE_Y ? contribution : 0;
            near(m.value(MOUSE_X),x,"Mouse X contribution");
            near(m.value(MOUSE_Y),y,"Mouse Y contribution");
            require(c.mouseX==x*36 && c.mouseY==-y*36,"Wrong mouse axes or orientation");
            count++;
        }
        return count;
    }

    private void sensitivity() {
        mixer.configure(profile(Activation.ALWAYS,new Route(YAW,RATE,RX,BOTH,ADD,200,20),
                new Route(ROLL,ANGLE,LX,BOTH,ADD,50,40)),true);
        mixer.sample(new float[]{0,0,18},new float[]{-36,0,0},.02f);
        expect(0,0,0,0,0,0,0);
        mixer.sample(new float[]{0,0,-31.5f},new float[]{72,0,0},.02f);
        expect(0,-.25f,0,.5f,0,0,0);
        mixer.sample(new float[]{0,0,45},new float[]{-180,0,0},.02f);
        expect(0,.5f,0,-1,0,0,0);
        mixer.sample(ZERO,ZERO,.02f);
        expect(0,0,0,0,0,0,0);
    }

    private void combinations() {
        mixer.configure(profile(Activation.ALWAYS,route(ROLL,ANGLE,LX),
                new Route(PITCH,RATE,LX,BOTH,SUBTRACT,100,0),
                new Route(PITCH,ANGLE,LT,POSITIVE,ADD,100,0),
                new Route(PITCH,ANGLE,RT,NEGATIVE,ADD,100,0),
                route(YAW,RATE,MOUSE_X),route(PITCH,RATE,MOUSE_Y)),true);
        mixer.report(5,.25f,-.5f,.25f,-.75f,.15f,.2f);
        mixer.sample(new float[]{0,22.5f,22.5f},new float[]{90,45,0},.02f);
        expect(5,.5f,-.5f,.25f,-.75f,.65f,.2f);
        require(mouseX==18 && mouseY==-9,"Mouse and pad cannot operate together");
        mixer.report(2,-.25f,0,0,0,.3f,0);
        expect(2,0,0,0,0,.8f,0);
        require(moves==1,"Touch events replayed mouse movement");
        mixer.sample(new float[]{0,-22.5f,45},new float[]{0,-180,0},.02f);
        expect(2,1,0,0,0,.3f,.5f);
        mixer.center();
        expect(2,-.25f,0,0,0,.3f,0);
        mixer.report(0,0,0,0,0,0,0);
        expect(0,0,0,0,0,0,0);
    }

    private void triggers() {
        mixer.configure(profile(Activation.LT,route(PITCH,ANGLE,LT),route(ROLL,ANGLE,RT)),true);
        float[] tilt = {0,45,45};
        mixer.sample(tilt,ZERO,.02f);
        require(!mixer.active() && reports==0,"Motion activated its own trigger");
        mixer.report(0,.3f,0,0,0,.2f,0);
        mixer.sample(tilt,ZERO,.02f);
        expect(0,.3f,0,0,0,1,1);
        mixer.report(0,.3f,0,0,0,0,0);
        mixer.sample(tilt,ZERO,.02f);
        require(!mixer.active(),"Augmented LT stayed latched");
        expect(0,.3f,0,0,0,0,0);
        mixer.report(0,.3f,0,0,0,.2f,0);
        mixer.sample(new float[]{0,-45,45},ZERO,.02f);
        expect(0,.3f,0,0,0,0,1);
        mixer.hold(false);
        require(mixer.active(),"Subtracted output incorrectly suppressed physical LT");
        mixer.configure(profile(Activation.RT,route(YAW,RATE,LY)),true);
        require(!mixer.active(),"A previous route activated the next profile");
        expect(0,.3f,0,0,0,.2f,0);
    }

    private void mouseCarry() {
        GyroProfile p=profile(Activation.HOLD,route(YAW,RATE,MOUSE_X),route(PITCH,RATE,MOUSE_Y));
        mixer.configure(p,true);
        mixer.hold(true);
        float[] slow={1,-1,0};
        for (int i=0;i<100;i++) mixer.sample(ZERO,slow,.01f);
        require(mouseX==10 && mouseY==10 && reports==0,"Lost subpixel motion or emitted phantom gamepad");
        for (int i=0;i<4;i++) mixer.sample(ZERO,slow,.01f);
        mixer.hold(false);
        mixer.hold(true);
        for (int i=0;i<4;i++) mixer.sample(ZERO,slow,.01f);
        require(mouseX==10 && mouseY==10,"Fractional motion leaked across activation");
        mixer.configure(p,true);
        require(!mixer.active(),"Previous hold survived profile change");
    }

    private void clearHeldPad() {
        GyroProfile p = profile(Activation.RT,route(ROLL,ANGLE,LX),route(YAW,RATE,MOUSE_X));
        mixer.configure(p,true);
        mixer.report(2048|8,.2f,0,.4f,0,.3f,1);
        float[] tilted={0,0,22.5f}, rotating={90,0,0};
        mixer.sample(tilted,rotating,.02f);
        expect(2048|8,.7f,0,.4f,0,.3f,1);
        int frames=reports;
        mixer.clear();
        expect(0,0,0,0,0,0,0);
        mixer.clear();
        mixer.configure(p,true);
        mixer.sample(tilted,rotating,.02f);
        require(reports==frames+1 && moves==1 && !mixer.active(),
                "Stale activation or duplicate neutral after clearing an engaged pad");
    }

    private void faults() {
        var p=profile(Activation.ALWAYS,route(YAW,RATE,RX),route(PITCH,ANGLE,LT),route(YAW,RATE,MOUSE_X));
        mixer.report(12,0,0,.2f,0,.1f,.4f);
        float[] tilt={0,45,0}, rate={90,0,0};
        for (int fault=0;fault<11;fault++) {
            mixer.configure(p,true);
            mixer.sample(tilt,rate,.12f);
            expect(12,0,0,.7f,0,1,.4f);
            int n=moves, generation=mixer.generation;
            switch(fault) {
                case 0 -> mixer.sample(tilt,rate,0);
                case 1 -> mixer.sample(tilt,rate,-.01f);
                case 2 -> mixer.sample(tilt,rate,Math.nextUp(.12f));
                case 3 -> mixer.sample(tilt,rate,Float.NaN);
                case 4 -> mixer.sample(tilt,rate,Float.POSITIVE_INFINITY);
                case 5 -> mixer.sample(new float[]{0,Float.NaN,0},rate,.02f);
                case 6 -> mixer.sample(tilt,new float[]{Float.NEGATIVE_INFINITY,0,0},.02f);
                case 7 -> mixer.sample(null,rate,.02f);
                case 8 -> mixer.sample(tilt,null,.02f);
                case 9 -> mixer.sample(new float[2],rate,.02f);
                case 10 -> mixer.sample(tilt,new float[0],.02f);
            }
            expect(12,0,0,.2f,0,.1f,.4f);
            near(mixer.value(MOUSE_X),0,"Failed sample retained motion");
            require(mixer.generation!=generation && moves==n,"Fault retained stale motion");
        }
        mixer.sample(tilt,rate,.02f);
        mixer.configure(p,false); // No suitable sensor or user disabled motion.
        expect(12,0,0,.2f,0,.1f,.4f);
        int n=moves;
        mixer.sample(tilt,rate,.02f);
        mixer.configure(null,true);
        require(!mixer.active() && moves==n,"Disabled motion produced output");
        mixer.configure(profile(Activation.ALWAYS),true);
        mixer.hold(true);
        require(!mixer.active(),"Empty profile active");
        mixer.report(0,0,0,0,0,0,0);
        expect(0,0,0,0,0,0,0);
    }

    private void bounds() {
        List<Route> routes = new ArrayList<>();
        for (Target target : Target.values()) routes.add(new Route(YAW,RATE,target,BOTH,ADD,400,0));
        for (Target target : List.of(LX,RT,MOUSE_X,MOUSE_Y)) routes.add(route(ROLL,ANGLE,target));
        mixer.configure(new GyroProfile("stress","Stress",Activation.ALWAYS,routes,false),true);
        Random random = new Random(7331);
        for (int i=0;i<10000;i++) {
            int mask=random.nextInt(16384);
            float x=random.nextFloat()*2-1, t=random.nextFloat();
            mixer.report(mask,x,0,-x,0,t,1-t);
            mixer.sample(new float[]{0,0,random.nextFloat()*360-180},
                    new float[]{random.nextFloat()*4000-2000,0,0},.12f);
            require(buttons==mask && Math.abs(mixer.value(MOUSE_X))<=1 &&
                    Math.abs(mixer.value(MOUSE_Y))<=1,"Overflow or mask corruption");
        }
        mixer.center();
        mixer.report(0,0,0,0,0,0,0);
        expect(0,0,0,0,0,0,0);
    }

    public static void main(String[] args) {
        profiles();
        activations();
        int combinations=routingMatrix();
        new GyroMixerChecks().sensitivity();
        new GyroMixerChecks().combinations();
        new GyroMixerChecks().triggers();
        new GyroMixerChecks().mouseCarry();
        new GyroMixerChecks().clearHeldPad();
        new GyroMixerChecks().faults();
        new GyroMixerChecks().bounds();
        System.out.println("PASS: "+combinations+" gyro routes, all six activations, calibration resets, sensor faults and 10,000 mixed samples");
    }
}
