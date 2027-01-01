package eu.pulzargames.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static eu.pulzargames.remote.TvWire.json;

/** An activity-owned TV session. All state and callbacks are confined to the main
 * thread. No PC link, shared input queue or dependence on a Windows session. */
final class TvClient implements TvSocket.Listener {
    static final class Device {
        final String host, name, mac;
        final boolean lg;
        Device(String host, boolean lg, String name, String mac) {
            this.host = host.trim();
            this.lg = lg;
            this.name = name.trim().isEmpty() ? (lg ? "LG webOS" : "Samsung Tizen") : name.trim();
            this.mac = mac.trim();
        }
        String id() { return (lg ? "lg-" : "samsung-") + host; }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private final Set<String> nativeApps = new HashSet<>();
    private TvSocket primary, pointer;
    private String secret = "";
    private int generation, serial, scanSerial, retries;
    private Thread scanner;
    private long wakeDeadline;
    private boolean destroyed;
    private String current = "", channelName = "";
    private int volume = -1;
    private Boolean muted;
    private boolean standby, textStarted;
    final Map<String,String> apps = new LinkedHashMap<>(), inputs = new LinkedHashMap<>();
    final List<Device> saved = new ArrayList<>(), found = new ArrayList<>();
    String status = "Choose a TV";
    boolean connected, busy, scanning, pointerReady, textReady, pinRequested;
    Device selected;

    TvClient(Context context, Runnable changed) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences("tv-sessions", Context.MODE_PRIVATE);
        this.changed = changed;
        try {
            JSONArray devices = new JSONArray(prefs.getString("devices", "[]"));
            for (int i = 0; i < devices.length(); i++) {
                JSONObject o = devices.getJSONObject(i);
                Device d = new Device(o.getString("host"), o.getBoolean("lg"), o.optString("name"), o.optString("mac"));
                if (TvProtocol.local(d.host)) saved.add(d);
            }
        } catch (JSONException ignored) { saved.clear(); }
        if (!saved.isEmpty()) {
            selected = saved.get(0);
            status = "Disconnected";
        }
    }

    private void update(String message) {
        status = message;
        if (!destroyed) changed.run();
    }

    private void store() {
        JSONArray array = new JSONArray();
        for (Device d : saved) array.put(json("host", d.host, "lg", d.lg, "name", d.name, "mac", d.mac));
        prefs.edit().putString("devices", array.toString()).apply();
    }

    void discover() {
        if (scanning || destroyed) return;
        int scan = ++scanSerial;
        found.clear();
        scanning = true;
        changed.run();
        scanner = new Thread(() -> {
            try {
                TvLan.discover(context, (host, brand) -> ui.post(() -> {
                    if (scan != scanSerial || found.size() >= 64) return;
                    for (Device d : found) if (d.host.equals(host)) return;
                    found.add(new Device(host, brand.startsWith("LG"), brand, ""));
                    changed.run();
                }));
                ui.post(() -> {
                    if (scan != scanSerial) return;
                    scanning = false;
                    if (found.isEmpty() && !connected && !busy) update("No TVs found · try a manual IP");
                    else changed.run();
                });
            } catch (Exception ex) {
                ui.post(() -> {
                    if (scan != scanSerial) return;
                    scanning = false;
                    update("Discovery unavailable · try a manual IP");
                });
            }
        }, "TV-discovery");
        scanner.start();
    }

    boolean paired(Device d) { return d != null && prefs.contains("pin-" + d.id()); }

    void resumeLast() {
        if (selected != null && !busy && !connected && !destroyed &&
                prefs.contains("pin-" + selected.id())) connect(selected);
    }

    void connect(Device d) {
        if (destroyed || d == null) return;
        if (!TvProtocol.local(d.host)) { update("Enter a private IPv4 address"); return; }
        if (!d.mac.isEmpty() && TvProtocol.mac(d.mac).isEmpty()) { update("Invalid TV MAC address"); return; }
        shutdown();
        String mac = TvProtocol.mac(d.mac), label = d.name;
        for (Device old : saved) {
            if (old.id().equals(d.id()) && found.contains(d)) {
                if (mac.isEmpty()) mac = old.mac;
                label = old.name;
            }
        }
        selected = new Device(d.host, d.lg, label, mac);
        remember();
        open();
    }

    private void remember() {
        saved.removeIf(item -> item.id().equals(selected.id()));
        saved.add(0, selected);
        store();
    }

    private void open() {
        String id = selected.id();
        String pin = prefs.getString("pin-" + id, "");
        try {
            secret = pin.isEmpty() ? "" : TvVault.read(id + pin, prefs.getString("key-" + id, ""));
            TvSocket socket = new TvSocket(TvProtocol.endpoint(selected.host, selected.lg, secret), pin, ui, this);
            primary = socket;
            busy = true;
            socket.connect();
            ui.postDelayed(() -> {
                if (primary == socket && !socket.isOpen()) closed(socket);
            }, 8500);
            update(wakeDeadline > 0 ? "Waiting for TV to wake…" : "Connecting…");
        } catch (Exception unavailable) {
            fail("Cannot open saved TV · forget and pair again");
        }
    }

    void forget(Device d) {
        if (d == null) return;
        boolean active = selected != null && selected.id().equals(d.id());
        if (active) shutdown();
        saved.removeIf(item -> item.id().equals(d.id()));
        prefs.edit().remove("pin-" + d.id()).remove("key-" + d.id()).apply();
        store();
        if (active) {
            selected = saved.isEmpty() ? null : saved.get(0);
            update(selected == null ? "Choose a TV" : "Disconnected");
        } else changed.run();
    }

    void wake() {
        if (destroyed || selected == null) return;
        if (connected) { update("TV already connected"); return; }
        String mac = TvProtocol.mac(selected.mac);
        if (mac.isEmpty()) { update("Set the TV network MAC address first"); return; }
        shutdown();
        int attempt = generation;
        busy = true;
        update("Sending wake request…");
        new Thread(() -> {
            try {
                TvLan.wake(mac);
                ui.postDelayed(() -> {
                    if (attempt != generation) return;
                    wakeDeadline = SystemClock.elapsedRealtime() + 30000;
                    open();
                }, 2300);
            } catch (Exception e) {
                ui.post(() -> { if (attempt == generation) fail("Wake request failed"); });
            }
        }, "TV-wake").start();
    }

    private void dropChannels() {
        if (pointer != null) pointer.stopChannel();
        if (primary != null) primary.stopChannel();
        primary = pointer = null;
        secret = "";
        connected = busy = pointerReady = textReady = false;
        apps.clear();
        inputs.clear();
        nativeApps.clear();
        current = channelName = "";
        volume = -1;
        muted = null;
        textStarted = pinRequested = false;
    }

    private void shutdown() {
        generation++;
        retries = 0;
        standby = false;
        wakeDeadline = 0;
        dropChannels();
    }

    private void fail(String reason) { shutdown(); update(reason); }

    void disconnect() {
        scanSerial++;
        if (scanner != null) scanner.interrupt();
        scanning = false;
        fail("Disconnected");
    }

    void close() {
        destroyed = true;
        disconnect();
        ui.removeCallbacksAndMessages(null);
    }

    @Override public void opened(TvSocket channel) {
        if (channel == pointer) {
            pointerReady = true;
            refresh();
            return;
        }
        if (channel != primary) return;
        wakeDeadline = 0;
        update("Approve the connection on your TV");
        if (selected.lg) channel.write(TvWire.register(secret));
        ui.postDelayed(() -> {
            if (channel == primary && busy) fail("TV authorization timed out");
        }, 60000);
    }

    @Override public void closed(TvSocket channel) {
        if (channel == pointer) {
            pointer = null;
            pointerReady = false;
            channel.stopChannel();
            update("Pointer unavailable · reconnect TV");
        } else if (channel == primary) {
            if (channel.identityChanged) {
                fail("TV certificate changed · verify TV before forgetting");
            } else if (standby) {
                fail("TV in standby");
            } else if (wakeDeadline > SystemClock.elapsedRealtime() ||
                    (wakeDeadline == 0 && (connected || !channel.isOpen()) &&
                            prefs.contains("pin-" + selected.id()) && retries < 2)) {
                retries++;
                int attempt = generation;
                dropChannels();
                busy = true;
                update(wakeDeadline == 0 ? "Reconnecting…" : "Waiting for TV to wake…");
                ui.postDelayed(() -> { if (attempt == generation) open(); }, 2300);
            } else {
                fail(connected ? "TV disconnected" : "Cannot reach TV · check power and access");
            }
        }
    }

    private void paired(String key) {
        if (connected || primary == null) return;
        String id = selected.id(), pin = primary.fingerprint;
        if (key.isEmpty()) key = secret;
        if (pin.isEmpty() || key.length() > 4096 || (selected.lg && key.isEmpty())) {
            fail("Missing or invalid pairing response");
            return;
        }
        try {
            String cipher = TvVault.seal(id + pin, key);
            prefs.edit().putString("pin-" + id, pin).putString("key-" + id, cipher).apply();
        } catch (Exception unavailable) {
            fail("Cannot store TV key securely");
            return;
        }
        secret = "";
        retries = 0;
        pinRequested = false;
        connected = true;
        busy = false;
        if (selected.lg) {
            request("pointer", "com.webos.service.networkinput/getPointerInputSocket", false);
            request("apps", "com.webos.applicationManager/listLaunchPoints", false);
            inputs.put("TV", "Live TV");
            request("inputs", "tv/getExternalInputList", false);
            request("network", "com.webos.service.connectionmanager/getinfo", false);
            request("volume", "audio/getVolume", true);
            request("audio", "audio/getStatus", true);
            request("channel", "tv/getCurrentChannel", true);
            request("current", "com.webos.applicationManager/getForegroundAppInfo", true);
            request("ime", "com.webos.service.ime/registerRemoteKeyboard", true);
        } else {
            inputs.put("SOURCE", "Source menu");
            inputs.put("TV", "TV");
            inputs.put("HDMI", "HDMI");
            for (int i = 1; i <= 4; i++) inputs.put("HDMI"+i, "HDMI "+i);
            primary.write(TvWire.emit("ed.installedApp.get", null));
        }
        refresh();
    }

    private void refresh() {
        String title = apps.getOrDefault(current, current);
        if (current.equals("com.webos.app.livetv") && !channelName.isEmpty()) title = channelName;
        String sound = Boolean.TRUE.equals(muted) ? "Muted" : volume >= 0 ? "Vol " + volume : "";
        update("Connected" + (sound.isEmpty() ? "" : " · " + sound) +
                (title.isEmpty() ? "" : " · " + title.substring(0, Math.min(title.length(), 96))));
    }

    private void request(String id, String path, boolean subscribe) {
        primary.write(TvWire.lg(id, path, new JSONObject(), subscribe));
    }

    private void command(String path, JSONObject args) {
        primary.write(TvWire.lg("cmd-" + (++serial), path, args, false));
    }

    @Override public void message(TvSocket channel, String data) {
        if (channel != primary) return;
        try {
            JSONObject envelope = new JSONObject(data);
            if (selected.lg) webOS(envelope);
            else tizen(envelope);
        } catch (JSONException | IllegalArgumentException malformed) {
            update("Malformed response from TV");
        }
    }

    private void tizen(JSONObject envelope) {
        String event = envelope.optString("event");
        JSONObject data = envelope.optJSONObject("data");
        if ("ms.channel.unauthorized".equals(event) || "ms.channel.timeout".equalsIgnoreCase(event) ||
                (!connected && "ms.error".equals(event))) {
            fail("Access denied · check TV permissions and pair again");
        } else if ("ms.channel.connect".equals(event)) {
            paired(data == null ? "" : data.optString("token"));
        } else if (connected) {
            switch (event) {
                case "ms.remote.imeStart", "ms.remote.imeEnd" -> {
                    textReady = event.equals("ms.remote.imeStart");
                    textStarted = false;
                }
                case "ms.remote.touchEnable" -> pointerReady = true;
                case "ms.remote.touchDisable" -> pointerReady = false;
                case "ed.installedApp.get" -> {
                    if (data != null) catalog(data.optJSONArray("data"), true);
                }
                case "ms.error" -> { update("TV declined this command"); return; }
                default -> { return; }
            }
            refresh();
        }
    }

    void submitPIN(String digits) {
        if (!pinRequested || primary == null || !digits.matches("[0-9]{4,10}")) return;
        pinRequested = false;
        primary.write(TvWire.lg("pin", "pairing/setPin", json("pin", digits), false));
        update("Waiting for TV approval…");
    }

    private void webOS(JSONObject envelope) {
        String type = envelope.optString("type"), id = envelope.optString("id");
        JSONObject data = envelope.optJSONObject("payload");
        if ("error".equals(type) || data != null && !data.optBoolean("returnValue", true)) {
            if (!connected) fail("Pairing denied · check TV permissions");
            else if (id.startsWith("cmd-")) update("TV declined this command");
            else if (id.equals("pointer")) update("TV declined pointer control");
            return;
        }
        if (data == null) return;
        if ("registered".equals(type)) {
            paired(data.optString("client-key"));
            return;
        }
        if (!connected) {
            if ("PIN".equals(data.optString("pairingType"))) {
                pinRequested = true;
                update("Enter the PIN shown on the TV");
            }
            return;
        }
        switch (id) {
            case "pointer" -> {
                if (pointer != null) return;
                try {
                    TvSocket socket = new TvSocket(TvProtocol.pointerEndpoint(selected.host,
                            data.optString("socketPath")), primary.fingerprint, ui, this);
                    pointer = socket;
                    socket.connect();
                    ui.postDelayed(() -> { if (pointer == socket && !pointerReady) closed(socket); }, 8500);
                } catch (Exception ex) { update("Cannot open TV pointer channel"); }
                return;
            }
            case "apps" -> catalog(data.optJSONArray("launchPoints"), true);
            case "inputs" -> catalog(data.optJSONArray("devices"), false);
            case "current" -> current = data.optString("appId");
            case "network" -> learnMac(data);
            case "channel" -> channelName = data.optString("channelName", data.optString("channelNumber"));
            case "volume", "audio" -> {
                JSONObject values = data.optJSONObject("volumeStatus");
                if (values == null) values = data;
                volume = values.optInt("volume", volume);
                for (String field : new String[]{"muteStatus", "muted", "mute"}) {
                    if (values.has(field)) muted = values.optBoolean(field);
                }
            }
            case "ime" -> {
                JSONObject widget = data.optJSONObject("currentWidget");
                textReady = widget != null && widget.optBoolean("focus");
            }
            default -> { return; }
        }
        refresh();
    }

    private void learnMac(JSONObject data) {
        if (!selected.mac.isEmpty()) return;
        for (String id : new String[]{"wiredInfo", "wifiInfo"}) {
            JSONObject info = data.optJSONObject(id);
            if (info == null) continue;
            String mac = TvProtocol.mac(info.optString("macAddress"));
            if (!mac.isEmpty() && ("connected".equals(info.optString("state")) ||
                    selected.host.equals(info.optString("ipAddress")))) {
                selected = new Device(selected.host, true, selected.name, mac);
                remember();
                return;
            }
        }
    }

    private void catalog(JSONArray items, boolean application) {
        if (items == null) return;
        Map<String,String> destination = application ? apps : inputs;
        destination.clear();
        if (!application) destination.put("TV", "Live TV");
        for (int i = 0; i < Math.min(items.length(), 512); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null || !item.optBoolean("visible", true)) continue;
            String id = item.optString(selected.lg ? "id" : "appId");
            String name = item.optString(application ? selected.lg ? "title" : "name" : "label", id);
            if (id.isEmpty() || id.length() > 256 || name.length() > 256) continue;
            destination.put(id, name);
            if (!selected.lg && item.optInt("app_type", 2) != 2) nativeApps.add(id);
        }
    }

    private boolean ready() {
        if (connected) return true;
        if (!busy) update("Connect a TV first");
        return false;
    }

    void key(String name) {
        if (!ready() || !name.matches("[A-Z0-9_]{1,32}")) return;
        standby = name.equals("POWER");
        if (!selected.lg) {
            primary.write(TvWire.samsung("Click", TvProtocol.samsungKey(name), "SendRemoteKey"));
        } else if (name.equals("MUTE") && muted != null) {
            command("audio/setMute", json("mute", !muted));
        } else if (name.equals("DELETE")) {
            command("com.webos.service.ime/deleteCharacters", json("count", 1));
        } else {
            String uri = TvProtocol.lgCommand(name);
            if (uri != null) command(uri, new JSONObject());
            else if (pointerReady) pointer.write("type:button\nname:" + TvProtocol.lgButton(name) + "\n\n");
            else update("TV input channel unavailable");
        }
    }

    void move(int dx, int dy) {
        if (!connected || !pointerReady || (dx == 0 && dy == 0)) return;
        if (selected.lg) {
            if (!pointer.hasBufferedData()) pointer.write(TvProtocol.move(dx, dy));
        } else if (!primary.hasBufferedData()) {
            JSONObject pos = json("x", dx, "y", dy, "Time", "0");
            primary.write(json("method", "ms.remote.control", "params", json("Cmd", "Move",
                    "TypeOfRemote", "ProcessMouseDevice", "Position", pos)).toString());
        }
    }
    void click() {
        if (pointerReady && selected.lg) pointer.write("type:click\n\n");
        else key("OK");
    }
    void scroll(int dy) {
        if (!pointerReady || dy == 0) return;
        if (selected.lg) pointer.write("type:scroll\ndx:0\ndy:" + dy + "\n\n");
        else key(dy > 0 ? "DOWN" : "UP");
    }

    void text(String text) {
        if (!ready() || text.isEmpty()) return;
        if (text.length() > 4096) { update("Text too long · 4096 maximum"); return; }
        if (selected.lg) command("com.webos.service.ime/insertText", json("text", text, "replace", false));
        else {
            if (!textStarted) primary.write(TvWire.emit("custom.remote.textReceived", null));
            textStarted = true;
            primary.write(TvWire.samsung(TvProtocol.base64(text), "base64", "SendInputString"));
        }
    }

    void launch(String id) {
        if (!ready() || id.isEmpty() || id.length() > 256) return;
        if (selected.lg) command("system.launcher/launch", json("id", id));
        else primary.write(TvWire.emit("ed.apps.launch", json("appId", id, "metaTag", "",
                "action_type", nativeApps.contains(id) ? "NATIVE_LAUNCH" : "DEEP_LINK")));
    }

    void input(String id) {
        if (!ready() || id.isEmpty() || id.length() > 256) return;
        if (selected.lg) {
            if ("TV".equals(id)) launch("com.webos.app.livetv");
            else command("tv/switchInput", json("inputId", id));
        } else if (inputs.containsKey(id)) key(id);
        else update("Unknown TV input");
    }
}
