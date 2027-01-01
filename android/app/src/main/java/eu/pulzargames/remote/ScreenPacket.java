package eu.pulzargames.remote;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** The viewport travels with its encoded picture even when the encoder buffers input. */
final class ScreenPacket {
    static final int HEADER=32;
    final float x,y,w,h;
    final int width,height,revision,serial,codec,fps;
    final boolean key,wgc;
    final byte[] data;
    ScreenPacket(byte[] body) throws IOException {
        if(body.length<=HEADER || body.length>1048576)throw new IOException("Screen payload size");
        ByteBuffer b=ByteBuffer.wrap(body);
        x=b.getFloat();y=b.getFloat();w=b.getFloat();h=b.getFloat();
        revision=b.getInt();width=b.getShort()&65535;height=b.getShort()&65535;
        codec=b.get()&255;key=b.get()==1;wgc=b.get()==1;fps=b.get()&255;serial=b.getInt();
        if(!(x>=0 && y>=0 && w>0 && h>0 && x+w<=1.00001f && y+h<=1.00001f &&
            revision>0 && width>0 && height>0 && width<=2048 && height<=2048 &&
            codec<=2 && fps>0 && fps<=120 && (codec==0 || (width%2==0 && height%2==0))))
            throw new IOException("Invalid preview geometry");
        data=body;
    }
    static byte[] request(byte[] region,int codec,int fps,int kbps,int edge) {
        byte[] body=Arrays.copyOf(region,32);
        ByteBuffer b=ByteBuffer.wrap(body);
        b.putInt(16,Math.min(edge,b.getInt(16)));b.putInt(20,Math.min(edge,b.getInt(20)));
        b.put(24,(byte)codec);b.put(25,(byte)fps);b.putInt(28,kbps);
        return body;
    }

    // Extract the Annex B parameter sets for MediaCodec startup.
    byte[][] parameters() throws IOException {
        byte[][] params=new byte[codec==1?2:3][];
        int start=find(HEADER), sets=0;
        while(start>=0) {
            int header=start+(data[start+2]==1?3:4);
            if(header>=data.length || ++sets>2048)throw new IOException("Bad video unit");
            int next=find(header+1);
            int type=codec==1?(data[header]&31):((data[header]>>1)&63);
            int slot=type-(codec==1?7:32);
            if(slot>=0 && slot<params.length) {
                int end=next<0?data.length:next;
                if(end-header>65536)throw new IOException("Oversized parameters");
                byte[] unit=new byte[4+end-header];unit[3]=1;
                System.arraycopy(data,header,unit,4,end-header);
                params[slot]=unit;
            }
            start=next;
        }
        int total=0;
        for(byte[] p:params) {if(p==null)throw new IOException("Missing codec parameters");total+=p.length;}
        if(codec==1)return params;
        ByteBuffer together=ByteBuffer.allocate(total);
        for(byte[] p:params)together.put(p);
        return new byte[][]{together.array()};
    }
    private int find(int offset){
        for(int i=offset;i+3<data.length;i++)
            if(data[i]==0 && data[i+1]==0 && (data[i+2]==1 || data[i+2]==0 && data[i+3]==1))return i;
        return -1;
    }
}
