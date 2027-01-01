package eu.pulzargames.remote;

/** Single-flight delivery. Back off resolution on sustained congestion, recover slowly. */
final class PreviewRate {
    static final int[] LIMITS={512,720,960,1280,1600,1920,2048};
    static PreviewRate rate(android.content.SharedPreferences prefs) {
        return new PreviewRate(LIMITS[Math.max(0,Math.min(LIMITS.length-1,prefs.getInt("videoSize",3)))],
            Math.max(5,Math.min(120,prefs.getInt("videoFps",10))),
            Math.max(500,Math.min(40000,prefs.getInt("videoKbps",4000))),
            Math.max(0,Math.min(2,prefs.getInt("videoCodec",1))),prefs.getBoolean("adaptiveVideo",true));
    }
    private int current,slow,fast,cooldown;
    final int edge,fps,kbps,codec;
    final boolean adaptive;
    PreviewRate(int edge,int fps,int kbps,int codec,boolean adaptive) {
        this.edge=current=edge;this.fps=fps;this.kbps=kbps;this.codec=codec;this.adaptive=adaptive;
    }
    int limit(boolean zoomed){return zoomed ? edge:current;}
    int interval(int actual,int bytes,long turnaround,long heartbeat,boolean zoomed) {
        int base=(1000+actual-1)/actual;
        int cost=(int)((8L*bytes+kbps-1)/kbps);
        boolean congested=heartbeat>=90 || turnaround>Math.max(base*2,110) || cost>base*2;
        if(adaptive && !zoomed){
            if(cooldown>0)cooldown--;
            else if(congested){
                fast=0;
                if(++slow>=5){current=Math.max(512,(current*3/4)&~1);slow=0;cooldown=10;}
            } else {
                slow=0;
                if(++fast>=45){current=Math.min(edge,current+128);fast=0;cooldown=15;}
            }
        }
        // Keep the byte budget even when auto sizing is off. Zoom favors detail over cadence.
        return Math.max(Math.max(base,cost),adaptive && heartbeat>=90?200:0);
    }
}
