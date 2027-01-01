package eu.pulzargames.remote;

import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.setField;

/** Exercise the real session state transitions and outgoing frames with no network or device keys. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, shadows = TvSessionTest.VaultShadow.class)
public class TvSessionTest {
    @Implements(value = TvVault.class, isInAndroidSdk = false, callThroughByDefault = true)
    public static class VaultShadow {
        @Implementation protected static SecretKey key() {
            return new SecretKeySpec(new byte[32], "AES");
        }
    }

    private static class Capture extends TvSocket {
        final List<String> sent = new ArrayList<>();
        Capture(TvClient client) throws Exception {
            super(TvProtocol.endpoint("192.168.10.2", true, ""), "",
                    new Handler(Looper.getMainLooper()), client);
            fingerprint = "test-certificate";
        }
        @Override public void connect() { throw new AssertionError("Unexpected network attempt"); }
        @Override void write(String data) { sent.add(data); }
        String last() { return sent.get(sent.size()-1); }
        JSONObject lastJSON() throws Exception { return new JSONObject(last()); }
    }

    private TvClient tv;
    private Capture socket;

    @Before public void setup() throws Exception {
        tv = new TvClient(RuntimeEnvironment.getApplication(), () -> {});
        socket = new Capture(tv);
        setField(tv, "primary", socket);
        tv.busy = true;
    }

    private void start(boolean lg) {
        tv.selected = new TvClient.Device("192.168.10.2", lg, "Lounge", "");
        tv.saved.add(tv.selected);
        tv.opened(socket);
    }

    @After public void close() { tv.close(); }

    @Test public void lgPairingInputStateAndMouse() throws Exception {
        start(true);
        assertEquals("register", socket.lastJSON().getString("type"));
        assertFalse(socket.lastJSON().getJSONObject("payload").has("client-key"));
        tv.message(socket, "{\"type\":\"response\",\"payload\":{\"pairingType\":\"PIN\"}}");
        assertTrue(tv.pinRequested);
        tv.submitPIN("1234");
        assertEquals("ssap://pairing/setPin", socket.lastJSON().getString("uri"));
        assertFalse(tv.pinRequested);
        tv.message(socket, "{\"type\":\"registered\",\"payload\":{\"client-key\":\"lg-credential\"}}");
        assertTrue(tv.status, tv.connected);
        assertTrue(tv.paired(tv.selected));
        assertTrue(socket.sent.stream().anyMatch(frame -> frame.contains("getPointerInputSocket")));
        tv.message(socket, "{\"id\":\"apps\",\"payload\":{\"launchPoints\":[{\"id\":\"video\",\"title\":\"Player\"}]}}");
        assertEquals("Player", tv.apps.get("video"));
        tv.message(socket, "{\"id\":\"volume\",\"payload\":{\"volumeStatus\":{\"volume\":19,\"muteStatus\":false}}}");
        assertTrue(tv.status.contains("19"));
        tv.key("MUTE");
        assertTrue(socket.lastJSON().getJSONObject("payload").getBoolean("mute"));
        tv.message(socket, "{\"id\":\"channel\",\"payload\":{\"channelName\":\"News\"}}");
        tv.message(socket, "{\"id\":\"current\",\"payload\":{\"appId\":\"com.webos.app.livetv\"}}");
        assertTrue(tv.status.contains("News"));
        tv.text("Espoo ää");
        assertEquals("Espoo ää", socket.lastJSON().getJSONObject("payload").getString("text"));
        tv.input("HDMI_2");
        assertEquals("HDMI_2", socket.lastJSON().getJSONObject("payload").getString("inputId"));
        Capture input = new Capture(tv);
        setField(tv, "pointer", input);
        tv.opened(input);
        assertTrue(tv.pointerReady);
        tv.key("OK");
        assertEquals("type:button\nname:ENTER\n\n", input.last());
        tv.move(4, -2);
        assertEquals("type:move\ndx:4\ndy:-2\ndown:0\n\n", input.last());
        tv.click();
        assertEquals("type:click\n\n", input.last());
        tv.forget(tv.selected);
        assertFalse(tv.connected);
        assertNull(tv.selected);
        tv.message(socket, "{\"type\":\"registered\",\"payload\":{\"client-key\":\"stale\"}}");
        assertFalse(tv.connected);
    }

    @Test public void samsungPairingTouchTextAndApps() throws Exception {
        start(false);
        tv.message(socket, "{\"event\":\"ms.channel.connect\",\"data\":{\"token\":\"sample\"}}");
        assertTrue(tv.status, tv.connected);
        assertEquals("ed.installedApp.get", socket.lastJSON().getJSONObject("params").getString("event"));
        tv.key("BACK");
        assertEquals("KEY_RETURN", socket.lastJSON().getJSONObject("params").getString("DataOfCmd"));
        tv.input("HDMI2");
        assertEquals("KEY_HDMI2", socket.lastJSON().getJSONObject("params").getString("DataOfCmd"));
        tv.message(socket, "{\"event\":\"ms.remote.imeStart\"}");
        assertTrue(tv.textReady);
        tv.text("Åäö");
        assertEquals(TvProtocol.base64("Åäö"), socket.lastJSON().getJSONObject("params").getString("Cmd"));
        tv.message(socket, "{\"event\":\"ed.installedApp.get\",\"data\":{\"data\":[{\"appId\":\"42\",\"name\":\"Music\",\"app_type\":1}]}}");
        assertEquals("Music", tv.apps.get("42"));
        tv.launch("42");
        assertEquals("NATIVE_LAUNCH", socket.lastJSON().getJSONObject("params").getJSONObject("data").getString("action_type"));
        assertFalse(tv.pointerReady);
        tv.message(socket, "{\"event\":\"ms.remote.touchEnable\"}");
        tv.move(8, 4);
        assertEquals("ProcessMouseDevice", socket.lastJSON().getJSONObject("params").getString("TypeOfRemote"));
        tv.message(socket, "{\"event\":\"ms.remote.touchDisable\"}");
        assertFalse(tv.pointerReady);
        tv.disconnect();
        int count = socket.sent.size();
        tv.key("UP");
        assertEquals(count, socket.sent.size());
    }

    @Test public void denialAndStaleCallbacksDoNotAuthorizeTV() {
        start(false);
        tv.message(socket, "{\"event\":\"ms.channel.unauthorized\"}");
        assertFalse(tv.busy);
        assertFalse(tv.paired(tv.selected));
        tv.message(socket, "{\"event\":\"ms.channel.connect\",\"data\":{\"token\":\"stale\"}}");
        assertFalse(tv.connected);
        assertFalse(tv.paired(tv.selected));
    }

    @Test public void mismatchedCertificateDoesNotTriggerReconnect() {
        start(true);
        socket.identityChanged = true;
        tv.closed(socket);
        assertFalse(tv.busy);
        assertFalse(tv.connected);
        assertTrue(tv.status.contains("certificate changed"));
    }
}
