package eu.pulzargames.keyboard;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Text is committed as Unicode. OS shortcuts and game keys are balanced physical events. */
final class KeyDispatcher {
    interface Target {
        void text(String value);
        void key(String name, boolean down);
        boolean editorAction();
    }

    private final Target target;
    // A one-shot tap, a modifier finger still on the screen, and a physical
    // key sent to the editor are independent states.
    private final LinkedHashSet<String> armed = new LinkedHashSet<>();
    private final LinkedHashSet<String> fingers = new LinkedHashSet<>();
    private final LinkedHashSet<String> used = new LinkedHashSet<>();
    private final LinkedHashSet<String> disarm = new LinkedHashSet<>();
    private final LinkedHashSet<String> held = new LinkedHashSet<>();
    boolean remote;
    boolean caps;
    boolean localNum = true;

    KeyDispatcher(Target target) { this.target = target; }

    static boolean modifier(String key) {
        return key.startsWith("SHIFT_") || key.startsWith("ALT_")
                || key.startsWith("CTRL_") || key.startsWith("META_");
    }

    boolean active(String key) {
        return armed.contains(key) || fingers.contains(key) || held.contains(key)
                || (key.equals("CAPS_LOCK") && caps)
                || (key.equals("NUM_LOCK") && !remote && localNum);
    }

    boolean armed() { return !armed.isEmpty(); }
    boolean touching() { return !fingers.isEmpty(); }
    boolean shifted() { return active("SHIFT_LEFT") || active("SHIFT_RIGHT"); }

    private boolean shortcut(KeyboardLayout layout) {
        return active("CTRL_LEFT") || active("CTRL_RIGHT") || active("META_LEFT") || active("META_RIGHT")
                || active("ALT_LEFT") || (!layout.altGr && active("ALT_RIGHT"));
    }

    boolean altGr(KeyboardLayout layout) { return layout.altGr && active("ALT_RIGHT") && !shortcut(layout); }

    String label(String key, KeyboardLayout layout) {
        return KeyLayout.label(key, shifted(), caps, layout, altGr(layout));
    }

    void beginModifier(String key) {
        if (fingers.add(key) && armed.remove(key)) disarm.add(key);
    }

    void endModifier(String key, boolean cancelled, boolean longPress) {
        if (!fingers.remove(key)) return;
        boolean consumed = used.remove(key);
        boolean toggled = disarm.remove(key);
        if (cancelled || consumed) return;
        if (longPress) {
            // A standalone long press is recognized on lift so a held modifier can
            // still produce multiple Unicode characters without a physical key-down.
            down(key);
            up(key);
        } else if (!toggled) armed.add(key);
    }

    void press(String key, KeyboardLayout layout) {
        if (modifier(key)) {
            if (!armed.remove(key)) armed.add(key);
            return;
        }
        used.addAll(fingers);
        if (KeyLayout.literal(key)) {
            armed.clear();
            target.text(key);
            return;
        }
        try {
            if (key.equals("CAPS_LOCK")) {
                caps = !caps;
                if (!remote) return;
            }
            if (key.equals("NUM_LOCK") && !remote) {
                localNum = !localNum;
                return;
            }
            if (armed.isEmpty() && fingers.isEmpty() && !remote
                    && (key.equals("ENTER") || key.equals("NUMPAD_ENTER"))
                    && target.editorAction()) return;

            if (!shortcut(layout)) {
                boolean alt = altGr(layout);
                String text = KeyLayout.text(key, shifted(), caps, layout, alt);
                if (text == null && !alt && !remote && localNum && !shifted())
                    text = KeyLayout.padText(key, layout);
                if (text != null) {
                    target.text(text);
                    return;
                }
            }

            // Keep unmapped AltGr combinations and ordinary shortcuts available to applications.
            for (String m : armed) down(m);
            for (String m : fingers) down(m);
            down(key);
        } finally {
            armed.clear();
            releasePhysical();
        }
    }

    void modifierAlone(String key) {
        clear();
        down(key);
        up(key);
    }

    void rawDown(String key) {
        // A missing glyph has no physical key code. Commit that one character
        // without disturbing the other keys being held in Raw mode.
        if (KeyLayout.literal(key)) {
            target.text(key);
            return;
        }
        if (key.equals("CAPS_LOCK") && !held.contains(key)) caps = !caps;
        down(key);
    }

    void down(String key) {
        if (held.add(key)) target.key(key, true);
    }

    void up(String key) {
        if (held.remove(key)) target.key(key, false);
    }

    private void releasePhysical() {
        List<String> keys = new ArrayList<>(held);
        for (int i = keys.size() - 1; i >= 0; --i) up(keys.get(i));
    }

    void clear() {
        armed.clear();
        fingers.clear();
        used.clear();
        disarm.clear();
        releasePhysical();
    }

    void reset() {
        clear();
        caps = false;
        localNum = true;
        remote = false;
    }
}
