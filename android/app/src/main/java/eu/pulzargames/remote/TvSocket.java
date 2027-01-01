package eu.pulzargames.remote;

import android.os.Handler;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.handshake.ServerHandshake;

/** A dedicated WSS channel. A new fingerprint becomes trusted only after on-TV approval. */
class TvSocket extends WebSocketClient {
    interface Listener {
        void opened(TvSocket channel);
        void message(TvSocket channel, String data);
        void closed(TvSocket channel);
    }

    private final Handler ui;
    private final Listener listener;
    private final AtomicInteger pending = new AtomicInteger();
    private volatile boolean stopped;
    volatile String fingerprint = "";
    volatile boolean identityChanged;

    TvSocket(URI endpoint, String expected, Handler ui, Listener listener) throws GeneralSecurityException {
        super(endpoint, new Draft_6455(Collections.emptyList(), 2 * 1024 * 1024), null, 5000);
        this.ui = ui;
        this.listener = listener;
        setTcpNoDelay(true);
        setConnectionLostTimeout(25);
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, new TrustManager[] {new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                throw new CertificateException("Client certificates not supported");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("Missing TV certificate");
                try {
                    fingerprint = Base64.getEncoder().encodeToString(
                            MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded()));
                } catch (GeneralSecurityException ex) {
                    throw new CertificateException(ex);
                }
                if (!expected.isEmpty() && !expected.equals(fingerprint)) {
                    identityChanged = true;
                    throw new CertificateException("TV identity changed");
                }
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, null);
        setSocketFactory(ssl.getSocketFactory());
    }

    @Override protected void onSetSSLParameters(SSLParameters parameters) {
        // TVs use self-signed certificates without an IP SAN. This connection checks the
        // paired certificate above instead. Never change app-wide trust or hostname checks.
        parameters.setEndpointIdentificationAlgorithm(null);
    }

    @Override public void onOpen(ServerHandshake handshake) {
        if (stopped || fingerprint.isEmpty()) { close(); return; }
        ui.post(() -> listener.opened(this));
    }

    @Override public void onMessage(String data) {
        if (stopped) return;
        if (data.length() > 2 * 1024 * 1024 || pending.incrementAndGet() > 64) {
            close(1009, "Too much TV data");
            return;
        }
        ui.post(() -> {
            pending.decrementAndGet();
            if (!stopped) listener.message(this, data);
        });
    }

    @Override public void onClose(int code, String reason, boolean remote) {
        if (!stopped) ui.post(() -> listener.closed(this));
    }

    @Override public void onError(Exception error) {
        // Exceptions can contain a Samsung credential in the URI. Never log the exception.
        if (!stopped) ui.post(() -> listener.closed(this));
    }

    void write(String data) {
        if (!isOpen() || stopped) return;
        try { send(data); }
        catch (RuntimeException lost) { ui.post(() -> listener.closed(this)); }
    }

    void stopChannel() {
        stopped = true;
        close();
        // close() cannot interrupt a pending upgrade or TLS handshake.
        if (getSocket() != null && !getSocket().isClosed()) {
            new Thread(() -> {
                try { getSocket().close(); }
                catch (java.io.IOException ignored) {}
            }, "TV-close").start();
        }
    }
}
