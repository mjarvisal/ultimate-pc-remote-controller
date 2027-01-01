package eu.pulzargames.remote;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Outbound messages for webOS SSAP and Samsung's remote control channel. */
final class TvWire {
    static JSONObject json(Object... pairs) {
        JSONObject out = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i+1]);
        } catch (JSONException invalid) {
            throw new IllegalArgumentException(invalid);
        }
        return out;
    }

    static String register(String credential) {
        JSONArray permissions = new JSONArray();
        for (String p : new String[]{"LAUNCH", "CONTROL_AUDIO", "CONTROL_INPUT_MEDIA_PLAYBACK",
                "CONTROL_INPUT_TV", "CONTROL_POWER", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD",
                "READ_INSTALLED_APPS", "READ_INPUT_DEVICE_LIST", "READ_CURRENT_CHANNEL",
                "READ_NETWORK_STATE", "READ_RUNNING_APPS"}) permissions.put(p);
        JSONObject manifest = json("manifestVersion", 1, "appVersion", "0.6.0",
                "localizedAppNames", json("", "Ultimate Remote"), "permissions", permissions);
        JSONObject payload = json("pairingType", "PROMPT", "forcePairing", false, "manifest", manifest,
                "client-key", credential.isEmpty() ? null : credential);
        return json("type", "register", "id", "register", "payload", payload).toString();
    }

    static String lg(String id, String path, JSONObject args, boolean subscription) {
        return json("id", id, "type", subscription ? "subscribe" : "request",
                "uri", "ssap://" + path, "payload", args).toString();
    }

    static String samsung(String command, String data, String type) {
        return json("method", "ms.remote.control", "params", json("Cmd", command,
                "DataOfCmd", data, "TypeOfRemote", type,
                "Option", "SendRemoteKey".equals(type) ? "false" : null)).toString();
    }

    static String emit(String event, JSONObject data) {
        return json("method", "ms.channel.emit", "params", json("event", event, "data", data,
                "to", event.equals("custom.remote.textReceived") ? "broadcast" : "host")).toString();
    }
}
