package eu.pulzargames.remote;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.CRC32;

/** UR/1 frame. Network byte order. The outer length excludes its own four bytes. */
final class Wire {
    final int kind;
    final long sequence, time;
    final byte[] body;

    Wire(int kind,long sequence,long time,byte[] body) {
        this.kind=kind; this.sequence=sequence; this.time=time; this.body=body;
    }

    private static int check(byte[] bytes,int start,int length) {
        CRC32 crc=new CRC32();
        crc.update(bytes,start,length);
        return (int)crc.getValue();
    }

    byte[] encode(byte[] session) {
        if(session.length!=16 || body.length>8192) throw new IllegalArgumentException("Frame size");
        ByteBuffer b=ByteBuffer.allocate(44+body.length);
        b.putInt(40+body.length).putInt(0x55520100|kind).put(session).putLong(sequence).putLong(time).put(body);
        b.putInt(check(b.array(),4,36+body.length));
        return b.array();
    }

    static Wire read(DataInputStream in,byte[] session,long expected) throws IOException {
        int count=in.readInt();
        if(count<40 || count>40+16+1048576) throw new IOException("Invalid response size");
        byte[] raw=new byte[count];
        in.readFully(raw);
        ByteBuffer b=ByteBuffer.wrap(raw);
        int magic=b.getInt();
        byte[] id=new byte[16];
        b.get(id);
        long seq=b.getLong(),time=b.getLong();
        if(magic>>>8!=0x555201 || !Arrays.equals(id,session) || seq!=expected ||
           b.getInt(count-4)!=check(raw,0,count-4)) throw new IOException("Invalid response");
        return new Wire(magic&255,seq,time,Arrays.copyOfRange(raw,36,count-4));
    }
}
