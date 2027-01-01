package eu.pulzargames.remote;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;

/** Only solicit local SSDP announcements. Never follow URLs supplied by a responder. */
final class TvLan {
    private static final String[] TARGETS = {
            "urn:lge-com:service:webos-second-screen:1",
            "urn:samsung.com:service:MainTVAgent2:1",
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "ssdp:all"
    };

    static void discover(Context context, BiConsumer<String,String> found) throws IOException {
        WifiManager wifi = context.getSystemService(WifiManager.class);
        WifiManager.MulticastLock lock = wifi == null ? null : wifi.createMulticastLock("tv-discovery");
        try (DatagramSocket socket = new DatagramSocket()) {
            if (lock != null) lock.acquire();
            socket.setSoTimeout(350);
            InetAddress group = InetAddress.getByName("239.255.255.250");
            for (String target : TARGETS) {
                byte[] query = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: " + target + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII);
                socket.send(new DatagramPacket(query, query.length, group, 1900));
            }
            long stop = SystemClock.elapsedRealtime() + 3300;
            byte[] buffer = new byte[8192];
            int processed = 0;
            while (!Thread.currentThread().isInterrupted() && SystemClock.elapsedRealtime() < stop &&
                    processed < 512) {
                DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
                try { socket.receive(reply); }
                catch (SocketTimeoutException timeout) { continue; }
                processed++;
                String host = reply.getAddress().getHostAddress();
                if (!TvProtocol.local(host)) continue;
                String brand = TvProtocol.identify(new String(buffer, 0, reply.getLength(),
                        StandardCharsets.ISO_8859_1));
                if (!brand.isEmpty()) found.accept(host, brand);
            }
        } finally {
            if (lock != null && lock.isHeld()) lock.release();
        }
    }

    static void wake(String mac) throws IOException {
        byte[] data = TvProtocol.magicPacket(mac);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            InetAddress lan = InetAddress.getByName("255.255.255.255");
            for (int port : new int[]{9, 7}) {
                socket.send(new DatagramPacket(data, data.length, lan, port));
            }
        }
    }
}
