package eu.pulzargames.remote;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.SSLException;
import java.util.Base64;
import javax.imageio.ImageIO;

// This runs the actual controller TLS engine and wire format with a disposable test identity.
public final class ProtocolTest {
    static final BufferedReader terminal=new BufferedReader(new InputStreamReader(System.in));
    static int primary,backup;
    static String pin;
    static KeyStore.PrivateKeyEntry client;
    static final byte[] session=new byte[16];
    static final byte[] empty={};
    static long now(){return System.nanoTime()/1000000;}
    static void event(String name)throws IOException{
        System.out.println(name);
        if(!"OK".equals(terminal.readLine()))throw new IOException("test host failed");
    }
    static void check(boolean test){
        if(!test)throw new AssertionError();
    }
    static class Conn implements AutoCloseable {
        Socket socket=new Socket();
        SecureStream s;
        final byte[] id;
        long response=1;
        Conn(int port,String expected)throws Exception {
            this(port,expected,client,session);
        }
        Conn(int port,String expected,KeyStore.PrivateKeyEntry identity,byte[] id)throws Exception {
            this.id=id;
            socket.connect(new InetSocketAddress("127.0.0.1",port),3000);
            socket.setSoTimeout(6000);
            socket.setTcpNoDelay(true);
            try {
                InputStream stream=socket.getInputStream();
                if(port==backup)stream=new FilterInputStream(stream) {
                    @Override public int read(byte[] b,int off,int len)throws IOException {
                        return super.read(b,off,Math.min(11,len));
                    }
                };
                s=new SecureStream(stream,socket.getOutputStream(),identity.getPrivateKey(),
                    (X509Certificate)identity.getCertificate(),expected);
            } catch(Exception e){close();throw e;}
        }
        void open(boolean enroll)throws Exception {
            check(s.fingerprint.equals(pin));
            check(s.data.readUnsignedByte()==(enroll?2:1));
            send(0,0,enroll?"87654321Cross-platform".getBytes(StandardCharsets.UTF_8):empty);
            expect(128);
        }
        void send(int kind,long seq,byte[] data)throws IOException {
            s.send(new Wire(kind,seq,now(),data).encode(id));
        }
        Wire expect(int kind)throws IOException{
            Wire frame=Wire.read(s.data,id,response++);
            check(frame.kind==kind);return frame;
        }
        void closed()throws Exception{
            try{ s.data.readUnsignedByte();throw new AssertionError("Expected close"); }
            catch(SocketTimeoutException e){throw e;}
            catch(IOException expected){}
        }
        public void close()throws IOException{socket.close();}
    }
    static long sec(){return System.currentTimeMillis()/1000;}
    // Receive only the actual QRCoder PNG bytes over the test pipe. No text side channel.
    static String scan(String command)throws Exception {
        System.out.println(command);
        var img=ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(terminal.readLine())));
        int width=img.getWidth(),height=img.getHeight();
        var plane=ByteBuffer.allocate(width*height);
        for(int y=0;y<height;y++)for(int x=0;x<width;x++)
            plane.put(y*width+x,(byte)(img.getRGB(x,y)&255));
        var decoder=new QrImageDecoder(width,height);
        decoder.load(plane,width,height,width,1);
        String result=decoder.read();
        if(result==null)throw new AssertionError("Windows QR image not recognized");
        return result;
    }
    static void invalid(String data,long time){
        try(var ignored=QrInvite.parse(data,time)){throw new AssertionError("Invalid QR accepted");}
        catch(IllegalArgumentException expected){}
    }
    static byte[] ticket(String qr){
        try(var invite=QrInvite.parse(qr,sec())) {
            check(invite.host.equals("192.168.50.20") && invite.port==primary && invite.pin.equals(pin));
            byte[] token=invite.claim("Scan test");
            try{invite.claim("Scan test");throw new AssertionError("Ticket consumed twice");}
            catch(IllegalArgumentException expected){}
            return token;
        }
    }
    static void rejectQr(byte[] request,int kind)throws Exception{
        try(var conn=new Conn(primary,pin)) {
            check(conn.s.data.readUnsignedByte()==3);
            conn.send(kind,0,request);
            conn.closed();
        }
    }
    static void testQr(boolean relay)throws Exception {
        String ipv6=scan("IMAGE6");
        try(var invite=QrInvite.parse(ipv6,sec())){
            check(InetAddress.getByName(invite.host).equals(InetAddress.getByName("fd12:3456::55")));
            check(invite.pin.equals(pin) && invite.port==55555);
        }
        String v4=scan("IMAGE4");
        ticket(v4);
        invalid(v4,sec()+91);
        invalid(v4,sec()-900);
        invalid(v4+"=",sec());
        invalid(v4.replace("urpc:1:","urpc:2:"),sec());
        invalid("https://example.com",sec());
        byte[] raw=Base64.getUrlDecoder().decode(v4.substring(7));
        raw[1]=127;
        invalid("urpc:1:"+Base64.getUrlEncoder().withoutPadding().encodeToString(raw),sec());
        check(QrInvite.comparison("ABCD12345678CDEF").equals("ABCD-1234-5678"));
        if(!relay)return;
        // Optional batch of fresh, randomly generated invitations, decoded from PNG.
        int pairs=Integer.parseInt(System.getenv().getOrDefault("REMOTE_QR_PAIRS","0"));
        for(int i=0;i<pairs;i++){
            ticket(scan("IMAGE4"));
            try(var invite=QrInvite.parse(scan("IMAGE6"),sec())){
                check(InetAddress.getByName(invite.host).equals(InetAddress.getByName("fd12:3456::55")));
                check(invite.pin.equals(pin) && invite.port==55555);
            }
        }
        if(pairs>0)System.err.println("PASS "+(pairs*2)+" additional Windows QR images");
        byte[] cancelled=ticket(scan("QR"));
        event("CANCEL");
        byte[] expired=ticket(scan("QR"));
        try(var stale=new Conn(primary,pin)) {
            check(stale.s.data.readUnsignedByte()==3);
            event("EXPIRE");
            stale.send(12,0,expired);
            stale.closed();
        }
        byte[] denied=ticket(scan("QR"));
        rejectQr(cancelled,12);
        rejectQr(expired,12);
        byte[] wrong=denied.clone();
        wrong[0]^=1;
        rejectQr(wrong,12);
        rejectQr("12345678Other".getBytes(StandardCharsets.UTF_8),0);
        rejectQr(denied,12);
        event("DENY-CHECK");
        byte[] lost=ticket(scan("QR"));
        rejectQr(denied,12);
        try(var abandoned=new Conn(primary,pin)) {
            check(abandoned.s.data.readUnsignedByte()==3);
            abandoned.send(12,0,lost);
            abandoned.expect(134);
            abandoned.send(13,0,new byte[]{1});
            abandoned.closed();
        }
        event("BAD-ACK");
        byte[] disconnected=ticket(scan("QR"));
        rejectQr(lost,12);
        try(var phone=new Conn(primary,pin)) {
            check(phone.s.data.readUnsignedByte()==3);
            phone.send(12,0,disconnected);
            check(phone.expect(134).body.length==0);
            // Closing the socket here simulates leaving the app before the ACK.
        }
        event("NO-ACK");
        byte[] valid=ticket(scan("QR"));
        rejectQr(disconnected,12);
        try(var live=new Conn(primary,pin)){
            check(live.s.data.readUnsignedByte()==3);
            live.send(12,0,valid);
            check(live.expect(134).body.length==0);
            live.send(13,0,empty);
            live.expect(128);
            live.send(1,1,empty); live.expect(129);
            event("QR-PAIRED");
            live.closed();
        }
        scan("QR");
        rejectQr(valid,12);
    }
    static byte[] touch(int phase,int revision) {
        return ByteBuffer.allocate(18).put((byte)0).put((byte)phase).putFloat(.5f).putFloat(.5f)
            .putFloat(.7f).putInt(revision).array();
    }
    static byte[] gamepad(int buttons) {
        return ByteBuffer.allocate(28).putInt(buttons).putFloat(-1f).putFloat(.5f)
            .putFloat(.25f).putFloat(-.75f).putFloat(.125f).putFloat(1f).array();
    }
    // Each simulated phone has its own disposable P-256 key and sequence space.
    static KeyStore.PrivateKeyEntry identity(InputStream stream)throws Exception {
        KeyStore ks=KeyStore.getInstance("PKCS12");
        ks.load(stream,"testonly".toCharArray());
        return (KeyStore.PrivateKeyEntry)ks.getEntry(ks.aliases().nextElement(),
            new KeyStore.PasswordProtection("testonly".toCharArray()));
    }
    static byte[] sessionId() {
        var id=new byte[16];new SecureRandom().nextBytes(id);return id;
    }
    static void sync(Conn c,long seq)throws Exception {
        c.send(1,seq,empty);c.expect(129);
    }
    static byte[] screenRequest() {
        return ByteBuffer.allocate(32).putFloat(0).putFloat(0).putFloat(1).putFloat(1)
            .putInt(1280).putInt(720).put((byte)1).put((byte)60).putShort((short)0).putInt(4000).array();
    }
    static void checkPreview(KeyStore.PrivateKeyEntry phone,Conn input,boolean allowed)throws Exception {
        try(var video=new Conn(primary,pin,phone,input.id)){
            check(video.s.data.readUnsignedByte()==1);
            video.send(14,0,empty);video.expect(128);
            video.send(15,1,screenRequest());
            check(video.expect(allowed?135:132).body.length==(allowed?120032:0));
        }
    }
    static void multiplePhones()throws Exception {
        event("MULTI-BEGIN");
        var phones=new KeyStore.PrivateKeyEntry[5];
        for(int i=0;i<phones.length;i++) {
            System.out.println("NEW-PHONE");
            phones[i]=identity(new ByteArrayInputStream(Base64.getDecoder().decode(terminal.readLine())));
            try(var enrollment=new Conn(primary,pin,phones[i],sessionId())) {
                check(enrollment.s.data.readUnsignedByte()==2);
                enrollment.send(0,0,("87654321Phone "+i).getBytes(StandardCharsets.UTF_8));
                enrollment.expect(128);
            }
            event("PHONE-CLOSED");
        }
        try(var a=new Conn(primary,pin,phones[0],sessionId())) {
            a.open(false);
            try(var b=new Conn(primary,pin,phones[1],sessionId());
                var c=new Conn(primary,pin,phones[2],sessionId());
                var d=new Conn(primary,pin,phones[3],sessionId())) {
                b.open(false);c.open(false);d.open(false);
                // A second transport is admissible even with four controllers.
                try(var radio=new Conn(backup,pin,phones[0],a.id)) {
                    radio.open(false);
                    try(var extra=new Conn(primary,pin,phones[4],sessionId())) {
                        extra.open(false);
                        throw new AssertionError("Fifth controller admitted");
                    } catch(SocketTimeoutException e){throw e;}
                    catch(IOException expected){}
                    event("FOUR-PHONES");
                    int button=4;
                    for(Conn phone:new Conn[]{a,b,c,d}) {
                        phone.send(11,1,gamepad(button));sync(phone,2);button<<=1;
                    }
                    a.send(6,3,new byte[]{0,65,1});sync(a,4);
                    b.send(5,3,"blocked".getBytes(StandardCharsets.UTF_8));sync(b,4);
                    c.send(3,3,new byte[]{1,1});sync(c,4);
                    d.send(7,3,empty);sync(d,4);
                    checkPreview(phones[1],b,false);
                    event("PRIORITY");
                }
                checkPreview(phones[1],b,true);
                a.send(3,5,new byte[]{1,1});sync(a,6);
                b.send(6,5,new byte[]{0,66,1});sync(b,6);
                event("PREEMPTED");
                b.close();
                event("OWNER-LEFT");
                c.send(5,5,"third".getBytes(StandardCharsets.UTF_8));sync(c,6);
                event("THIRD-OWNER");
                checkPreview(phones[2],c,false);
                c.send(5,7,"blocked".getBytes(StandardCharsets.UTF_8));
                c.send(11,8,gamepad(64));sync(c,9);
                event("PAIR-PAUSED");
                d.closed();
            }
            event("FIRST-AGAIN");
            a.send(5,7,"first".getBytes(StandardCharsets.UTF_8));sync(a,8);
        }
        event("MULTI-END");
        // Pair while someone is already playing. Then let a returning
        // higher-priority owner go silent while both other phones stay live.
        try (var a = new Conn(primary,pin,phones[0],sessionId())) {
            a.open(false);
            a.send(11,1,gamepad(4));sync(a,2);
            event("PAIR-DURING-PLAY");
            try (var d = new Conn(primary,pin,phones[3],sessionId())) {
                check(d.s.data.readUnsignedByte()==2);
                d.send(0,0,"87654321Phone 3".getBytes(StandardCharsets.UTF_8));
                d.expect(128);
                d.send(11,1,gamepad(8));sync(d,2);
                event("PLAYER-ADDED");
                try(var b = new Conn(primary,pin,phones[1],sessionId())) {
                    b.open(false);
                    b.send(11,1,gamepad(16));
                    b.send(6,2,new byte[]{0,67,1});sync(b,3);
                    event("OWNER-RECONNECTED");
                    for(int i=3;i<14;i++){
                        Thread.sleep(300);
                        sync(a,i);
                        sync(d,i);
                    }
                    b.closed();
                    a.send(5,14,"resumed".getBytes(StandardCharsets.UTF_8));sync(a,15);
                    event("OWNER-TIMED-OUT");
                }
            }
        }
        event("PLAY-END");
    }
    static void media(Conn input)throws Exception {
        byte[] request=screenRequest();
        try(var invalid=new Conn(primary,pin)) {
            check(invalid.s.data.readUnsignedByte()==1);
            byte[] wrong=session.clone();wrong[0]^=1;
            invalid.s.send(new Wire(14,0,now(),empty).encode(wrong));invalid.closed();
        }
        try(var video=new Conn(primary,pin)) {
            check(video.s.data.readUnsignedByte()==1);
            video.send(14,0,empty); video.expect(128);
            video.send(15,1,request);
            byte[] initial=video.expect(135).body;
            check(initial.length==120032 && initial[24]==0 && initial[27]==15);
            var picture=new ScreenPacket(initial);
            check(picture.key && picture.width==1280 && picture.height==720 && picture.wgc);
            int old=picture.revision;
            event("STALL");
            video.send(15,2,request);
            input.send(6,1,new byte[]{0,68,1});
            input.send(1,2,empty);input.expect(129);
            event("CHANGE");
            check(ByteBuffer.wrap(input.expect(136).body).getInt()>old);
            input.send(8,3,touch(0,old));input.send(1,4,empty); input.expect(129);
            event("RESUME");
            int revision=ByteBuffer.wrap(input.expect(136).body).getInt();
            video.expect(132);
            video.send(15,3,request);
            byte[] current=video.expect(135).body;
            var replacement=new ScreenPacket(current);
            check(replacement.revision==revision && replacement.codec==1 && replacement.fps==60);
            input.send(8,5,touch(0,old));
            input.send(8,6,touch(0,revision));input.send(8,7,touch(2,revision));
            // An out-of-order media request must close only the preview stream.
            video.send(15,5,request);video.closed();
        }
        input.send(6,8,new byte[]{0,68,0});input.send(1,9,empty);input.expect(129);
        event("MEDIA-CHECK");
    }
    public static void main(String[] args)throws Exception {
        if(System.getenv("REMOTE_CONSCRYPT_JAR")!=null) {
            var provider=(java.security.Provider)Class.forName("org.conscrypt.OpenSSLProvider").getConstructor().newInstance();
            Security.insertProviderAt(provider,1);
        }
        try(var in=new FileInputStream(args[0])){client=identity(in);}
        primary=Integer.parseInt(args[1]);backup=Integer.parseInt(args[2]);pin=args[3];
        new SecureRandom().nextBytes(session);
        try(var denied=new Conn(primary,null)) {
            try{denied.open(true);throw new AssertionError("Wrong PIN accepted");}
            catch(SocketTimeoutException e){throw e;}
            catch(IOException expected){}
        }
        event("DENIED");
        try(var first=new Conn(primary,null)) {
            first.open(true);
            event("PAIRED");
            check(first.expect(130).body[0]==1);
            first.send(1,1,empty);first.expect(129);
            try(var second=new Conn(backup,pin)) {
                second.open(false);
                second.expect(130);
                byte[] move=new Wire(2,2,now(),ByteBuffer.allocate(8).putInt(7).putInt(-9).array()).encode(session);
                second.s.send(move);first.s.send(move);
                first.send(3,3,new byte[]{1,1});
                first.send(3,4,new byte[]{1,0});
                first.send(9,5,ByteBuffer.allocate(24).putFloat(0).putFloat(0).putFloat(1).putFloat(1).putInt(400).putInt(300).array());
                check(first.expect(131).body.length==120016);
                second.send(3,3,new byte[]{1,1});
                second.send(3,4,new byte[]{1,0});
                // One controller report crosses both paths. Wait for both readers before failover.
                byte[] pad=new Wire(11,6,now(),gamepad(4)).encode(session);
                first.s.send(pad);second.s.send(pad);
                first.send(1,7,empty);second.send(1,7,empty);
                first.expect(129);second.expect(129);
                first.close();
                // Wait for failover, then request the small inline Bluetooth frame.
                Thread.sleep(370);
                byte[] region=ByteBuffer.allocate(24).putFloat(0).putFloat(0).putFloat(1).putFloat(1).putInt(1600).putInt(900).array();
                second.send(15,8,ScreenPacket.request(region,2,60,8000,1600));
                var bluetoothFrame=new ScreenPacket(second.expect(135).body);
                check(bluetoothFrame.codec==0 && bluetoothFrame.fps==3 && bluetoothFrame.width<=512 && bluetoothFrame.height<=512);
                second.send(11,9,gamepad(8));
                second.send(5,10,"Ääö Ş 中文 🖋".getBytes(StandardCharsets.UTF_8));
                second.send(6,11,new byte[]{0,65,1});
                second.send(1,12,empty);second.expect(129);
                event("CHECK");
                Thread.sleep(800);
                second.send(1,12,empty);second.expect(129);
                second.closed();
                event("TIMED");
            }
        }
        try(var wrong=new Conn(primary,"00".repeat(32))) {
            throw new AssertionError("Changed pin trusted");
        } catch(SSLException expected){}
        new SecureRandom().nextBytes(session);
        try(var remembered=new Conn(primary,pin)){
            remembered.open(false);
            media(remembered);
            // Releasing all inputs for the keyboard must retain the existing player slot.
            remembered.send(11,10,gamepad(16));
            remembered.send(7,11,empty);
            remembered.send(11,12,gamepad(32));
            remembered.send(1,13,empty);remembered.expect(129);
            event("REVOKE");
            remembered.closed();
        }
        try(var revoked=new Conn(primary,pin)){
            revoked.open(false);
            throw new AssertionError("Revoked client accepted");
        } catch(SocketTimeoutException e){throw e;}
        catch(IOException expected){}
        testQr(args[4].equals("relay"));
        event("DONE");
        multiplePhones();
    }
}
