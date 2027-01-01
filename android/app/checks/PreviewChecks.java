package eu.pulzargames.remote;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

public final class PreviewChecks {
    static int checks;
    static void check(boolean value) {
        if(!value)throw new AssertionError("Preview check "+checks);
        checks++;
    }
    static byte[] packet(int codec,byte[] content) {
        return ByteBuffer.allocate(32+content.length).putFloat(.5f).putFloat(0).putFloat(.5f).putFloat(.5f)
            .putInt(50).putShort((short)1280).putShort((short)720).put((byte)codec).put((byte)1)
            .put((byte)1).put((byte)10).putInt(42).put(content).array();
    }
    static void reject(byte[] data){
        try{new ScreenPacket(data);throw new AssertionError("Accepted invalid packet");}
        catch(IOException expected){checks++;}
    }
    public static void main(String[] args)throws Exception{
        byte[] avc=packet(1,new byte[]{0,0,1,103,7,0,0,0,1,104,8,0,0,1,101,9});
        var p=new ScreenPacket(avc);
        check(p.codec==1 && p.serial==42 && p.wgc && p.key && p.width==1280 && p.height==720 && p.x==.5f);
        var csd=p.parameters();
        check(csd.length==2 && Arrays.equals(csd[0],new byte[]{0,0,0,1,103,7}) &&
            Arrays.equals(csd[1],new byte[]{0,0,0,1,104,8}));
        var hevc=new ScreenPacket(packet(2,new byte[]{0,0,1,64,1,0,0,1,66,2,0,0,1,68,3,0,0,1,38,7}));
        check(Arrays.equals(hevc.parameters()[0],new byte[]{0,0,0,1,64,1,0,0,0,1,66,2,0,0,0,1,68,3}));
        reject(new byte[32]);reject(new byte[1048577]);reject(packet(3,new byte[]{1}));
        reject(ByteBuffer.wrap(avc.clone()).putFloat(0,Float.NaN).array());
        reject(ByteBuffer.wrap(avc.clone()).putFloat(8,.8f).array());
        reject(ByteBuffer.wrap(avc.clone()).putShort(20,(short)2049).array());
        reject(ByteBuffer.wrap(avc.clone()).putShort(22,(short)0).array());
        var rate=new PreviewRate(1280,10,4000,1,true);
        check(rate.interval(10,3000,10,3,false)==100);
        check(rate.interval(10,150000,5,4,false)==300);
        for(int i=0;i<60;i++)rate.interval(10,10000,500,130,false);
        check(rate.limit(false)==512 && rate.limit(true)==1280);
        for(int i=0;i<450;i++)rate.interval(10,1000,10,1,false);
        check(rate.limit(false)==1280);
        var v=ByteBuffer.allocate(24).putFloat(0).putFloat(0).putFloat(1).putFloat(1).putInt(2048).putInt(720).array();
        var request=ByteBuffer.wrap(ScreenPacket.request(v,2,60,8000,960));
        check(request.getInt(16)==960 && request.getInt(20)==720 && request.get(24)==2 &&
            request.get(25)==60 && request.getInt(28)==8000);
        System.out.println("PASS "+checks+" preview header, codec parameters and adaptive pacing checks");
    }
}
