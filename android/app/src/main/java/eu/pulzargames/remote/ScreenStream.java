package eu.pulzargames.remote;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.concurrent.TimeUnit;
import android.os.SystemClock;

// Independent mutually authenticated socket, same endpoint and session as the controller.
// No video writes or codec work on the input scheduler or under its monitor.
final class ScreenStream implements Runnable {
    private final Link link;
    private final String host,pin;
    private final int port;
    private final byte[] session;
    private final PreviewRate rate;
    private final Socket socket=new Socket();
    private final Thread worker;
    private volatile boolean closed;
    volatile byte[] region;
    volatile long inputRtt;
    ScreenStream(Link link,String host,int port,String pin,byte[] session,PreviewRate rate,byte[] region) {
        this.link=link;this.host=host;this.port=port;this.pin=pin;this.session=session;
        this.region=region;this.rate=rate;
        worker=new Thread(this,"Drawing preview");
    }
    void start(){worker.start();}
    void close(){
        closed=true;
        worker.interrupt();
        new Thread(()->{try{socket.close();}catch(IOException ignored){}},"End preview").start();
    }
    private static long now(){return SystemClock.elapsedRealtime();}

    @Override public void run(){
        String error="Preview interrupted. Retrying…";
        try(Socket remote=socket;ScreenDecoder decoder=new ScreenDecoder()){
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            KeyStore.PrivateKeyEntry client=Link.identity();
            if(closed)return;
            remote.setTcpNoDelay(true);
            remote.setSoTimeout(5000);
            remote.connect(new InetSocketAddress(host,port),4500);
            SecureStream tls=new SecureStream(remote.getInputStream(),remote.getOutputStream(),
                client.getPrivateKey(),(X509Certificate)client.getCertificate(),pin);
            if(tls.data.readUnsignedByte()!=1)throw new IOException("Session unavailable");
            tls.send(new Wire(14,0,now(),new byte[0]).encode(session));
            Wire hello=Wire.read(tls.data,session,1);
            if(hello.kind!=128 || hello.body.length!=0)throw new IOException("Preview handshake");
            int codec=rate.codec;
            long sequence=0;
            boolean decoderFallback=false;
            while(!closed){
                long begin=now();
                byte[] view=region;
                boolean zoomed=ByteBuffer.wrap(view).getFloat(8)<.99f;
                byte[] request=ScreenPacket.request(view,codec,rate.fps,rate.kbps,rate.limit(zoomed));
                tls.send(new Wire(15,++sequence,begin,request).encode(session));
                Wire response=Wire.read(tls.data,session,sequence+1);
                if(closed)return;
                int interval;
                if(response.kind==135){
                    ScreenPacket p=new ScreenPacket(response.body);
                    if(p.codec!=0 && p.codec!=codec)throw new IOException("Unexpected video format");
                    try{
                        ScreenDecoder.Picture image=decoder.decode(p);
                        if(image!=null)link.picture(this,image,decoderFallback);
                    }catch(RuntimeException|IOException failed){
                        if(p.codec==0)throw failed;
                        decoder.close();decoderFallback=true;codec=0;
                        link.previewStatus(this,"Video decoder unavailable. Switching to JPEG.");
                    }
                    interval=rate.interval(p.fps,response.body.length+44,now()-begin,inputRtt,zoomed);
                }else if(response.kind==133){
                    interval=Math.max(10,Math.min(50,1000/rate.fps));
                }else if(response.kind==132){
                    link.previewStatus(this,"Preview paused. Check Share screen and the selected display on Windows.");
                    interval=650;
                }else throw new IOException("Unexpected preview response");
                long delay=begin+interval-now();
                if(delay>0)TimeUnit.MILLISECONDS.sleep(Math.min(delay,3500));
            }
        }catch(InterruptedException stopped){Thread.currentThread().interrupt();}
        catch(GeneralSecurityException|IOException|RuntimeException failure){
            if(sequenceError(failure))error="Can't open preview. Check that the PC is running the updated desktop app.";
        }finally{if(!closed)link.previewEnded(this,error);}
    }

    private static boolean sequenceError(Exception e) {
        return e instanceof EOFException || e instanceof java.net.SocketException;
    }
}
