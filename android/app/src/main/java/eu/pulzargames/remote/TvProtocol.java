package eu.pulzargames.remote;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/** Pure protocol utilities. Never infer a control endpoint from an SSDP LOCATION URL. */
final class TvProtocol {
    private TvProtocol() {}

    static boolean local(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String p : parts) {
            if (!p.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(p) > 255) return false;
        }
        int a = Integer.parseInt(parts[0]), b = Integer.parseInt(parts[1]);
        return a == 10 || a == 172 && b >= 16 && b <= 31 || a == 192 && b == 168 ||
                a == 169 && b == 254;
    }

    static String mac(String value) {
        String plain = value.replace(":", "").replace("-", "").trim().toUpperCase(Locale.ROOT);
        if (!plain.matches("[0-9A-F]{12}") || plain.equals("000000000000") ||
                (Integer.parseInt(plain.substring(0, 2), 16) & 1) != 0) return "";
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < 12; i += 2) {
            if (i > 0) result.append(':');
            result.append(plain, i, i+2);
        }
        return result.toString();
    }

    static byte[] magicPacket(String mac) {
        String normalized = mac(mac);
        if (normalized.isEmpty()) throw new IllegalArgumentException("Invalid wake address");
        byte[] packet = new byte[102];
        Arrays.fill(packet, 0, 6, (byte) 255);
        String[] hex = normalized.split(":");
        for (int i = 6; i < packet.length; i++) packet[i] = (byte) Integer.parseInt(hex[i%6], 16);
        return packet;
    }

    static String identify(String response) {
        String s = response.toLowerCase(Locale.ROOT);
        if (!s.startsWith("http/1.1 200")) return "";
        if (s.contains("webos") || s.contains("lge-com:service:webos-second-screen")) return "LG webOS";
        if (s.contains("samsung") && (s.contains("main-tv") || s.contains("maintvagent")
                || s.contains("smarttv") || s.contains("mediarenderer") || s.contains("tizen"))) {
            return "Samsung Tizen";
        }
        return "";
    }

    static String base64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String escaped(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static URI endpoint(String host, boolean lg, String token) {
        if (!local(host)) throw new IllegalArgumentException("Local IP required");
        return URI.create("wss://" + host + (lg ? ":3001/" :
                ":8002/api/v2/channels/samsung.remote.control?name=" + escaped(base64("Ultimate Remote"))
                        + (token.isEmpty() ? "" : "&token=" + escaped(token))));
    }

    static URI pointerEndpoint(String host, String path) {
        if (path.length() > 4096) throw new IllegalArgumentException("Invalid path");
        URI uri = URI.create(path);
        if (!local(host) || !host.equals(uri.getHost()) || uri.getRawUserInfo() != null ||
                uri.getRawFragment() != null || uri.getRawPath() == null || uri.getRawPath().isEmpty() ||
                !("wss".equals(uri.getScheme()) || "ws".equals(uri.getScheme())) ||
                !(uri.getPort() == 3001 || uri.getPort() == 3000)) {
            throw new IllegalArgumentException("Unexpected pointer endpoint");
        }
        // Some TV firmware returns the legacy cleartext endpoint even on a WSS session.
        return URI.create("wss://" + host + ":3001" + uri.getRawPath() +
                (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()));
    }

    static String samsungKey(String key) {
        return "KEY_" + switch (key) {
            case "OK" -> "ENTER";
            case "BACK" -> "RETURN";
            case "SETTINGS" -> "MENU";
            case "REWIND" -> "REWIND";
            case "PREVIOUS" -> "REWIND";
            case "NEXT" -> "FF";
            case "DELETE" -> "BACKSPACE";
            default -> key;
        };
    }

    static String lgButton(String key) {
        return switch (key) {
            case "OK" -> "ENTER";
            case "SETTINGS" -> "MENU";
            case "SOURCE" -> "INPUT_HUB";
            case "VOLUP" -> "VOLUMEUP";
            case "VOLDOWN" -> "VOLUMEDOWN";
            case "CHUP" -> "CHANNELUP";
            case "CHDOWN" -> "CHANNELDOWN";
            case "FF" -> "FASTFORWARD";
            case "PREVIOUS" -> "REWIND";
            case "NEXT" -> "FASTFORWARD";
            default -> key;
        };
    }

    static String lgCommand(String key) {
        return switch (key) {
            case "VOLUP" -> "audio/volumeUp";
            case "VOLDOWN" -> "audio/volumeDown";
            case "CHUP" -> "tv/channelUp";
            case "CHDOWN" -> "tv/channelDown";
            case "POWER" -> "system/turnOff";
            case "PLAY" -> "media.controls/play";
            case "PAUSE" -> "media.controls/pause";
            case "STOP" -> "media.controls/stop";
            case "REWIND" -> "media.controls/rewind";
            case "FF" -> "media.controls/fastForward";
            case "ENTER" -> "com.webos.service.ime/sendEnterKey";
            default -> null;
        };
    }

    static String move(int dx, int dy) {
        return "type:move\ndx:" + dx + "\ndy:" + dy + "\ndown:0\n\n";
    }
}
