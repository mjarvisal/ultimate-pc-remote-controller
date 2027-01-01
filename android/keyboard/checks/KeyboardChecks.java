package eu.pulzargames.keyboard;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static eu.pulzargames.keyboard.KeyLayout.Mode;
import static eu.pulzargames.keyboard.KeyboardLayout.FI;
import static eu.pulzargames.keyboard.KeyboardLayout.US;

/** Executable JVM checks with no dependency on Android or a testing framework. */
public final class KeyboardChecks implements KeyDispatcher.Target {
    private static final boolean[] BOOL = {false, true};
    private final List<String> events = new ArrayList<>();
    private boolean handleAction;
    private static int checked;

    private static void require(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
        ++checked;
    }

    private static Set<String> layer(Mode mode, boolean symbols, boolean pad, KeyboardLayout layout) {
        Set<String> keys = new HashSet<>();
        String context = layout.id + " " + mode + (pad ? " pad " : symbols ? " symbols " : " ");
        List<String[]> rows = KeyLayout.rows(mode, symbols, pad, layout);
        for (String[] row : rows) {
            boolean gap = false;
            for (String name : row) {
                if (name.equals(KeyLayout.GAP)) {
                    gap = true;
                    continue;
                }
                require(keys.add(name), context + "repeated key " + name);
                require(!KeyLayout.label(name, false, false, layout).isBlank(), context + "missing label " + name);
            }
            require(gap == (mode == Mode.SPLIT && !pad), context + "split row layout");
        }
        require(keys.containsAll(Arrays.asList(KeyLayout.NAV)), context + "missing navigation keys");
        require(keys.containsAll(List.of("CTRL_LEFT", "META_LEFT", "ALT_LEFT", "SHIFT_LEFT")),
                context + "missing modifier");
        require(!layout.altGr || keys.contains("ALT_RIGHT"), context + "missing AltGr");
        if (!pad) {
            int digitRow = symbols || mode != Mode.PC ? 0 : 2;
            List<String> numbers = new ArrayList<>();
            for (String key : rows.get(digitRow)) if (key.matches("[0-9]")) numbers.add(key);
            require(String.join("",numbers).equals("1234567890"), context + "number row order");
            if (!symbols) require(Arrays.asList(rows.get(digitRow+1)).contains("Q"),
                    context + "digits not directly above letter keys");
            if (mode == Mode.SPLIT) require(rows.get(digitRow)[5].equals(KeyLayout.GAP),
                    context + "expected 5 + 5 digit split");
            for (String key : numbers) {
                boolean direct = key.equals(layout.text(key,false,false,false));
                require(direct != KeyLayout.digitHint(key,layout),context + "digit alternative " + key);
            }
        }
        for (String mark : List.of("!", "?")) {
            boolean nativeKey = false;
            for (String position : keys) {
                if (!KeyboardLayout.printable(position)) continue;
                for (boolean shift : BOOL) {
                    for (boolean gr : BOOL) {
                        if (gr && (!keys.contains("ALT_RIGHT") || !layout.altGr)) continue;
                        if (mark.equals(layout.text(position,shift,false,gr))) nativeKey = true;
                    }
                }
            }
            require(keys.contains(mark) != nativeKey, context + "missing or redundant " + mark);
        }
        // Literal text buttons have no Android key code. Count physical keys separately.
        keys.removeIf(KeyLayout::literal);
        return keys;
    }

    private static List<KeyboardLayout> profiles() {
        List<KeyboardLayout> layouts = new ArrayList<>(KeyboardLayout.alternatives());
        layouts.add(US);
        Set<String> ids = new HashSet<>();
        Set<String> badges = new HashSet<>();
        for (KeyboardLayout layout : layouts) {
            String id = layout.id;
            require(!id.isBlank() && ids.add(id), "Missing or duplicate layout ID " + id);
            require(!layout.name.isBlank() && !layout.badge.isBlank(), id + " missing name or badge");
            require(badges.add(layout.badge), id + " duplicate badge " + layout.badge);
            require(!Locale.forLanguageTag(layout.tag).getLanguage().isEmpty(), id + " invalid locale tag");
            require(KeyboardLayout.byId(id).id.equals(id), id + " failed settings lookup");
            require(layout.abnt == id.equals("pt-var"), id + " wrong ABNT key flag");
        }
        require(ids.containsAll(List.of(FI.id, "de", "fr", "sq", "ru", "ar", "hi", "ja", "ko",
                "pl-extended", "pt-var", "fa-extended")), "Missing keyboard profiles");
        require(!US.iso && !US.altGr && FI.iso && FI.altGr, "Wrong US or Finnish keyboard flags");
        return layouts;
    }

    private static void coverage(boolean sdk) throws Exception {
        Set<String> pc = layer(Mode.PC, false, false, US);
        require(pc.size() == 87, "Expected 87 primary keys");
        Set<String> pad = layer(Mode.PC, false, true, US);
        pad.removeAll(pc);
        require(pad.size() == 17, "Expected 17 additional numpad keys");
        Set<String> sidePad = new HashSet<>();
        for (int i = 0; i < 8; ++i) {
            String[] extra = KeyLayout.sidePad(i);
            if (extra != null) {
                for (String name : extra) require(sidePad.add(name), "Repeated numpad key");
            }
        }
        require(sidePad.equals(pad), "Wide keypad differs from narrow keypad");
        pc.addAll(pad);
        require(pc.size() == 104, "Expected 104 distinct PC key IDs");
        for (int i = 1; i <= 12; ++i) require(pc.contains("F" + i), "Missing F" + i);

        Set<String> printable = new HashSet<>();
        for (String key : pc) if (KeyLayout.text(key, false, false, US) != null) printable.add(key);
        require(printable.size() == 48, "Expected 48 US character positions including Space");
        List<KeyboardLayout> profiles = profiles();
        for (KeyboardLayout layout : profiles) {
            Set<String> positions = new HashSet<>(printable);
            if (layout.iso) positions.add(KeyLayout.ISO); // Extra physical position beside left Shift.
            if (layout.abnt) positions.add(KeyLayout.ABNT);
            Set<String> allowed = new HashSet<>(pc);
            allowed.addAll(positions);
            for (Mode mode : Mode.values()) {
                Set<String> missing = new HashSet<>(positions);
                for (boolean symbols : BOOL) {
                    for (boolean numpad : BOOL) {
                        Set<String> keys = layer(mode, symbols, numpad, layout);
                        require(allowed.containsAll(keys), layout.id + " invalid key");
                        if (numpad) {
                            require(keys.containsAll(pad), layout.id + " incomplete keypad");
                            continue;
                        }
                        missing.removeAll(keys);
                        require(keys.contains("SHIFT_LEFT"), layout.id + " missing Shift");
                        if (layout.altGr) require(keys.contains("ALT_RIGHT"), layout.id + " missing AltGr");
                        if (!symbols) {
                            require(keys.containsAll(List.of("E", "M")), "Missing AltGr letter positions");
                            if (layout.id.equals(FI.id)) require(keys.containsAll(List.of("LEFT_BRACKET", "SEMICOLON", "APOSTROPHE")),
                                    "Missing Finnish letters");
                        }
                        if ((symbols || mode == Mode.PC) && (layout.id.equals(FI.id) || layout.id.equals(US.id))) {
                            require(keys.containsAll(List.of("2", "3", "4", "5", "7", "8", "9", "0",
                                    "MINUS", "RIGHT_BRACKET")), "Missing symbol positions");
                            require(keys.contains(KeyLayout.ISO) == layout.iso, "Wrong ISO key visibility");
                        }
                        if (mode == Mode.PC && !symbols) {
                            keys.addAll(pad);
                            require(keys.equals(allowed), layout.id + " incomplete PC keyboard");
                        }
                    }
                }
                require(missing.isEmpty(), layout.id + " " + mode + " missing positions " + missing);
            }
            new KeyboardChecks().characterLayers(layout, positions);
        }
        if (sdk) {
            Class<?> event = Class.forName("android.view.KeyEvent", false, KeyboardChecks.class.getClassLoader());
            for (String name : pc) require(event.getField("KEYCODE_" + name).getType() == int.class,
                    "Unknown Android key " + name);
        }
        Set<String> ascii = new HashSet<>();
        for (String name : pc) {
            for (boolean shift : BOOL) {
                String s = KeyLayout.text(name, shift, false, US);
                if (s != null) ascii.add(s);
            }
        }
        for (char c = 32; c <= 126; c++) require(ascii.contains(String.valueOf(c)), "Missing " + c);
        System.out.println(profiles.size() + " keyboard profiles, 104 US / 105 Finnish keys, navigation on all layers and 95 printable ASCII characters"
                + (sdk ? ", checked against Android SDK" : ""));
    }

    @Override public void text(String value) { events.add(value); }
    @Override public void key(String name, boolean down) { events.add((down ? "+" : "-") + name); }
    @Override public boolean editorAction() {
        if (handleAction) events.add("action");
        return handleAction;
    }

    private void expect(String... expected) {
        require(events.equals(Arrays.asList(expected)), "Got " + events + " expected " + Arrays.toString(expected));
        events.clear();
    }

    private static void label(KeyDispatcher k, String key, KeyboardLayout layout, String expected) {
        String actual = k.label(key, layout);
        require(expected.equals(actual), layout.id + " " + key + " shows " + actual + " expected " + expected);
    }

    /** Exercise every printable layer through the same one-shot modifiers as the editor. */
    private void characterLayers(KeyboardLayout layout, Set<String> positions) {
        KeyDispatcher k = new KeyDispatcher(this);
        k.remote = true;
        label(k, "ALT_RIGHT", layout, layout.altGr ? "AltGr" : "Alt");
        for (boolean alt : BOOL) {
            if (alt && !layout.altGr) continue;
            for (boolean shift : BOOL) {
                for (String key : positions) {
                    String text = KeyLayout.text(key, shift, false, layout, alt);
                    if (text == null) continue;
                    if (alt) k.press("ALT_RIGHT", layout);
                    if (shift) k.press("SHIFT_LEFT", layout);
                    String face = k.label(key, layout);
                    String context = layout.id + " " + (alt ? "AltGr+" : "") + (shift ? "Shift+" : "") + key;
                    require(!text.isEmpty() && !face.isBlank(), context + " empty character or label");
                    // Whitespace and format controls need a visible name. Combining marks may
                    // use a dotted circle to show their shape, but it must never be typed.
                    int first = text.codePointAt(0);
                    if (Character.isSpaceChar(first) || Character.getType(first) == Character.FORMAT)
                        require(!face.equals(text), context + " has an invisible label");
                    else
                        require(face.equals(text) || face.equals("◌" + text), context + " mislabeled as " + face);
                    k.press(key, layout);
                    require(events.equals(List.of(text)), context + " sent " + events + " expected " + text);
                    events.clear();
                    require(!k.armed(), context + " did not consume modifiers");
                }
            }
        }
    }

    /** Each supplied character must appear before the tap and be the only committed text. */
    private void glyphs(KeyDispatcher k, KeyboardLayout layout, String modifier, String positions, String expected) {
        String[] names = positions.split(" ");
        require(names.length == expected.length(), "Test mapping length mismatch");
        for (int i = 0; i < names.length; ++i) {
            String key = names[i];
            String glyph = expected.substring(i, i + 1);
            String before = k.label(key, layout);
            if (modifier != null) k.press(modifier, layout);
            label(k, key, layout, glyph);
            k.press(key, layout);
            expect(glyph);
            require(!k.armed(), "One-shot modifier still active after " + key);
            label(k, key, layout, before);
        }
    }

    private void layouts() {
        String digits = "1 2 3 4 5 6 7 8 9 0";
        String punctuation = "GRAVE MINUS EQUALS LEFT_BRACKET RIGHT_BRACKET BACKSLASH SEMICOLON APOSTROPHE COMMA PERIOD SLASH";
        String finnish = punctuation + " " + KeyLayout.ISO;
        KeyDispatcher k = new KeyDispatcher(this);
        label(k, "ALT_RIGHT", US, "Alt");
        label(k, "ALT_RIGHT", FI, "AltGr");
        label(k, "ALT_LEFT", FI, "Alt");
        glyphs(k, US, null, "NUMPAD_DOT", ".");
        glyphs(k, FI, null, "NUMPAD_DOT", ",");
        for (boolean remote : BOOL) {
            k.remote = remote;
            glyphs(k, US, "SHIFT_LEFT", digits, "!@#$%^&*()");
            glyphs(k, FI, "SHIFT_RIGHT", digits, "!\"#¤%&/()=");
            glyphs(k, US, null, punctuation, "`-=[]\\;',./");
            glyphs(k, US, "SHIFT_RIGHT", punctuation, "~_+{}|:\"<>?");
            glyphs(k, FI, null, finnish, "§+´å¨'öä,.-<");
            glyphs(k, FI, "SHIFT_LEFT", finnish, "½?`Å^*ÖÄ;:_>");
            glyphs(k, FI, "ALT_RIGHT", "2 3 4 5 7 8 9 0 E M MINUS RIGHT_BRACKET " + KeyLayout.ISO,
                    "@£$€{[]}€µ\\~|");
        }
        System.out.println("US and Finnish labels match text in both local and remote editors");
    }

    /** Independent known positions catch swapped rows, missing layers and wrong language bindings. */
    private void languages() {
        KeyDispatcher k = new KeyDispatcher(this);
        k.remote = true;
        KeyboardLayout de = KeyboardLayout.byId("de");
        glyphs(k, de, null, "Y Z LEFT_BRACKET SEMICOLON", "zyüö");
        glyphs(k, de, "ALT_RIGHT", "Q E", "@€");
        require(KeyLayout.physical("Y", de).equals("Z"), "German QWERTZ physical key");
        KeyboardLayout fr = KeyboardLayout.byId("fr");
        glyphs(k, fr, null, "Q W A Z 1 2", "azqw&é");
        glyphs(k, fr, "SHIFT_LEFT", "1 2 3", "123");
        glyphs(k, fr, "ALT_RIGHT", "0 E", "@€");
        require(KeyLayout.physical("Q", fr).equals("A"), "French AZERTY physical key");
        KeyboardLayout sq = KeyboardLayout.byId("sq");
        glyphs(k, sq, null, "Y Z LEFT_BRACKET SEMICOLON", "zyçë");
        glyphs(k, sq, "ALT_RIGHT", "LEFT_BRACKET SEMICOLON", "÷$");
        glyphs(k, KeyboardLayout.byId("pt-var"), "SHIFT_LEFT", "SEMICOLON " + KeyLayout.ABNT, "Ç?");
        glyphs(k, KeyboardLayout.byId("ru"), "SHIFT_LEFT", "Q Z 3", "ЙЯ№");
        glyphs(k, KeyboardLayout.byId("ja"), null, "Q W E", "たてい");
        glyphs(k, KeyboardLayout.byId("ja"), "SHIFT_LEFT", "E Z", "ぃっ");
        glyphs(k, KeyboardLayout.byId("ja"), "ALT_RIGHT", "Q W E", "タテイ");
        glyphs(k, KeyboardLayout.byId("ko"), null, "Q W E", "ㅂㅈㄷ");
        glyphs(k, KeyboardLayout.byId("ko"), "SHIFT_LEFT", "Q W E", "ㅃㅉㄸ");

        KeyboardLayout pl = KeyboardLayout.byId("pl-extended");
        glyphs(k, pl, "ALT_RIGHT", "A E L Z X", "ąęłżź");
        k.beginModifier("ALT_RIGHT");
        glyphs(k, pl, "SHIFT_LEFT", "A E L Z X", "ĄĘŁŻŹ");
        k.endModifier("ALT_RIGHT", false, false);
        label(k, "A", pl, "a");

        KeyboardLayout ar = KeyboardLayout.byId("ar");
        glyphs(k, ar, null, "Q A", "ضش");
        label(k, "B", ar, "لا");
        k.press("B", ar);
        k.press("SHIFT_LEFT", ar);
        label(k, "Q", ar, "◌\u064e");
        k.press("Q", ar);
        expect("لا", "\u064e");
        KeyboardLayout hi = KeyboardLayout.byId("hi");
        glyphs(k, hi, null, "K", "क");
        glyphs(k, hi, "SHIFT_LEFT", "K", "ख");
        glyphs(k, hi, "ALT_RIGHT", "1 2", "१२");
        label(k, "E", hi, "◌\u093e");
        k.press("E", hi);
        k.press("SHIFT_LEFT", hi);
        label(k, "7", hi, "क्ष");
        k.press("7", hi);
        expect("\u093e", "क्ष");
        KeyboardLayout fa = KeyboardLayout.byId("fa-extended");
        k.press("SHIFT_LEFT", fa);
        label(k, "B", fa, "ZWNJ");
        k.press("B", fa);
        expect("\u200c");
        System.out.println("Localized positions, Shift+AltGr, multi-character text and combining marks passed");
    }

    private void modifiers() {
        KeyDispatcher k = new KeyDispatcher(this);
        k.beginModifier("ALT_RIGHT");
        label(k, "E", FI, "€");
        k.endModifier("ALT_RIGHT", false, false);
        require(k.armed() && !k.touching(), "Tap must arm AltGr");
        label(k, "E", FI, "€");
        k.beginModifier("ALT_RIGHT");
        k.endModifier("ALT_RIGHT", false, false);
        label(k, "E", FI, "e");
        require(!k.armed(), "Second tap must disarm AltGr");

        k.beginModifier("SHIFT_RIGHT");
        label(k, "2", FI, "\"");
        k.endModifier("SHIFT_RIGHT", true, true);
        label(k, "2", FI, "2");
        k.beginModifier("META_LEFT");
        k.endModifier("META_LEFT", false, true);
        expect("+META_LEFT", "-META_LEFT");

        k.press("CAPS_LOCK", FI);
        label(k, "APOSTROPHE", FI, "Ä");
        k.beginModifier("SHIFT_LEFT");
        label(k, "APOSTROPHE", FI, "ä");
        k.press("APOSTROPHE", FI);
        label(k, "4", FI, "¤");
        k.press("4", FI);
        k.endModifier("SHIFT_LEFT", false, true);
        label(k, "APOSTROPHE", FI, "Ä");
        k.beginModifier("ALT_RIGHT");
        label(k, "M", FI, "µ");
        k.press("M", FI);
        label(k, "E", FI, "€");
        k.press("E", FI);
        k.endModifier("ALT_RIGHT", false, true);
        label(k, "E", FI, "E");
        expect("ä", "¤", "µ", "€");

        k.press("SHIFT_LEFT", FI);
        k.beginModifier("ALT_RIGHT");
        k.reset();
        k.endModifier("ALT_RIGHT", false, false);
        require(!k.touching() && !k.armed() && !k.caps, "Modifier state leaked across reset");
        label(k, "E", FI, "e");
        expect();
        System.out.println("Modifier taps, holds, cancellation, Caps Lock and reset passed");
    }

    private void shortcutsAndRaw() {
        KeyDispatcher k = new KeyDispatcher(this);
        k.remote = true;
        k.press("SHIFT_LEFT", FI);
        k.press("?", FI);
        expect("?");
        require(!k.armed(), "Literal punctuation left Shift armed");
        k.beginModifier("ALT_RIGHT");
        k.press("!", FI);
        k.endModifier("ALT_RIGHT",false,false);
        expect("!");
        k.rawDown("W");
        k.rawDown("?");
        k.up("?");
        require(k.active("W"), "Literal punctuation released a physical hold");
        k.up("W");
        expect("+W", "?", "-W");
        k.press("CTRL_LEFT", FI);
        k.press("1", FI);
        expect("+CTRL_LEFT", "+1", "-1", "-CTRL_LEFT");
        k.press("META_LEFT", FI);
        k.press("SHIFT_LEFT", FI);
        k.press("DPAD_LEFT", FI);
        expect("+META_LEFT","+SHIFT_LEFT","+DPAD_LEFT","-DPAD_LEFT","-SHIFT_LEFT","-META_LEFT");
        k.press("ALT_RIGHT", US);
        label(k, "E", US, "e");
        k.press("E", US);
        expect("+ALT_RIGHT", "+E", "-E", "-ALT_RIGHT");
        k.press("ALT_LEFT", FI);
        k.press("E", FI);
        expect("+ALT_LEFT", "+E", "-E", "-ALT_LEFT");
        k.press("CTRL_LEFT", FI);
        k.press("ALT_RIGHT", FI);
        label(k, "E", FI, "e");
        k.press("E", FI);
        expect("+CTRL_LEFT", "+ALT_RIGHT", "+E", "-E", "-ALT_RIGHT", "-CTRL_LEFT");

        k.beginModifier("ALT_RIGHT");
        label(k, "A", FI, "a");
        k.press("A", FI);
        label(k, "DPAD_LEFT", FI, "←");
        k.press("DPAD_LEFT", FI);
        k.endModifier("ALT_RIGHT", false, false);
        expect("+ALT_RIGHT", "+A", "-A", "-ALT_RIGHT",
                "+ALT_RIGHT", "+DPAD_LEFT", "-DPAD_LEFT", "-ALT_RIGHT");
        k.press("SHIFT_LEFT", FI);
        k.press("ALT_RIGHT", FI);
        k.press("E", FI);
        expect("+SHIFT_LEFT", "+ALT_RIGHT", "+E", "-E", "-ALT_RIGHT", "-SHIFT_LEFT");

        k.rawDown("ALT_RIGHT");
        label(k, "E", FI, "€");
        k.rawDown("E");
        k.up("E");
        k.up("ALT_RIGHT");
        label(k, "E", FI, "e");
        expect("+ALT_RIGHT", "+E", "-E", "-ALT_RIGHT");
        k.rawDown("CAPS_LOCK");
        k.rawDown("CAPS_LOCK");
        k.up("CAPS_LOCK");
        label(k, "SEMICOLON", FI, "Ö");
        k.rawDown("SHIFT_LEFT");
        label(k, "SEMICOLON", FI, "ö");
        label(k, KeyLayout.ISO, FI, ">");
        k.rawDown(KeyLayout.ISO);
        k.reset();
        expect("+CAPS_LOCK", "-CAPS_LOCK", "+SHIFT_LEFT", "+" + KeyLayout.ISO, "-" + KeyLayout.ISO, "-SHIFT_LEFT");
        label(k, "SEMICOLON", FI, "ö");
        require(KeyLayout.physical("SEMICOLON", FI).equals("GRAVE"), "Finnish Ö physical key");
        require(KeyLayout.physical("SEMICOLON", US).equals("SEMICOLON"), "US semicolon physical key");
        System.out.println("Shortcuts, unmapped chords and Raw key labels/events passed");
    }

    private void input() {
        KeyDispatcher k = new KeyDispatcher(this);
        k.remote = true;
        k.press("A", US);
        k.press("SHIFT_LEFT", US);
        k.press("Q", US);
        k.press("SHIFT_RIGHT", US);
        k.press("0", US);
        k.press("1", US);
        expect("a", "Q", ")", "1");
        k.press("LEFT_BRACKET", FI);
        k.press("SEMICOLON", FI);
        k.press("APOSTROPHE", FI);
        k.press("CAPS_LOCK", FI);
        k.press("LEFT_BRACKET", FI);
        k.press("SEMICOLON", FI);
        k.press("APOSTROPHE", FI);
        k.press("SHIFT_LEFT", FI);
        k.press("APOSTROPHE", FI);
        expect("å", "ö", "ä", "+CAPS_LOCK", "-CAPS_LOCK", "Å", "Ö", "Ä", "ä");

        k.press("CTRL_LEFT", US);
        k.press("SHIFT_RIGHT", US);
        k.press("T", US);
        expect("+CTRL_LEFT", "+SHIFT_RIGHT", "+T", "-T", "-SHIFT_RIGHT", "-CTRL_LEFT");
        require(!k.armed(), "Chord was not released");
        k.press("META_LEFT", US);
        k.press("META_LEFT", US);
        k.modifierAlone("META_RIGHT");
        expect("+META_RIGHT", "-META_RIGHT");

        handleAction = true;
        k.press("ENTER", US);
        k.press("NUMPAD_ENTER", US);
        k.press("NUMPAD_0", US);
        expect("+ENTER", "-ENTER", "+NUMPAD_ENTER", "-NUMPAD_ENTER", "+NUMPAD_0", "-NUMPAD_0");

        k.down("W");
        k.down("W");
        k.down("D");
        k.down("SPACE");
        k.up("D");
        k.reset();
        k.up("W");
        expect("+W", "+D", "+SPACE", "-D", "-SPACE", "-W");
        require(!k.remote && !k.caps && !k.armed(), "State leaked to next editor");

        k.press("ENTER", US);
        k.press("NUMPAD_ENTER", US);
        k.press("NUMPAD_7", US);
        k.press("NUMPAD_ADD", US);
        k.press("NUMPAD_9", US);
        k.press("CAPS_LOCK", US);
        k.press("X", US);
        expect("action", "action", "7", "+", "9", "X");
        System.out.println("Unicode, shortcuts, raw simultaneous holds, reset and editor actions passed");
    }

    public static void main(String[] args) throws Exception {
        coverage(Arrays.asList(args).contains("--sdk"));
        new KeyboardChecks().layouts();
        new KeyboardChecks().languages();
        new KeyboardChecks().modifiers();
        new KeyboardChecks().shortcutsAndRaw();
        new KeyboardChecks().input();
        System.out.println(checked + " checks passed");
    }
}
