package eu.pulzargames.remote;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.media.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;

/** Lives entirely on the preview thread. Drawing and input never wait for the decoder. */
final class ScreenDecoder implements AutoCloseable {
    private MediaCodec decoder;
    private int serial,codec,width,height;
    private long pts;
    private int[] pixels;
    private final HashMap<Long,ScreenPacket> pending=new HashMap<>();
    private final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    static final class Picture {
        final ScreenPacket packet;
        final Bitmap bitmap;
        Picture(ScreenPacket packet,Bitmap bitmap){this.packet=packet;this.bitmap=bitmap;}
    }

    static Picture jpeg(ScreenPacket p) throws IOException {
        if(p.codec!=0)throw new IOException("Expected JPEG");
        BitmapFactory.Options size=new BitmapFactory.Options();
        size.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(p.data,ScreenPacket.HEADER,p.data.length-ScreenPacket.HEADER,size);
        if(size.outWidth!=p.width || size.outHeight!=p.height || !"image/jpeg".equals(size.outMimeType))
            throw new IOException("Preview size mismatch");
        Bitmap b=BitmapFactory.decodeByteArray(p.data,ScreenPacket.HEADER,p.data.length-ScreenPacket.HEADER);
        if(b==null)throw new IOException("Invalid JPEG");
        return new Picture(p,b);
    }

    private void start(ScreenPacket p) throws IOException {
        close();
        if(!p.key) throw new IOException("Missing first key frame");
        String mime=p.codec==1?MediaFormat.MIMETYPE_VIDEO_AVC:MediaFormat.MIMETYPE_VIDEO_HEVC;
        MediaFormat format=MediaFormat.createVideoFormat(mime,p.width,p.height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,1048576);
        byte[][] setup=p.parameters();
        for(int i=0;i<setup.length;i++)format.setByteBuffer("csd-"+i,ByteBuffer.wrap(setup[i]));
        for(MediaCodecInfo c:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
            if(c.isEncoder() || !c.isHardwareAccelerated())continue;
            try {
                if(!c.getCapabilitiesForType(mime).isFormatSupported(format))continue;
                decoder=MediaCodec.createByCodecName(c.getName());
                decoder.configure(format,null,null,0);
                decoder.start();
                serial=p.serial;codec=p.codec;width=p.width;height=p.height;
                return;
            } catch (IOException|RuntimeException unsupported){close();}
        }
        throw new IOException("No hardware decoder available");
    }

    Picture decode(ScreenPacket p) throws IOException {
        if(p.codec==0) {if(decoder!=null)close();return jpeg(p);}
        if(decoder==null || p.serial!=serial || p.codec!=codec || p.width!=width || p.height!=height)start(p);
        int index=decoder.dequeueInputBuffer(35000);
        if(index<0)throw new IOException("Decoder full");
        ByteBuffer input=decoder.getInputBuffer(index);
        int count=p.data.length-ScreenPacket.HEADER;
        if(input==null || input.remaining()<count)throw new IOException("Frame too large");
        input.put(p.data,ScreenPacket.HEADER,count);
        pts+=1000000L/p.fps;
        pending.put(pts,p);
        decoder.queueInputBuffer(index,0,count,pts,p.key?MediaCodec.BUFFER_FLAG_KEY_FRAME:0);
        if(pending.size()>7)throw new IOException("Decoder stalled");
        for(int n=0;n<4;n++){
            int out=decoder.dequeueOutputBuffer(info,Math.min(25000,1000000/p.fps));
            if(out==MediaCodec.INFO_TRY_AGAIN_LATER)return null;
            if(out<0)continue;
            try {
                if((info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0)continue;
                ScreenPacket origin=pending.remove(info.presentationTimeUs);
                if(origin==null)throw new IOException("Unknown frame timestamp");
                try(Image image=decoder.getOutputImage(out)){
                    if(image==null || image.getFormat()!=android.graphics.ImageFormat.YUV_420_888)
                        throw new IOException("No YUV output");
                    return new Picture(origin,bitmap(image));
                }
            } finally {decoder.releaseOutputBuffer(out,false);}
        }
        return null;
    }

    private Bitmap bitmap(Image image) throws IOException {
        Rect crop=image.getCropRect();
        if(crop.width()!=width || crop.height()!=height)throw new IOException("Invalid video crop");
        Image.Plane[] planes=image.getPlanes();
        ByteBuffer y=planes[0].getBuffer(),u=planes[1].getBuffer(),v=planes[2].getBuffer();
        int sy=planes[0].getRowStride(),su=planes[1].getRowStride(),sv=planes[2].getRowStride();
        int dy=planes[0].getPixelStride(),du=planes[1].getPixelStride(),dv=planes[2].getPixelStride();
        if(pixels==null || pixels.length!=width*height)pixels=new int[width*height];
        int i=0;
        for(int r=crop.top;r<crop.bottom;r++){
            int yy=y.position()+r*sy,uu=u.position()+(r>>1)*su,vv=v.position()+(r>>1)*sv;
            for(int x=crop.left;x<crop.right;x++){
                int l=((y.get(yy+x*dy)&255)-16)*298;
                int a=(u.get(uu+(x>>1)*du)&255)-128,b=(v.get(vv+(x>>1)*dv)&255)-128;
                pixels[i++]=0xff000000|clamp(l+459*b)<<16|clamp(l-55*a-136*b)<<8|clamp(l+541*a);
            }
        }
        return Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888);
    }

    private static int clamp(int x){return Math.max(0,Math.min(255,(x+128)>>8));}
    @Override public void close(){
        if(decoder!=null)try{decoder.release();}catch(RuntimeException ignored){}
        decoder=null;pending.clear();pixels=null;
    }
}
