package eu.pulzargames.keyboard;

import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** An immutable key map indexed by physical position, independent of the UI language. */
final class KeyboardLayout {
    // ISO E00..E12, D01..D12, C01..C12, B00..B11, A03 (see generate.py).
    private static final String[] POSITIONS = ("GRAVE 1 2 3 4 5 6 7 8 9 0 MINUS EQUALS "
            + "Q W E R T Y U I O P LEFT_BRACKET RIGHT_BRACKET "
            + "A S D F G H J K L SEMICOLON APOSTROPHE BACKSLASH "
            + "ISO_102 Z X C V B N M COMMA PERIOD SLASH ABNT_C1 SPACE").split(" ");
    private static final Map<String,Integer> INDEX = new HashMap<>();
    private static final Map<String,KeyboardLayout> ALL = new HashMap<>();
    private static final List<KeyboardLayout> ALTERNATIVES;
    static final KeyboardLayout US, FI;
    static {
        for (int i=0; i<POSITIONS.length; i++) INDEX.put(POSITIONS[i],i);
        List<KeyboardLayout> catalog = new ArrayList<>();
        LayoutData.load(catalog);
        for (KeyboardLayout item : catalog) ALL.put(item.id, item);
        US = ALL.get("en");
        FI = ALL.get("fi");
        catalog.remove(US);
        catalog.sort((a,b) -> a.name.compareToIgnoreCase(b.name));
        ALTERNATIVES = Collections.unmodifiableList(catalog);
    }

    final String id, tag, badge, name, hint;
    final boolean altGr, iso, abnt, chinese, kana, hangul;
    private final String[] encoded;
    private final String[][] layers = new String[6][];
    private final Map<String,String> physical = new HashMap<>();
    private final String pairs;
    private String decimal;

    KeyboardLayout(String id, String tag, String badge, String name, String overrides, boolean iso,
                   String base, String shift, String caps, String capsShift,
                   String alt, String altShift, String pairs) {
        this.id = id;
        this.tag = tag;
        this.name = name;
        this.badge = badge;
        this.pairs = pairs;
        encoded = new String[]{base,shift,caps,capsShift,alt,altShift};
        if (!overrides.isEmpty()) for (String token : overrides.split(" ")) {
            int eq = token.indexOf('=');
            physical.put(token.substring(0,eq), token.substring(eq+1));
        }
        hangul = id.equals("ko");
        kana = id.equals("ja");
        chinese = id.equals("zh") || id.equals("zh-Hant");
        altGr = !alt.isEmpty() || !altShift.isEmpty() || kana;
        abnt = id.equals("pt-var");
        this.iso = iso;
        hint = switch (id) {
            case "zh","zh-Hant" -> "Type one Pinyin syllable at a time. Use v for ü. Tap a character or press Space for the first choice.";
            case "ja" -> "Hiragana by default. Hold AltGr for katakana. Add ゛ or ゜ after a kana. Use another IME for kanji conversion.";
            case "ko" -> "Two-set Hangul. Tap the preview to commit a syllable. Shift gives tense consonants.";
            default -> "";
        };
    }

    static List<KeyboardLayout> alternatives() { return ALTERNATIVES; }
    static KeyboardLayout byId(String id) { return ALL.getOrDefault(id,FI); }
    static KeyboardLayout alternative(String id) {
        KeyboardLayout candidate = byId(id);
        return candidate == US ? FI : candidate;
    }
    String nativeName() {
        Locale locale = Locale.forLanguageTag(tag);
        return locale.getDisplayName(locale);
    }
    String decimal() {
        if (decimal == null)
            decimal = String.valueOf(DecimalFormatSymbols.getInstance(Locale.forLanguageTag(tag)).getDecimalSeparator());
        return decimal;
    }
    String physical(String key) { return physical.getOrDefault(key,key); }
    static boolean printable(String key) { return INDEX.containsKey(key); }

    String text(String key, boolean shift, boolean caps, boolean rightAlt) {
        Integer position = INDEX.get(key);
        if (position == null || (key.equals(KeyLayout.ISO) && !iso) || (key.equals(KeyLayout.ABNT) && !abnt))
            return null;
        if (kana || hangul) {
            String glyph = EastAsian.glyph(id,key,shift,rightAlt);
            if (glyph != null) return glyph;
        }
        int layer = (rightAlt ? 4 : caps ? 2 : 0) + (shift ? 1 : 0);
        if (encoded[layer].isEmpty()) return null;
        // Parse just the layers of the layouts actually used in this process.
        if (layers[layer] == null) layers[layer] = encoded[layer].split("\t",-1);
        String glyph = layers[layer][position];
        return glyph.isEmpty() ? null : glyph;
    }

    boolean dead(String value) {
        if (value.length()!=1) return false;
        for (int j=0; j<pairs.length(); j+=3)
            if (pairs.charAt(j)==value.charAt(0)) return true;
        return false;
    }
    String combined(String accent, String value) {
        if (value.length()==1) for (int j=0; j<pairs.length(); j+=3)
            if (pairs.charAt(j)==accent.charAt(0) && pairs.charAt(j+1)==value.charAt(0))
                return String.valueOf(pairs.charAt(j+2));
        return accent + value;
    }
}
