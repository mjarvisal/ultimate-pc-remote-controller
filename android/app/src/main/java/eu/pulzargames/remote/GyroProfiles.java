package eu.pulzargames.remote;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static eu.pulzargames.remote.GyroProfile.*;
import static eu.pulzargames.remote.GyroProfile.Axis.*;
import static eu.pulzargames.remote.GyroProfile.Signal.*;
import static eu.pulzargames.remote.GyroProfile.Target.*;
import static eu.pulzargames.remote.GyroProfile.Polarity.*;
import static eu.pulzargames.remote.GyroProfile.Mix.*;

/** Presets live in code. Store only the user's copies and the selected ID. */
final class GyroProfiles {
    private static final String KEY = "gyroProfiles.v1";
    final List<GyroProfile> profiles = new ArrayList<>();
    String selected = "off";

    private GyroProfiles() {
        preset("off", "Off", Activation.ALWAYS);
        Route wheel = new Route(ROLL,ANGLE,LX,BOTH,ADD,100,4);
        preset("wheel", "Steering wheel", Activation.ALWAYS, wheel);
        preset("pedals", "Steering wheel + pedals", Activation.ALWAYS, wheel,
                new Route(PITCH,ANGLE,RT,NEGATIVE,ADD,180,8),
                new Route(PITCH,ANGLE,LT,POSITIVE,ADD,180,8));
        preset("stick", "Right stick aim", Activation.ALWAYS,
                new Route(YAW,RATE,RX,BOTH,ADD,145,1),
                new Route(PITCH,RATE,RY,BOTH,ADD,125,1));
        preset("scope", "Precision aim on LT", Activation.LT,
                new Route(YAW,RATE,RX,BOTH,ADD,85,1),
                new Route(PITCH,RATE,RY,BOTH,ADD,75,1));
        preset("mouse", "Gyro mouse", Activation.ALWAYS,
                new Route(YAW,RATE,MOUSE_X,BOTH,ADD,100,1),
                new Route(PITCH,RATE,MOUSE_Y,BOTH,ADD,100,1));
        preset("hold", "Gyro mouse on hold", Activation.HOLD,
                new Route(YAW,RATE,MOUSE_X,BOTH,ADD,100,1),
                new Route(PITCH,RATE,MOUSE_Y,BOTH,ADD,100,1));
        preset("flight", "Flight yoke", Activation.ALWAYS,
                new Route(ROLL,ANGLE,LX,BOTH,ADD,100,4),
                new Route(PITCH,ANGLE,LY,BOTH,SUBTRACT,125,4),
                new Route(YAW,ANGLE,RX,BOTH,ADD,75,5));
        preset("lean", "Lean to strafe", Activation.ALWAYS,
                new Route(ROLL,ANGLE,LX,BOTH,ADD,170,7));
    }

    private void preset(String id,String name,Activation when,Route... routes) {
        profiles.add(new GyroProfile(id,name,when,Arrays.asList(routes),true));
    }

    GyroProfile active() {
        for (GyroProfile p : profiles) if (p.id.equals(selected)) return p;
        return profiles.get(0);
    }

    static GyroProfiles load(SharedPreferences prefs) {
        GyroProfiles result = new GyroProfiles();
        HashSet<String> ids = new HashSet<>();
        try {
            String encoded = prefs.getString(KEY, "");
            if (encoded == null || encoded.isEmpty() || encoded.length() > 131072) return result;
            JSONObject data = new JSONObject(encoded);
            JSONArray users = data.getJSONArray("custom");
            for (int i=0; i<Math.min(users.length(),MAX_CUSTOM); i++) {
                try {
                    JSONObject obj = users.getJSONObject(i);
                    String id = UUID.fromString(obj.getString("id")).toString();
                    JSONArray routes = obj.getJSONArray("routes");
                    if (routes.length()==0 || routes.length()>MAX_ROUTES) continue;
                    List<Route> list = new ArrayList<>();
                    for (int j=0;j<routes.length();j++) {
                        JSONObject r = routes.getJSONObject(j);
                        list.add(new Route(Axis.valueOf(r.getString("axis")),Signal.valueOf(r.getString("signal")),
                                Target.valueOf(r.getString("target")),Polarity.valueOf(r.getString("polarity")),
                                Mix.valueOf(r.getString("mix")),r.getInt("sensitivity"),r.getInt("deadzone")));
                    }
                    GyroProfile profile = new GyroProfile(id,obj.getString("name"),
                            Activation.valueOf(obj.getString("when")),list,false);
                    if (ids.add(id)) result.profiles.add(profile);
                } catch (IllegalArgumentException | JSONException ignored) {
                    // A broken profile must not prevent use of the other profiles.
                }
            }
            result.selected = data.optString("selected","off");
            result.selected = result.active().id;
        } catch (ClassCastException | JSONException ignored) { result.selected = "off"; }
        return result;
    }

    void save(SharedPreferences prefs) {
        try {
            JSONArray users = new JSONArray();
            for (GyroProfile p : profiles) if (!p.preset && users.length()<MAX_CUSTOM) {
                JSONArray routes = new JSONArray();
                for (Route r : p.routes) {
                    routes.put(new JSONObject().put("axis",r.axis.name()).put("signal",r.signal.name())
                            .put("target",r.target.name()).put("polarity",r.polarity.name()).put("mix",r.mix.name())
                            .put("sensitivity",r.sensitivity).put("deadzone",r.deadzone));
                }
                users.put(new JSONObject().put("id",p.id).put("name",p.name)
                        .put("when",p.activation.name()).put("routes",routes));
            }
            String data = new JSONObject().put("custom",users).put("selected",active().id).toString();
            prefs.edit().putString(KEY,data).apply();
        } catch (JSONException ex) { throw new IllegalStateException(ex); }
    }
}
