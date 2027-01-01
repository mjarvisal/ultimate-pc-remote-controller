package eu.pulzargames.keyboard;

import java.util.Locale;

/** Offline, single-syllable Mandarin. Each returned Unicode code point is one choice. */
final class Pinyin {
    private Pinyin() {}

    static String candidates(String syllable, boolean traditional) {
        if (syllable == null || syllable.isEmpty() || syllable.length() > 6) return "";
        String key = syllable.toLowerCase(Locale.ROOT).replace('ü', 'v');
        // On a Latin keyboard v represents ü. Pinyin drops the dots after j, q, x and y.
        if (key.length() > 1 && key.charAt(1) == 'v' && "jqxy".indexOf(key.charAt(0)) >= 0)
            key = key.charAt(0) + "u" + key.substring(2);
        if (key.equals("nue")) key = "nve";
        if (key.equals("lue")) key = "lve";
        return PinyinData.lookup(key, traditional);
    }
}
