package eu.pulzargames.remote;

import java.net.URI;
import java.util.Arrays;

public final class TvProtocolChecks {
    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void reject(Runnable op) {
        try {
            op.run();
            throw new AssertionError("Unexpectedly accepted a non-local or invalid destination");
        } catch (IllegalArgumentException expected) { }
    }

    public static void main(String[] args) {
        String host = "192.168.53.110";
        for (String value : new String[]{host, "10.1.1.20", "172.16.0.4", "172.31.240.19", "169.254.1.1"}) {
            check(TvProtocol.local(value));
        }
        for (String value : new String[]{"127.0.0.1", "localhost", "1.1.1.1", "172.15.0.4",
                "172.32.0.9", "10.00.0.4", "10.0.0.256", "10.0.0.1.", "10.0.0.1:8002",
                "10.0.0.1@outside.invalid"}) {
            reject(() -> TvProtocol.endpoint(value, false, "sample"));
        }
        URI url = TvProtocol.endpoint(host, false, "sample&key=1");
        check(url.getHost().equals(host) && url.getScheme().equals("wss") && url.getPort() == 8002);
        check(url.getRawQuery().endsWith("&token=sample%26key%3D1"));
        check(TvProtocol.endpoint(host, true, "never-in-uri").toString().equals("wss://" + host + ":3001/"));
        String path = "/resources/abc?token=a%2Bb";
        check(TvProtocol.pointerEndpoint(host, "ws://" + host + ":3000" + path).toString()
                .equals("wss://" + host + ":3001" + path));
        for (String foreign : new String[]{"wss://10.1.1.1:3001/input", "wss://user@" + host + ":3001/input",
                "wss://" + host + ":9999/input", "wss://" + host + ":3001/input#bad",
                "http://" + host + ":3001/input"}) {
            reject(() -> TvProtocol.pointerEndpoint(host, foreign));
        }
        check(TvProtocol.identify("HTTP/1.1 200 OK\r\nST: urn:lge-com:service:webos-second-screen:1").startsWith("LG"));
        check(TvProtocol.identify("HTTP/1.1 200 OK\r\nST: urn:samsung.com:service:MainTVAgent2:1").startsWith("Samsung"));
        check(TvProtocol.identify("HTTP/1.1 200 OK\r\nSERVER: printer").isEmpty());
        byte[] packet = TvProtocol.magicPacket("aa:BB:00:11:22:ff");
        check(packet.length == 102);
        for (int i = 0; i < 6; i++) check(packet[i] == -1);
        for (int i = 6; i <= 96; i += 6) {
            check(Arrays.equals(Arrays.copyOfRange(packet, i, i+6),
                    new byte[]{(byte)0xaa, (byte)0xbb, 0, 0x11, 0x22, (byte)0xff}));
        }
        for (String mac : new String[]{"", "test", "000000000000", "FFFFFFFFFFFF", "01:23:45:67:89:00"}) {
            reject(() -> TvProtocol.magicPacket(mac));
        }
        check(TvProtocol.lgButton("SOURCE").equals("INPUT_HUB"));
        check(TvProtocol.lgCommand("VOLUP").equals("audio/volumeUp"));
        check(TvProtocol.samsungKey("OK").equals("KEY_ENTER"));
        check(TvProtocol.samsungKey("BACK").equals("KEY_RETURN"));
        check(TvProtocol.move(-2, 3).equals("type:move\ndx:-2\ndy:3\ndown:0\n\n"));
        System.out.println("TV endpoints, input commands, discovery and Wake-on-LAN passed");
    }
}
