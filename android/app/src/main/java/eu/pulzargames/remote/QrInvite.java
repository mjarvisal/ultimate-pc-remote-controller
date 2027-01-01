package eu.pulzargames.remote;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/** Parsed only from the in-app scanner. No URL handlers, DNS lookups, or persistent secrets. */
final class QrInvite implements AutoCloseable {
    private static final String PREFIX = "urpc:1:";
    final String host;
    final int port;
    final String pin;
    final long expires;
    private byte[] token;

    private QrInvite(String host,int port,String pin,long expires,byte[] token) {
        this.host=host;
        this.port=port;
        this.pin=pin;
        this.expires=expires;
        this.token=token;
    }

    private static void require(boolean valid) {
        if(!valid)throw new IllegalArgumentException("Invalid pairing code. Scan the code in Ultimate PC Remote.");
    }

    static QrInvite parse(String text,long epochSeconds) {
        require(text!=null && text.startsWith(PREFIX) && (text.length()==113 || text.length()==129));
        String data=text.substring(PREFIX.length());
        require(data.matches("[A-Za-z0-9_-]+"));
        byte[] raw=Base64.getUrlDecoder().decode(data);
        try {
            require(Base64.getUrlEncoder().withoutPadding().encodeToString(raw).equals(data));
            ByteBuffer b=ByteBuffer.wrap(raw);
            int size=b.get()&255;
            require((size==4 || size==16) && raw.length==75+size);
            byte[] ip=new byte[size];
            b.get(ip);
            InetAddress address=InetAddress.getByAddress(ip);
            require(address.getAddress().length==size && !address.isLoopbackAddress() &&
                    !address.isAnyLocalAddress() && !address.isLinkLocalAddress() && !address.isMulticastAddress());
            if(size==4)require(ip[0]!=0 && (ip[0]&255)<224);
            int port=b.getShort()&65535;
            require(port>=1024);
            long expiry=b.getLong();
            if(expiry<=epochSeconds || expiry>epochSeconds+120)
                throw new IllegalArgumentException("Pairing code expired or clocks differ. Open a new code on Windows.");
            StringBuilder pin=new StringBuilder(64);
            for(int i=0;i<32;i++)pin.append(String.format(Locale.ROOT,"%02X",b.get()&255));
            byte[] token=new byte[32];
            b.get(token);
            return new QrInvite(address.getHostAddress(),port,pin.toString(),expiry,token);
        } catch(UnknownHostException bad) {
            throw new IllegalArgumentException("Invalid pairing address.");
        } finally {Arrays.fill(raw,(byte)0);}
    }

    static String comparison(String phoneKey) {
        return phoneKey.substring(0,4)+"-"+phoneKey.substring(4,8)+"-"+phoneKey.substring(8,12);
    }

    synchronized byte[] claim(String model) {
        require(token!=null);
        byte[] label=model.getBytes(StandardCharsets.UTF_8);
        require(label.length>0 && label.length<=96);
        byte[] body=ByteBuffer.allocate(32+label.length).put(token).put(label).array();
        close();
        return body;
    }

    @Override public synchronized void close() {
        if(token!=null) Arrays.fill(token,(byte)0);
        token=null;
    }
}
