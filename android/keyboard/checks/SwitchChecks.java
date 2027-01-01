package eu.pulzargames.keyboard;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

/** Exercise the production preference store with the SDK interfaces and in-memory values. */
public final class SwitchChecks {
    private static int checked;
    private static void expect(KeyboardLayout actual, KeyboardLayout expected) {
        if (actual != expected) throw new AssertionError(actual.id+" instead of "+expected.id);
        checked++;
    }

    private static SharedPreferences memory(Map<String,Object> data) {
        ClassLoader loader = SwitchChecks.class.getClassLoader();
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(loader,
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy,m,args) -> {
                    if (m.getName().equals("apply")) return null;
                    if (!m.getName().equals("putString") && !m.getName().equals("putBoolean"))
                        throw new UnsupportedOperationException(m.getName());
                    data.put((String)args[0],args[1]);
                    return proxy;
                });
        return (SharedPreferences) Proxy.newProxyInstance(loader, new Class<?>[]{SharedPreferences.class},
                (proxy,m,args) -> switch (m.getName()) {
                    case "getString", "getBoolean" -> data.getOrDefault(args[0],args[1]);
                    case "edit" -> editor;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    public static void main(String[] args) {
        Map<String,Object> data = new HashMap<>();
        SharedPreferences store = memory(data);
        KeyboardLayout us = KeyboardLayout.US, fi = KeyboardLayout.FI;
        KeyboardPreferences p = new KeyboardPreferences(store,false);
        expect(p.alternative(),fi);
        expect(p.current(),us);
        expect(new KeyboardPreferences(store,true).current(),fi);
        data.put("fi",false);
        expect(new KeyboardPreferences(store,true).current(),us);
        data.put("fi",true);
        expect(p.current(),fi);
        data.put("alternative","removed-layout");
        expect(p.current(),fi);
        data.put("alternative",us.id);
        expect(p.alternative(),fi);
        for (KeyboardLayout alt : KeyboardLayout.alternatives()) {
            p.activate(us);
            p.choose(alt);
            expect(p.current(),us);
            expect(p.alternative(),alt);
            p.activate(alt);
            KeyboardPreferences reopened = new KeyboardPreferences(store,true);
            expect(reopened.current(),alt);
            reopened.activate(us);
            expect(p.current(),us);
            expect(p.alternative(),alt);
            reopened.choose(us);
            expect(p.alternative(),alt);
            p.activate(fi);
            p.choose(alt);
            expect(p.current(),alt);
        }
        System.out.println("PASS "+checked+" layout switch, migration and persistence checks");
    }
}
