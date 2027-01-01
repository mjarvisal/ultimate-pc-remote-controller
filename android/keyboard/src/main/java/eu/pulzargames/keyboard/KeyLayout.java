package eu.pulzargames.keyboard;

import java.util.ArrayList;
import java.util.List;

/**
 * IDs denote positions on a US keyboard, plus ISO and Brazilian ABNT positions.
 * Text, visual labels and accessibility all use the same selected character map.
 * Physical events map the positions to the matching layout's Windows virtual keys.
 */
final class KeyLayout {
    enum Mode { COMPACT, SPLIT, PC }
    static final String GAP = "|";
    static final String[] NAV = row("MOVE_HOME DPAD_LEFT DPAD_UP DPAD_DOWN DPAD_RIGHT MOVE_END");
    private static final String[] NUMBERS = row("1 2 3 4 5 6 7 8 9 0");
    private static final String[][] PC = {
        row("ESCAPE F1 F2 F3 F4 F5 F6 F7 F8 F9 F10 F11 F12"),
        row("SYSRQ SCROLL_LOCK BREAK INSERT FORWARD_DEL PAGE_UP PAGE_DOWN"),
        row("GRAVE 1 2 3 4 5 6 7 8 9 0 MINUS EQUALS DEL"),
        row("TAB Q W E R T Y U I O P LEFT_BRACKET RIGHT_BRACKET BACKSLASH"),
        row("CAPS_LOCK A S D F G H J K L SEMICOLON APOSTROPHE ENTER"),
        row("SHIFT_LEFT Z X C V B N M COMMA PERIOD SLASH SHIFT_RIGHT"),
        row("CTRL_LEFT META_LEFT ALT_LEFT SPACE ALT_RIGHT META_RIGHT MENU CTRL_RIGHT")
    };
    private static final String[][] PAD = {
        row("NUM_LOCK NUMPAD_DIVIDE NUMPAD_MULTIPLY NUMPAD_SUBTRACT"),
        row("NUMPAD_7 NUMPAD_8 NUMPAD_9 NUMPAD_ADD"),
        row("NUMPAD_4 NUMPAD_5 NUMPAD_6 DEL"),
        row("NUMPAD_1 NUMPAD_2 NUMPAD_3 NUMPAD_ENTER"),
        row("NUMPAD_0 NUMPAD_DOT SPACE")
    };
    static final String ISO = "ISO_102", ABNT = "ABNT_C1";
    private static String[] row(String keys) { return keys.split(" "); }

    private static boolean letter(KeyboardLayout layout, String key) {
        String text = layout.text(key,false,false,false);
        if (text == null) return false;
        int cp = text.codePointAt(0);
        return Character.isLetter(cp) || Character.getType(cp)==Character.NON_SPACING_MARK
                || Character.getType(cp)==Character.COMBINING_SPACING_MARK;
    }

    static List<String[]> rows(Mode mode, boolean symbols, boolean pad, KeyboardLayout layout) {
        List<String[]> lines = new ArrayList<>();
        String iso = layout.iso ? " ISO_102" : "";
        String extra = layout.abnt ? " ABNT_C1" : "";
        String alt = layout.altGr ? " ALT_RIGHT" : "";
        if (pad) {
            for (String[] keys : PAD) lines.add(keys);
            lines.add(row("SHIFT_LEFT CTRL_LEFT META_LEFT ALT_LEFT" + alt));
        } else if (symbols) {
            lines.add(NUMBERS);
            lines.add(row("GRAVE MINUS EQUALS LEFT_BRACKET RIGHT_BRACKET BACKSLASH" + iso + extra));
            lines.add(row("SHIFT_LEFT SEMICOLON APOSTROPHE COMMA PERIOD SLASH" + alt + " DEL"));
            lines.add(row("TAB ESCAPE CTRL_LEFT META_LEFT ALT_LEFT SPACE ENTER"));
        } else if (mode == Mode.PC) {
            for (int i=0; i<PC.length; ++i) {
                if (layout.iso && i==3) lines.add(row("TAB Q W E R T Y U I O P LEFT_BRACKET RIGHT_BRACKET"));
                else if (layout.iso && i==4) lines.add(row("CAPS_LOCK A S D F G H J K L SEMICOLON APOSTROPHE BACKSLASH ENTER"));
                else if (i==5) lines.add(row("SHIFT_LEFT" + iso + " Z X C V B N M COMMA PERIOD SLASH" + extra + " SHIFT_RIGHT"));
                else lines.add(PC[i]);
            }
        } else {
            // Retain letters in the outer columns on AZERTY, Cyrillic and non-Latin
            // keyboards. The symbols page always has all remaining positions.
            String top = "Q W E R T Y U I O P";
            for (String key : row("LEFT_BRACKET RIGHT_BRACKET"))
                if (layout.kana || letter(layout,key)) top += " " + key;
            String middle = "A S D F G H J K L";
            for (String key : row("SEMICOLON APOSTROPHE BACKSLASH"))
                if (letter(layout,key)) middle += " " + key;
            boolean third = letter(layout,"COMMA") || letter(layout,"PERIOD") || letter(layout,"SLASH");
            lines.add(NUMBERS);
            lines.add(row(top));
            lines.add(row(middle));
            lines.add(row("SHIFT_LEFT Z X C V B N M" + (third ? " COMMA PERIOD SLASH" : "") + " DEL"));
            lines.add(row("CTRL_LEFT META_LEFT ALT_LEFT" + (third ? "" : " COMMA") + " SPACE"
                    + alt + (third ? "" : " PERIOD") + " ENTER"));
        }
        addMissingPunctuation(lines, layout);
        lines.add(NAV);
        if (mode == Mode.SPLIT && !pad) {
            for (int i = 0; i < lines.size(); i++) {
                String[] keys = lines.get(i);
                int middle = (keys.length + 1) / 2;
                String[] halves = new String[keys.length + 1];
                System.arraycopy(keys, 0, halves, 0, middle);
                halves[middle] = GAP;
                System.arraycopy(keys, middle, halves, middle + 1, keys.length - middle);
                lines.set(i, halves);
            }
        }
        return lines;
    }

    static boolean literal(String key) {
        return key.equals("!") || key.equals("?");
    }

    static boolean digitHint(String key, KeyboardLayout layout) {
        return key.length() == 1 && key.charAt(0) >= '0' && key.charAt(0) <= '9'
                && !key.equals(layout.text(key, false, false, false));
    }

    /** Check the positions actually on this page. A dimmed fallback label
     * doesn't guarantee that the active modifier combination produces text.
     * Every page has Shift, and AltGr where supported by the selected locale. */
    private static void addMissingPunctuation(List<String[]> lines, KeyboardLayout layout) {
        boolean bang = false, question = false;
        int spaceRow = -1;
        for (int i = 0; i < lines.size(); i++) {
            for (String key : lines.get(i)) {
                if (key.equals("SPACE")) spaceRow = i;
                if (!KeyboardLayout.printable(key)) continue;
                for (int mask = 0; mask < (layout.altGr ? 4 : 2); mask++) {
                    String glyph = layout.text(key, (mask & 1) != 0, false, (mask & 2) != 0);
                    bang |= "!".equals(glyph);
                    question |= "?".equals(glyph);
                    if (bang && question) return;
                }
            }
        }
        // Make a fresh row. The original arrays are shared across layouts.
        List<String> expanded = new ArrayList<>();
        for (String key : lines.get(spaceRow)) {
            if (key.equals("SPACE") && !bang) expanded.add("!");
            expanded.add(key);
            if (key.equals("SPACE") && !question) expanded.add("?");
        }
        lines.set(spaceRow, expanded.toArray(new String[0]));
    }

    /** Beside the full keyboard, omit duplicate Backspace, Space and navigation controls. */
    static String[] sidePad(int pcRow) {
        return switch (pcRow) {
            case 2 -> PAD[0];
            case 3 -> PAD[1];
            case 4 -> row("NUMPAD_4 NUMPAD_5 NUMPAD_6");
            case 5 -> PAD[3];
            case 6 -> row("NUMPAD_0 NUMPAD_DOT");
            default -> null;
        };
    }

    static String text(String key, boolean shift, boolean caps, KeyboardLayout layout, boolean altGr) {
        return layout.text(key,shift,caps,altGr);
    }

    static String text(String key, boolean shift, boolean caps, KeyboardLayout layout) {
        return layout.text(key,shift,caps,false);
    }

    static String physical(String key, KeyboardLayout layout) {
        return layout.physical(key);
    }

    static String padText(String key, KeyboardLayout layout) {
        if (!key.startsWith("NUMPAD_")) return null;
        return switch (key.substring(7)) {
            case "DIVIDE" -> "/";
            case "MULTIPLY" -> "*";
            case "SUBTRACT" -> "-";
            case "ADD" -> "+";
            case "DOT" -> layout.decimal();
            case "ENTER" -> null;
            default -> key.substring(7);
        };
    }

    static String label(String key, boolean shift, boolean caps, KeyboardLayout layout) {
        return label(key, shift, caps, layout, false);
    }

    private static String visible(String value) {
        return switch (value) {
            case " " -> "Space";
            case "\u00a0" -> "NBSP";
            case "\u2009" -> "Thin";
            case "\u200b" -> "ZWSP";
            case "\u200c" -> "ZWNJ";
            case "\u200d" -> "ZWJ";
            case "\u200e" -> "LRM";
            case "\u200f" -> "RLM";
            case "\u00ad" -> "SHY";
            default -> switch (Character.getType(value.codePointAt(0))) {
                case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> "◌" + value;
                default -> value;
            };
        };
    }

    static String label(String key, boolean shift, boolean caps, KeyboardLayout layout, boolean altGr) {
        String value = text(key, shift, caps, layout, altGr);
        if (value == null && KeyboardLayout.printable(key)) {
            value = text(key, false, false, layout);
            if (value == null) value = text(key, true, false, layout);
            if (value == null) value = "·";
        }
        if (value != null) return visible(value);
        value = padText(key, layout);
        if (value != null) return value;
        return switch (key) {
            case "SHIFT_LEFT", "SHIFT_RIGHT" -> "⇧";
            case "ALT_LEFT" -> "Alt";
            case "ALT_RIGHT" -> layout.altGr ? "AltGr" : "Alt";
            case "CTRL_LEFT", "CTRL_RIGHT" -> "Ctrl";
            case "META_LEFT", "META_RIGHT" -> "Win";
            case "DPAD_LEFT" -> "←";
            case "DPAD_UP" -> "↑";
            case "DPAD_DOWN" -> "↓";
            case "DPAD_RIGHT" -> "→";
            case "MOVE_HOME" -> "Home";
            case "MOVE_END" -> "End";
            case "INSERT" -> "Ins";
            case "DEL" -> "⌫";
            case "FORWARD_DEL" -> "Del";
            case "ENTER", "NUMPAD_ENTER" -> "↵";
            case "ESCAPE" -> "Esc";
            case "SYSRQ" -> "PrtSc";
            case "SCROLL_LOCK" -> "ScrLk";
            case "BREAK" -> "Pause";
            case "NUM_LOCK" -> "Num";
            case "PAGE_UP" -> "PgUp";
            case "PAGE_DOWN" -> "PgDn";
            case "CAPS_LOCK" -> "Caps";
            case "MENU" -> "Menu";
            case "TAB" -> "Tab";
            default -> key;
        };
    }

    static boolean repeatable(String key) {
        return key.startsWith("DPAD_") || key.equals("DEL") || key.equals("FORWARD_DEL")
                || key.equals("PAGE_UP") || key.equals("PAGE_DOWN") || key.equals("SPACE");
    }
}
