package eu.pulzargames.remote;

/** Short, bounded lead for a sustained relative movement. The previous lead is
 *  subtracted from the next delta. Never predict contacts, keys, or clicks. */
final class RelativeMotion {
    private int x, y, leadX, leadY, previousX, previousY;
    private long previousAt;
    int outX, outY;

    void add(int dx,int dy) { x+=dx; y+=dy; }
    void reset() { x=y=leadX=leadY=previousX=previousY=outX=outY=0; previousAt=0; }

    boolean pull(long t,long rtt,boolean finish) {
        long dt=t-previousAt;
        if(!finish && x==0 && y==0 && dt<28) return false;
        int nextX=0,nextY=0;
        if(!finish && rtt>=24 && dt>=4 && dt<=27 && (long)x*previousX+(long)y*previousY>0) {
            double ahead=Math.min(12.0, rtt/2.0-8.0);
            double gain=Math.min(1.0, ahead/dt);
            nextX=predict(x,previousX,gain);
            nextY=predict(y,previousY,gain);
        }
        outX=x+nextX-leadX;
        outY=y+nextY-leadY;
        leadX=nextX;leadY=nextY;
        previousX=finish?0:x;previousY=finish?0:y;
        previousAt=t;
        x=y=0;
        return outX!=0 || outY!=0;
    }
    private static int predict(int n,int previous,double gain) {
        if((long)n*previous<=0)return 0;
        return Integer.signum(n)*(int)Math.round(Math.min(12,gain*Math.min(Math.abs(n),Math.abs(previous))));
    }
}
