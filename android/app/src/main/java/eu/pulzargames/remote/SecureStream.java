package eu.pulzargames.remote;

import java.io.*;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.net.Socket;
import javax.net.ssl.*;

/** TLS over a blocking duplex stream. Uses the identical engine on TCP and RFCOMM.
 *  One reader, one writer. Closing the underlying transport cancels both. */
final class SecureStream extends InputStream {
    private final InputStream source;
    private final OutputStream destination;
    private final SSLEngine engine;
    private final ByteBuffer ciphertext=ByteBuffer.allocate(65536);
    private final ByteBuffer plain=ByteBuffer.allocate(65536);
    private final ByteBuffer encoded=ByteBuffer.allocate(65536);
    private final ByteBuffer empty=ByteBuffer.allocate(0);
    private final Object writeLock=new Object();
    final DataInputStream data=new DataInputStream(this);
    final String fingerprint;

    SecureStream(InputStream in,OutputStream out,PrivateKey key,X509Certificate cert,String pin)
            throws GeneralSecurityException,IOException {
        source=in;
        destination=out;
        SSLContext context=SSLContext.getInstance("TLS");
        context.init(new KeyManager[]{new ClientIdentity(cert,key)},new TrustManager[]{new HostPin(pin)},null);
        engine=context.createSSLEngine();
        engine.setUseClientMode(true);
        engine.setEnabledProtocols(new String[]{"TLSv1.3"});
        // Keep Buffer return signatures compatible with the Android 10 runtime.
        ((Buffer)ciphertext).limit(0);
        ((Buffer)plain).limit(0);
        engine.beginHandshake();
        while(true) {
            switch(engine.getHandshakeStatus()) {
                case NEED_TASK: tasks(); break;
                case NEED_WRAP: synchronized(writeLock){wrap(empty);} break;
                case NEED_UNWRAP: unwrap(); break;
                case NOT_HANDSHAKING:
                case FINISHED:
                    fingerprint=digest((X509Certificate)engine.getSession().getPeerCertificates()[0]);
                    if(pin!=null && !pin.equals(fingerprint)) throw new SSLPeerUnverifiedException("PC key changed");
                    return;
                default: throw new SSLException("Unsupported handshake");
            }
        }
    }

    static String digest(X509Certificate certificate) throws GeneralSecurityException {
        byte[] sha=MessageDigest.getInstance("SHA-256").digest(certificate.getPublicKey().getEncoded());
        StringBuilder text=new StringBuilder(64);
        for(byte v:sha) text.append(String.format(java.util.Locale.ROOT,"%02X",v&255));
        return text.toString();
    }
    private void tasks() {
        Runnable task;
        while((task=engine.getDelegatedTask())!=null) task.run();
    }
    private void refill() throws IOException {
        ciphertext.compact();
        if(!ciphertext.hasRemaining()) throw new SSLException("Oversized record");
        int n=source.read(ciphertext.array(),ciphertext.position(),ciphertext.remaining());
        if(n<0) throw new EOFException("Peer disconnected");
        ((Buffer)ciphertext).position(ciphertext.position()+n);
        ((Buffer)ciphertext).flip();
    }
    private void unwrap() throws IOException {
        if(!ciphertext.hasRemaining()) refill();
        plain.compact();
        SSLEngineResult r=engine.unwrap(ciphertext,plain);
        ((Buffer)plain).flip();
        switch(r.getStatus()) {
            case CLOSED: throw new EOFException("Peer disconnected");
            case BUFFER_UNDERFLOW: refill(); break;
            case BUFFER_OVERFLOW: throw new SSLException("Oversized plaintext");
            case OK: break;
        }
    }
    private void wrap(ByteBuffer input) throws IOException {
        ((Buffer)encoded).clear();
        SSLEngineResult r=engine.wrap(input,encoded);
        if(r.getStatus()!=SSLEngineResult.Status.OK) throw new SSLException("TLS write failed");
        if(encoded.position()>0) {
            destination.write(encoded.array(),0,encoded.position());
            destination.flush();
        } else if(input.hasRemaining() && r.bytesConsumed()==0) throw new SSLException("TLS writer stalled");
    }
    void send(byte[] frame) throws IOException {
        synchronized(writeLock) {
            ByteBuffer input=ByteBuffer.wrap(frame);
            while(input.hasRemaining()) wrap(input);
        }
    }
    @Override public int read(byte[] b,int off,int n) throws IOException {
        if(n==0) return 0;
        while(!plain.hasRemaining()) {
            switch(engine.getHandshakeStatus()) {
                case NEED_TASK: tasks(); break;
                case NEED_WRAP: synchronized(writeLock){wrap(empty);} break;
                default: unwrap();
            }
        }
        n=Math.min(n,plain.remaining());
        plain.get(b,off,n);
        return n;
    }
    @Override public int read() throws IOException {
        byte[] b=new byte[1];
        read(b,0,1);
        return b[0]&255;
    }

    private static final class HostPin implements X509TrustManager {
        private final String expected;
        HostPin(String expected){this.expected=expected;}
        @Override public void checkServerTrusted(X509Certificate[] chain,String type) throws CertificateException {
            if(chain==null || chain.length!=1 || !"EC".equals(chain[0].getPublicKey().getAlgorithm()))
                throw new CertificateException("Expected a single EC host identity");
            chain[0].checkValidity();
            try {
                chain[0].verify(chain[0].getPublicKey());
                // Unknown keys can only enter explicit manual enrollment in Link.
                if(expected!=null && !expected.equals(digest(chain[0]))) throw new CertificateException("PC key changed");
            } catch(GeneralSecurityException ex) {throw new CertificateException("Untrusted PC key",ex);}
        }
        @Override public void checkClientTrusted(X509Certificate[] c,String t) throws CertificateException {
            throw new CertificateException("Client only");
        }
        @Override public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
    }
    private static final class ClientIdentity extends X509ExtendedKeyManager {
        final X509Certificate cert;
        final PrivateKey key;
        ClientIdentity(X509Certificate cert,PrivateKey key) {this.cert=cert; this.key=key;}
        @Override public String chooseEngineClientAlias(String[] k,Principal[] p,SSLEngine engine) {return "remote";}
        @Override public String chooseClientAlias(String[] k,Principal[] p,Socket s) {return "remote";}
        @Override public String[] getClientAliases(String k,Principal[] p){return new String[]{"remote"};}
        @Override public X509Certificate[] getCertificateChain(String alias) {return new X509Certificate[]{cert};}
        @Override public PrivateKey getPrivateKey(String alias){return key;}
        @Override public String[] getServerAliases(String k,Principal[] p){return null;}
        @Override public String chooseServerAlias(String k,Principal[] p,Socket s){return null;}
    }
}
