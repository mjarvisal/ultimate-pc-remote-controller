package eu.pulzargames.remote;

import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.SSLException;

public final class Link implements RemoteInput.Sink {
    interface Listener {
        void status(String message,boolean connected);
        void pairing(String fingerprint,String pin);
        void qrApproval(String address,String phoneCode);
        void frame(Bitmap image,float x,float y,float w,float h);
        void keyboardHint(boolean show);
        void displayChanged();
    }
    private static final UUID SERVICE=UUID.fromString("2f1e15f4-4d7b-4e31-af61-cf3ac6f3eb26");
    private static final String ALIAS="UltimateRemote.Client.v1";
    private static final byte[] EMPTY={};
    private final Context context;
    private final Listener listener;
    private final SharedPreferences peers;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final SecureRandom rng=new SecureRandom();
    private final List<Path> paths=new ArrayList<>(2);
    private long generation, sequence;
    private final RelativeMotion motion=new RelativeMotion();
    private long pointerPausedUntil;
    private boolean compensate=true;
    synchronized void compensation(boolean enabled){compensate=enabled;}
    private byte[] session, viewport;
    private long nextPreview,nextPing;
    private ScreenStream video;
    private int announced,displayed;
    private volatile String previewState="Preview idle";
    private long statsStart;
    private int pictures,bytes;
    private volatile String delivery="";
    String previewState(){return previewState+delivery;}
    private volatile boolean framePending;
    private CompletableFuture<Boolean> confirmation;
    private ScheduledExecutorService scheduler;
    private static long now(){return SystemClock.elapsedRealtime();}

    Link(Context context,Listener listener) {
        this.context=context.getApplicationContext();
        this.listener=listener;
        peers=context.getSharedPreferences("trusted_servers",Context.MODE_PRIVATE);
    }
    private static String endpoint(String host,int port){return host.toLowerCase(Locale.ROOT)+"#"+port;}
    private int attempt;
    private static final String LAST="@last";
    private SharedPreferences routes(){return context.getSharedPreferences("server_routes",Context.MODE_PRIVATE);}
    String lastServer(){
        SharedPreferences r=routes();
        if(!r.contains(LAST)){
            SharedPreferences c=context.getSharedPreferences("controls",Context.MODE_PRIVATE);
            String key=endpoint(c.getString("host",""),c.getInt("port",47381));
            r.edit().putString(LAST,peers.contains(key)?key:"").putString(key,c.getString("secondary","")).apply();
        }
        return r.getString(LAST,"");
    }
    List<String> servers(){
        String last=lastServer();
        List<String> keys=new ArrayList<>(peers.getAll().keySet());
        Collections.sort(keys);
        if(keys.remove(last))keys.add(0,last);
        return keys;
    }
    synchronized void resumeLast(){
        String last=lastServer();
        if(peers.contains(last))saved(last,1);
    }
    synchronized void saved(String key,int number){
        int split=key.lastIndexOf('#');
        String pin=peers.getString(key,null);
        if(split<1 || pin==null)return;
        String host=key.substring(0,split);
        if(host.startsWith("bt:"))host="bt:"+host.substring(3).toUpperCase(Locale.ROOT);
        int port=Integer.parseInt(key.substring(split+1));
        startSession();
        attempt=number;
        report("Connecting to "+host+" · "+number+"/3",false);
        open(host,port,pin,routes().getString(key,""),false,null);
    }
    void forget(String host,int port) {
        disconnect();
        String key=endpoint(host,port);
        if(key.equals(lastServer()))routes().edit().putString(LAST,"").apply();
        routes().edit().remove(key).apply();
        peers.edit().remove(endpoint(host,port)).apply();
    }
    private void post(long g,Runnable event) {
        ui.post(()->{synchronized(Link.this){if(g!=generation)return;} event.run();});
    }
    private void report(String text,boolean active){post(generation,()->listener.status(text,active));}
    @Override public synchronized boolean connected(){for(Path p:paths)if(p.ready)return true; return false;}
    void connect(String host,int port){connect(host,port,null);}
    synchronized void connect(String host,int port,String secondary) {
        startSession();
        open(host,port,peers.getString(endpoint(host,port),null),secondary,false,null);
    }

    synchronized void connectQr(QrInvite code) {
        String known=peers.getString(endpoint(code.host,code.port),null);
        if(known!=null && !known.equals(code.pin)) {
            code.close();
            report("PC identity changed. Verify the PC and forget its old identity before re-pairing.",false);
            return;
        }
        SharedPreferences controls=context.getSharedPreferences("controls",Context.MODE_PRIVATE);
        String secondary=null;
        if(code.host.equalsIgnoreCase(controls.getString("host","")) && code.port==controls.getInt("port",0))
            secondary=controls.getString("secondary",null);
        startSession();
        open(code.host,code.port,code.pin,secondary,false,code);
    }

    private void startSession() {
        stop();
        sequence=0;
        session=new byte[16];
        rng.nextBytes(session);
        nextPing=0;
        scheduler=Executors.newSingleThreadScheduledExecutor();
        long g=generation;
        scheduler.scheduleWithFixedDelay(()->tick(g),5,5,TimeUnit.MILLISECONDS);
        report("Connecting…",false);
    }
    private void open(String host,int port,String expected,String secondary,boolean backup,QrInvite qr) {
        Path path=new Path(host,port,expected,secondary,backup,qr);
        paths.add(path);
        new Thread(path::run,"Remote receiver").start();
    }
    synchronized void acceptPairing(boolean verified) {
        if(confirmation!=null) confirmation.complete(verified);
    }
    private void stop() {
        generation++; attempt=0;
        if(confirmation!=null) confirmation.complete(false);
        confirmation=null;
        if(scheduler!=null)scheduler.shutdownNow();
        for(Path p:paths)p.close();
        paths.clear();
        stopPreview();
        announced=0;
        pointerPausedUntil=0;
        motion.reset();
    }
    synchronized void disconnect() {stop();report("Disconnected",false);}
    private synchronized void lost(Path p,String reason) {
        if(!paths.remove(p))return;
        p.close();
        if(!connected()){
            int n=attempt;
            stop();
            if(p.ready || RetryPolicy.next(n)>0){
                long ticket=generation;
                int next=p.ready?1:RetryPolicy.next(n);
                String target=p.ready?lastServer():endpoint(p.host,p.port);
                report(p.ready?"Connection lost · reconnecting…":"Attempt "+n+"/3 failed · retrying…",false);
                ui.postDelayed(()->{synchronized(Link.this){
                    if(generation==ticket)saved(target,next);
                }},1500L*Math.max(1,n));
            }else report(n==3?"3 attempts failed. "+reason:reason,false);
        }
        else report("Connected · "+activeRoute()+" only",true);
    }
    private String activeRoute() {
        for(Path p: paths) if(p.ready) return p.radio ? "Bluetooth" : "TCP";
        return "";
    }
    private synchronized void tick(long g) {
        if(generation!=g)return;
        long t=now();
        for(int i=paths.size()-1;i>=0;i--) {
            Path p=paths.get(i);
            if(t>=p.deadline){lost(p,"Connection timed out");if(generation!=g)return;}
        }
        if(!connected())return;
        drainMotion(false);
        if(t>=nextPing){emit(1,EMPTY);nextPing=t+300;}
        if(viewport!=null) {
            Path tcp=null;
            for(Path path:paths)if(path.ready && !path.radio)tcp=path;
            if(tcp!=null){
                if(video==null && t>=nextPreview){
                    var prefs=context.getSharedPreferences("controls",Context.MODE_PRIVATE);
                    video=new ScreenStream(this,tcp.host,tcp.port,tcp.trusted,session.clone(),
                        PreviewRate.rate(prefs),viewport);
                    previewState="Opening encrypted preview…";
                    video.start();
                }
                if(video!=null)video.inputRtt=tcp.rtt;
            }else{
                if(video!=null)endVideo();
                if(t>=nextPreview){
                    emit(15,ScreenPacket.request(viewport,0,5,500,512));
                    nextPreview=t+1200;
                }
            }
        }
    }

    static synchronized KeyStore.PrivateKeyEntry identity() throws GeneralSecurityException,IOException {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if(!store.containsAlias(ALIAS)){
            KeyPairGenerator gen=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore");
            gen.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                // Android's TLS provider may sign a digest it has already computed.
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256).build());
            gen.generateKeyPair();
        }
        return (KeyStore.PrivateKeyEntry)store.getEntry(ALIAS,null);
    }

    private final class Path {
        final long g=generation;
        final boolean savedOnly=attempt>0;
        final byte[] id=session;
        final String host,expected,secondary;
        final int port;
        final boolean backup,radio;
        final QrInvite qr;
        final ArrayBlockingQueue<byte[]> queue=new ArrayBlockingQueue<>(192);
        volatile Closeable socket;
        volatile boolean closed;
        volatile Thread writer;
        long deadline=now()+15000;
        boolean ready;
        String trusted;
        long rtt=0;

        Path(String host,int port,String expected,String secondary,boolean backup,QrInvite qr) {
            this.qr=qr;
            this.host=host;this.port=port;this.expected=expected;this.secondary=secondary;
            this.backup=backup;this.radio=host.startsWith("bt:");
        }
        void close() {
            if(closed)return;
            closed=true;
            if(qr!=null)qr.close();
            if(writer!=null)writer.interrupt();
            new Thread(this::disposeSocket,"Remote disconnect").start();
        }
        void disposeSocket() {try {if(socket!=null)socket.close();}catch(IOException ignored){}}
        private void check() throws IOException {if(closed || g!=generation)throw new IOException("Cancelled");}
        private void run() {
            String error=qr==null?"Connection closed. Check the PC and pairing window.":
                "Pairing cancelled or code expired. Open a new code on Windows.";
            try {
                var client=identity();
                InputStream in;
                OutputStream out;
                if(radio){
                    BluetoothManager manager=context.getSystemService(BluetoothManager.class);
                    BluetoothSocket bt=manager.getAdapter().getRemoteDevice(host.substring(3)).createRfcommSocketToServiceRecord(SERVICE);
                    socket=bt;
                    synchronized(Link.this){check();}
                    bt.connect();
                    in=bt.getInputStream();out=bt.getOutputStream();
                } else {
                    Socket tcp=new Socket();
                    socket=tcp;
                    synchronized(Link.this){check();}
                    tcp.setTcpNoDelay(true);
                    tcp.connect(new InetSocketAddress(host,port),5000);
                    in=tcp.getInputStream();out=tcp.getOutputStream();
                }
                var tls=new SecureStream(in,out,client.getPrivateKey(),(X509Certificate)client.getCertificate(),expected);
                int gate=tls.data.readUnsignedByte();
                byte[] hello=EMPTY;
                String model=Build.MODEL.replaceAll("[^a-zA-Z0-9 ._-]","_");
                if(model.isEmpty())model="Android";
                model=model.substring(0,Math.min(36,model.length()));
                if(qr!=null){
                    if(gate!=3 || !qr.pin.equals(tls.fingerprint))return;
                    long remaining=qr.expires * 1000 - System.currentTimeMillis();
                    if(remaining<=0)return;
                    String phoneCode=QrInvite.comparison(SecureStream.digest((X509Certificate)client.getCertificate()));
                    synchronized(Link.this) {
                        check();
                        deadline=now()+Math.min(90000,remaining);
                        post(g,()->listener.qrApproval(host,phoneCode));
                    }
                    hello=qr.claim(model);
                } else if(gate==2 && !backup && !savedOnly){
                    String pin=String.format(Locale.ROOT,"%08d",rng.nextInt(100000000));
                    String fp=tls.fingerprint.substring(0,24).replaceAll("(.{4})(?!$)","$1  ");
                    var answer=new CompletableFuture<Boolean>();
                    synchronized(Link.this) {
                        check();
                        deadline=now()+90000;
                        confirmation=answer;
                        post(g,()->listener.pairing(fp,pin));
                    }
                    if(!answer.get(90,TimeUnit.SECONDS)) return;
                    hello=(pin+model).getBytes(StandardCharsets.UTF_8);
                } else if(gate!=1 || expected==null) {
                    error=gate==3?"Choose Scan PC QR code in the Android menu.":
                        "Open Pair with PIN on Windows to verify this PC.";
                    return;
                }
                synchronized(Link.this){check();}
                byte[] request=new Wire(qr==null?0:12,0,now(),hello).encode(id);
                try { tls.send(request); }
                finally {Arrays.fill(request,(byte)0);Arrays.fill(hello,(byte)0);}
                long next=1;
                if(qr!=null){
                    Wire approval=Wire.read(tls.data,id,next++);
                    if(approval.kind!=134 || approval.body.length!=0)throw new IOException();
                    synchronized(Link.this){check();}
                    tls.send(new Wire(13,0,now(),EMPTY).encode(id));
                }
                Wire response=Wire.read(tls.data,id,next++);
                if(response.kind!=128 || response.body.length!=0)throw new IOException();
                synchronized(Link.this){
                    check();
                    peers.edit().putString(endpoint(host,port),tls.fingerprint).apply();
                    if(!backup){
                        String key=endpoint(host,port);
                        routes().edit().putString(LAST,key).putString(key,secondary==null?"":secondary).apply();
                        attempt=0;
                    }
                    if(!backup)context.getSharedPreferences("controls",Context.MODE_PRIVATE).edit()
                        .putString("host",host).putInt("port",port).putString("secondary",secondary==null?"":secondary).apply();
                    trusted=tls.fingerprint;
                    ready=true;
                    deadline=now()+3000;
                    writer=new Thread(()->sendLoop(tls),"Remote sender");
                    writer.start();
                    report("Connected · "+(backup?"TCP + Bluetooth":activeRoute()),true);
                    if(!radio && secondary!=null && secondary.startsWith("bt:"))
                        open(secondary,port,tls.fingerprint,null,true,null);
                    nextPing=0;
                }
                for(long i=next;!closed;i++) receive(Wire.read(tls.data,id,i));
            } catch(SSLException ex) {error="Secure connection failed. Check pairing or the saved PC identity.";}
            catch(SecurityException ex){error="Bluetooth or key access denied";}
            catch(UnknownHostException ex){error="Cannot resolve the PC address";}
            catch(ConnectException ex){error="Cannot reach the PC listener";}
            catch(Exception ignored) { }
            finally {disposeSocket();lost(this,error);}
        }
        void sendLoop(SecureStream tls) {
            try {while(!closed)tls.send(queue.take());}
            catch(Exception ex){lost(this,"Send failed. Inputs released on disconnect.");}
        }
        void receive(Wire f) throws IOException {
            ByteBuffer body=ByteBuffer.wrap(f.body);
            if(f.kind==129 && f.body.length==8) {
                long t=now(),sample=t-body.getLong();
                synchronized(Link.this){
                    check();
                    if(sample<0 || sample>=3000)throw new IOException();
                    // A late echo cannot extend the connection beyond its original send time + 3s.
                    deadline=t-sample+3000;
                    rtt=rtt==0?Math.max(1,sample):Math.max(1,(rtt*3+sample)/4);
                }
            } else if(f.kind==130 && f.body.length==1) {
                post(g,()->listener.keyboardHint(f.body[0]!=0));
            } else if(f.kind==136 && f.body.length==4){
                synchronized(Link.this){check();revision(body.getInt());}
            } else if(f.kind==135 && f.body.length>32){
                try{
                    ScreenPacket packet=new ScreenPacket(f.body);
                    var decoded=ScreenDecoder.jpeg(packet);
                    synchronized(Link.this){
                        check();nextPreview=now()+360;
                        if(video==null)picture(null,decoded,false);
                    }
                }catch(RuntimeException|IOException unavailable){/* A bad picture cannot interrupt input. */}
            } else if(f.kind==133 && f.body.length==0) {
                synchronized(Link.this){check();nextPreview=now()+160;}
            } else if(f.kind==132 && f.body.length==0) {
                synchronized(Link.this){check();nextPreview=now()+650;previewState="Waiting for screen sharing";}
            } else throw new IOException("Unknown response");
        }
    }

    // One sequence number and identical bytes per command, even when both transports are live.
    private void emit(int kind,byte[] body) {
        if(!connected())return;
        byte[] frame=new Wire(kind,++sequence,now(),body).encode(session);
        for(int i=paths.size()-1;i>=0;i--) {
            Path p=paths.get(i);
            if(p.ready && !p.queue.offer(frame)) {
                lost(p,"Link congested. Reconnect to resume.");
                if(paths.isEmpty())return;
            }
        }
    }
    private void drainMotion(boolean finish) {
        long rtt=Long.MAX_VALUE;
        if(compensate)for(Path p:paths)if(p.ready && p.rtt>0)rtt=Math.min(rtt,p.rtt);
        if(motion.pull(now(),rtt==Long.MAX_VALUE?0:rtt,finish))
            emit(2,ByteBuffer.allocate(8).putInt(motion.outX).putInt(motion.outY).array());
    }
    private synchronized void command(int kind,byte[] body) {drainMotion(true); emit(kind,body);}
    // A click drains relative motion before the button packet. Discard both
    // pending movement and latency compensation so neither shifts its target.
    synchronized void pausePointerUntil(long uptime) {
        motion.reset();
        pointerPausedUntil=uptime;
    }
    synchronized void move(int dx,int dy) {
        if (connected() && SystemClock.uptimeMillis() >= pointerPausedUntil) motion.add(dx,dy);
    }
    void button(int button,boolean down){command(3,new byte[]{(byte)button,(byte)(down?1:0)});}
    void wheel(int horizontal,int vertical){command(4,ByteBuffer.allocate(8).putInt(horizontal).putInt(vertical).array());}
    @Override public void text(String s) {
        for(int pos=0;pos<s.length();) {
            int end=Math.min(s.length(),pos+2000);
            if(end<s.length() && Character.isHighSurrogate(s.charAt(end-1)))end--;
            command(5,s.substring(pos,end).getBytes(StandardCharsets.UTF_8));
            pos=end;
        }
    }
    @Override public void key(int vk,boolean down){command(6,new byte[]{(byte)(vk>>8),(byte)vk,(byte)(down?1:0)});}
    void reset(){command(7,EMPTY);}
    private synchronized void contact(int kind,int id,int phase,float x,float y,float pressure) {
        if(kind==8 && displayed==0)return;
        ByteBuffer b=ByteBuffer.allocate(kind==8?18:14).put((byte)id).put((byte)phase).putFloat(x).putFloat(y).putFloat(pressure);
        if(kind==8)b.putInt(displayed);
        command(kind,b.array());
    }
    void touch(int id,int phase,float x,float y,float pressure){contact(8,id,phase,x,y,pressure);}
    void pad(int id,int phase,float x,float y,float pressure){contact(10,id,phase,x,y,pressure);}
    synchronized void preview(float x,float y,float w,float h,int maxWidth,int maxHeight) {
        viewport=maxWidth<=0?null:ByteBuffer.allocate(24).putFloat(x).putFloat(y).putFloat(w).putFloat(h)
            .putInt(Math.min(2048,maxWidth)).putInt(Math.min(2048,maxHeight)).array();
        if(viewport==null){stopPreview();return;}
        if(video!=null)video.region=viewport;
        nextPreview=0;
    }
    private void endVideo(){
        ScreenStream old=video;video=null;
        if(old!=null)old.close();
        nextPreview=0;
        statsStart=0;pictures=bytes=0;delivery="";
    }
    synchronized void previewPreferencesChanged(){endVideo();}
    synchronized void stopPreview(){viewport=null;displayed=0;endVideo();previewState="Preview idle";}
    synchronized void previewStatus(ScreenStream source,String message){
        if(video==source){previewState=message;delivery="";}
    }
    synchronized void previewEnded(ScreenStream source,String reason){
        if(source!=video)return;
        video=null;nextPreview=now()+900;previewState=reason;
    }

    private void revision(int next){
        if(next<=announced)return;
        boolean reset=announced!=0;
        announced=next;
        displayed=0;
        if(reset && viewport!=null){
            previewState="Updating display…";
            post(generation,listener::displayChanged);
        }
    }

    synchronized void picture(ScreenStream source,ScreenDecoder.Picture picture,boolean fallback){
        ScreenPacket p=picture.packet;
        if(source!=video || viewport==null || p.revision<announced)return;
        revision(p.revision);
        bytes+=p.data.length+44;
        if(framePending)return;
        framePending=true;
        long g=generation;
        ui.post(()->{
            synchronized(Link.this){
                framePending=false;
                if(generation!=g || source!=video || viewport==null || p.revision!=announced)return;
                if(displayed==0 && (p.x!=0 || p.y!=0 || p.w<.99999f || p.h<.99999f))return;
                displayed=p.revision;
                long stamp=now();
                if(statsStart==0)statsStart=stamp;
                pictures++;
                if(stamp-statsStart>=1200){
                    double elapsed=(stamp-statsStart)/1000d;
                    long rtt=0;
                    for(Path path:paths)if(path.ready && path.radio==(source==null))rtt=path.rtt;
                    delivery=String.format(Locale.getDefault(),"\n%.1f fps received  ·  %.2f Mbps  ·  input RTT %d ms",
                        pictures/elapsed,bytes*8/elapsed/1000000,rtt);
                    statsStart=stamp;pictures=bytes=0;
                }
                String encoding=p.codec==1?"H.264":p.codec==2?"HEVC":fallback?"JPEG fallback":"JPEG";
                previewState=(p.wgc?"Windows Graphics Capture":"GDI")+"  ·  "+encoding+
                    "  ·  "+p.width+" × "+p.height+"  ·  "+p.fps+" fps limit";
            }
            listener.frame(picture.bitmap,p.x,p.y,p.w,p.h);
        });
    }
    void gamepad(int buttons,float lx,float ly,float rx,float ry,float lt,float rt) {
        command(11,ByteBuffer.allocate(28).putInt(buttons).putFloat(lx).putFloat(ly).putFloat(rx)
            .putFloat(ry).putFloat(lt).putFloat(rt).array());
    }
}
