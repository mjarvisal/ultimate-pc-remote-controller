package eu.pulzargames.remote;

import java.util.Random;
import eu.pulzargames.remote.VirtualPadState.Control;
import eu.pulzargames.remote.VirtualPadState.Key;

/** JVM checks of the exact layout, pointer tracking and Windows gamepad frames. */
public final class VirtualPadChecks implements VirtualPadState.Output {
    private final VirtualPadState pad = new VirtualPadState(this);
    private int frames, mask;
    private float lx, ly, rx, ry, lt, rt;

    private static void require(boolean valid, String why) {
        if (!valid) throw new AssertionError(why);
    }

    @Override public void report(int buttons, float lx, float ly, float rx, float ry, float lt, float rt) {
        require(buttons >= 0 && buttons < 16384, "Windows bit mask overflow");
        require(Math.hypot(lx,ly) < 1.00001 && Math.hypot(rx,ry) < 1.00001, "Circular stick gate");
        require(lt>=0 && lt<=1 && rt>=0 && rt<=1, "Trigger bounds");
        this.mask = buttons;
        this.lx = lx; this.ly = ly; this.rx = rx; this.ry = ry;
        this.lt = lt; this.rt = rt;
        frames++;
    }

    private void neutral() {
        require(!pad.engaged() && mask==0 && lx==0 && ly==0 && rx==0 && ry==0 && lt==0 && rt==0,
                "Non-neutral input after release");
    }

    private static boolean intersects(Control a, Control b) {
        float x = Math.abs(b.x-a.x), y = Math.abs(b.y-a.y);
        if (!a.round && !b.round) return x < a.w+b.w && y < a.h+b.h;
        if (a.round && b.round) return Math.hypot(x,y) < a.w+b.w;
        Control circle = a.round ? a : b, box = a.round ? b : a;
        return Math.hypot(Math.max(0,x-box.w),Math.max(0,y-box.h)) < circle.w;
    }

    private void layout(int width, int height, float d) {
        float w=width*d, h=height*d, top=h*.03f+6*d, bottom=h-top;
        boolean wide = w>=1.25f*h;
        float keyWidth = 89*d, keyTop = bottom-54*d;
        float side = (w-(wide ? 108*d : keyWidth))/2-5*d;
        float edge = top + (wide ? 54 : 108)*d + 5*d;
        pad.layout(w,h,d,edge,bottom,keyTop-5*d,side,wide);
        require(pad.unit > 0,"No drawable controls");
        require(pad.at(w/2,bottom-27*d)==null,"Keyboard occluded");
        for (Control c : pad.controls) {
            require(pad.at(c.x,c.y)==c, "Center not hittable "+c.key);
            require(c.x-c.w>=0 && c.y-c.h>=edge-.01f && c.x+c.w<=w && c.y+c.h<=bottom+.01f,
                    "Clipped control "+c.key);
            if (wide || c.y+c.h>=keyTop)
                require(c.x+c.w<=side+.01f || c.x-c.w>=w-side-.01f, "Center control occluded "+c.key);
            for (Control b : pad.controls) if (b != c)
                require(!intersects(b,c), "Overlapping controls "+b.key+" / "+c.key);
        }
        require(pad.get(Key.A).y > pad.get(Key.Y).y && pad.get(Key.B).x > pad.get(Key.X).x
                && pad.get(Key.RIGHT).y > pad.get(Key.LEFT).y && pad.get(Key.HAT).y > pad.get(Key.LEFT).y,
                "Xbox layout");
    }

    private void press(int id, Key key) {
        Control c=pad.get(key);
        require(pad.press(id,c.x,c.y),"Press "+key);
    }

    private void input() {
        layout(800,360,3);
        require(!pad.press(30,0,0), "Outside start");
        press(30,Key.LEFT);
        press(4,Key.RIGHT);
        press(7,Key.LS);
        press(9,Key.A);
        press(12,Key.RT);
        require(!pad.press(7,pad.get(Key.Y).x,pad.get(Key.Y).y), "Same ID reused");
        Control l=pad.get(Key.LEFT), r=pad.get(Key.RIGHT), t=pad.get(Key.RT);
        require(!pad.press(2,l.x,l.y), "Stick stolen by another pointer");
        pad.move(30,l.x+l.w,l.y);
        pad.move(4,r.x,r.y-r.h);
        pad.publish();
        require(frames==1 && mask==(4096|4) && lx==1 && ly==0 && rx==0 && ry==1 && rt==1 && lt==0,
                "Wrong simultaneous stick, face and trigger report");
        pad.move(2,0,0);
        pad.release(2);
        pad.publish();
        require(frames==1 && lx==1,"Unowned pointer disturbed an active stick");
        pad.move(30,l.x+.05f*l.w,l.y);
        pad.move(12,t.x,t.y+2*t.h);
        pad.move(9,pad.get(Key.B).x,pad.get(Key.B).y);
        pad.publish();
        require(lx==0 && ly==0 && Math.abs(rt-.5f)<.00001f && mask==(4096|8),"Dead zone, feather or roll");
        pad.release(4);
        pad.release(7);
        pad.release(9);
        pad.publish();
        require(mask==0 && rx==0 && ry==0 && rt>0 && pad.engaged(), "Out of order release");
        pad.reset();
        neutral();
        int count=frames;
        pad.reset();
        require(count==frames, "Repeated neutral report");
        press(0,Key.HAT);
        Control hat=pad.get(Key.HAT);
        int[] bits = {512,512|64,64,64|256,256,256|128,128,128|512};
        for (int i=0; i<bits.length; i++) {
            double theta = Math.PI*i/4;
            pad.move(0,hat.x+(float)Math.cos(theta)*hat.w,hat.y-(float)Math.sin(theta)*hat.h);
            pad.publish();
            require(mask==bits[i],"Wrong D-pad sector "+i);
        }
        pad.reset();
        Key[] digital={Key.MENU,Key.VIEW,Key.A,Key.B,Key.X,Key.Y,Key.LB,Key.RB,Key.LS,Key.RS};
        int[] expected={1,2,4,8,16,32,1024,2048,4096,8192};
        for (int i=0; i<digital.length; i++) {
            press(31,digital[i]);
            pad.publish();
            require(mask==expected[i],"Incorrect Windows mapping "+digital[i]);
            pad.release(31);
            pad.publish();
            neutral();
        }
        press(18,Key.LT);
        pad.publish();
        require(lt==1,"LT");
        layout(360,800,3);
        neutral();
        press(0,Key.LEFT);
        press(31,Key.RIGHT);
        Random random=new Random(21);
        for (int i=0; i<5000; i++) {
            pad.move(0,random.nextFloat()*1200,random.nextFloat()*2500);
            pad.move(31,random.nextFloat()*1200,random.nextFloat()*2500);
            pad.publish();
        }
        pad.reset();
        neutral();
    }

    public static void main(String[] args) {
        VirtualPadChecks check=new VirtualPadChecks();
        int screens=0;
        for (int w : new int[]{320,344,360,390,412,480,600,720,800,900,1280})
            for (int h : new int[]{300,320,360,430,480,680,720,800,912,1280})
                for (float d : new float[]{1,1.5f,2.625f,3.5f}) {
                    check.layout(w,h,d);
                    screens++;
                }
        check.input();
        System.out.println("PASS: "+screens+" controller geometries, 5,000 dual-stick samples, all buttons, trigger travel and neutral reset");
    }
}
