package eu.pulzargames.remote;

import java.util.Arrays;
import static eu.pulzargames.remote.GyroProfile.*;

/** Mix from the original touch or physical controller report every time. Never feed an augmented
 * trigger back into an activation condition or integrate prior stick output. */
final class GyroMixer implements VirtualPadState.Output {
    interface Sink extends VirtualPadState.Output { void move(int x, int y); }
    private final Sink sink;
    private GyroProfile profile;
    private int buttons, previousButtons;
    private final float[] base = new float[6], motion = new float[8], output = new float[6];
    private boolean enabled, held, active;
    private float carryX, carryY;
    int generation;

    GyroMixer(Sink sink) { this.sink = sink; }
    boolean active() { return active; }
    float value(Target t) {
        int i=t.ordinal();
        return i<6 ? output[i] : clamp(motion[i],-1);
    }

    void clear() {
        buttons = 0;
        Arrays.fill(base,0);
        configure(null,false);
    }

    void configure(GyroProfile profile, boolean enable) {
        this.profile = profile;
        enabled = enable && profile != null && !profile.routes.isEmpty();
        held = false;
        active = triggered();
        center();
    }

    private boolean triggered() {
        if (!enabled) return false;
        return switch (profile.activation) {
            case ALWAYS -> true;
            case HOLD -> held;
            case LT -> base[4] > .1f;
            case RT -> base[5] > .1f;
            case LB -> (buttons & 1024) != 0;
            case RB -> (buttons & 2048) != 0;
        };
    }

    void hold(boolean down) {
        held = down;
        refresh();
    }

    void center() {
        generation++;
        Arrays.fill(motion,0);
        carryX = carryY = 0;
        emit();
    }

    private void refresh() {
        boolean next = triggered();
        if (next != active) {
            active = next;
            center();
        } else emit();
    }

    @Override public void report(int buttons,float lx,float ly,float rx,float ry,float lt,float rt) {
        this.buttons = buttons;
        base[0]=lx; base[1]=ly; base[2]=rx; base[3]=ry; base[4]=lt; base[5]=rt;
        refresh();
    }

    void sample(float[] degrees, float[] perSecond, float dt) {
        if (!active) return;
        if (degrees == null || perSecond == null || degrees.length<3 || perSecond.length<3 || !(dt>0 && dt<=.12f)) { center(); return; }
        Arrays.fill(motion,0);
        for (int i=0;i<profile.routes.size();i++) {
            Route r = profile.routes.get(i);
            int index = r.axis.ordinal();
            boolean angle = r.signal == Signal.ANGLE;
            float v = angle ? degrees[index]/45f : perSecond[index]/180f;
            if (!Float.isFinite(v)) { center(); return; }
            float dead = r.deadzone * .01f;
            float magnitude = Math.abs(v);
            if (magnitude <= dead || (r.polarity == Polarity.POSITIVE && v < 0)
                    || (r.polarity == Polarity.NEGATIVE && v > 0)) continue;
            float amount = Math.min(1f,(magnitude-dead)/(1-dead) * (r.sensitivity*.01f));
            if (r.polarity == Polarity.BOTH && v < 0) amount = -amount;
            if (r.mix == Mix.SUBTRACT) amount = -amount;
            motion[r.target.ordinal()] += amount;
        }
        emit();
        // Positive pitch is up, while positive Windows mouse Y goes down.
        carryX += clamp(motion[6],-1) * 1800 * dt;
        carryY -= clamp(motion[7],-1) * 1800 * dt;
        int x = Math.round(carryX), y = Math.round(carryY);
        carryX -= x; carryY -= y;
        if (x != 0 || y != 0) sink.move(x,y);
    }

    private static float clamp(float value, float min) {
        return Math.max(min, Math.min(1,value));
    }

    private void emit() {
        boolean changed = buttons != previousButtons;
        for (int i=0; i<output.length; i++) {
            float value = clamp(base[i]+motion[i],i<4 ? -1 : 0);
            changed |= output[i] != value;
            output[i] = value;
        }
        if (!changed) return;
        previousButtons = buttons;
        sink.report(buttons,output[0],output[1],output[2],output[3],output[4],output[5]);
    }
}
