package eu.pulzargames.keyboard;

import java.text.Normalizer;

/**
 * One editable Hangul syllable or kana. Only finished text leaves the IME,
 * since a remote editor cannot replace a previous composition in place.
 */
final class EastAsian {
    private final boolean korean;
    // Keep individual key presses so Backspace can undo just the last part.
    private String presses = "";

    EastAsian(String layoutId) {
        if (!"ko".equals(layoutId) && !"ja".equals(layoutId))
            throw new IllegalArgumentException("Expected ko or ja");
        korean = "ko".equals(layoutId);
    }

    private static final String LETTERS = "QWERTYUIOP" + "ASDFGHJKL" + "ZXCVBNM";
    private static final String TWO_SET = "ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ" + "ㅁㄴㅇㄹㅎㅗㅓㅏㅣ" + "ㅋㅌㅊㅍㅠㅜㅡ";
    private static final String TWO_SET_SHIFT = "ㅃㅉㄸㄲㅆㅛㅕㅑㅒㅖ" + "ㅁㄴㅇㄹㅎㅗㅓㅏㅣ" + "ㅋㅌㅊㅍㅠㅜㅡ";
    private static final String KANA = "たていすかんなにらせ" + "ちとしはきくまのり" + "つさそひこみも";

    static String glyph(String layoutId, String key, boolean shift) {
        return glyph(layoutId, key, shift, false);
    }

    /** Null leaves this key to the caller's normal map. */
    static String glyph(String layoutId, String key, boolean shift, boolean altGr) {
        int letter = key.length() == 1 ? LETTERS.indexOf(key.charAt(0)) : -1;
        if ("ko".equals(layoutId)) {
            if (altGr || letter < 0) return null;
            return String.valueOf((shift ? TWO_SET_SHIFT : TWO_SET).charAt(letter));
        }
        if (!"ja".equals(layoutId)) return null;
        char kana = kanaKey(key, letter, shift);
        if (kana == 0) return null;
        // The two syllabaries have parallel Unicode ranges. Punctuation and
        // the spacing voicing marks are shared, so leave those unchanged.
        if (altGr && kana >= 'ぁ' && kana <= 'ゖ') kana += 'ァ' - 'ぁ';
        return String.valueOf(kana);
    }

    private static char kanaKey(String key, int letter, boolean shift) {
        if (letter >= 0) {
            if (shift && key.equals("E")) return 'ぃ';
            if (shift && key.equals("Z")) return 'っ';
            return KANA.charAt(letter);
        }
        if (key.length() == 1) {
            int digit = "1234567890".indexOf(key.charAt(0));
            if (digit >= 0) return (shift ? "ぬふぁぅぇぉゃゅょを" : "ぬふあうえおやゆよわ").charAt(digit);
        }
        // On a US-sized board, the two extra JIS positions share Grave.
        return switch (key) {
            case "GRAVE" -> shift ? 'ろ' : 'ー';
            case "ISO_102" -> 'ろ';
            case "MINUS" -> 'ほ';
            case "EQUALS" -> 'へ';
            case "LEFT_BRACKET" -> '゛';
            case "RIGHT_BRACKET" -> shift ? '「' : '゜';
            case "BACKSLASH" -> shift ? '」' : 'む';
            case "SEMICOLON" -> 'れ';
            case "APOSTROPHE" -> 'け';
            case "COMMA" -> shift ? '、' : 'ね';
            case "PERIOD" -> shift ? '。' : 'る';
            case "SLASH" -> shift ? '・' : 'め';
            default -> 0;
        };
    }

    String pending() {
        if (presses.isEmpty()) return "";
        return korean ? String.valueOf(syllable(presses)) : Normalizer.normalize(presses, Normalizer.Form.NFC);
    }

    String finish() {
        String result = pending();
        presses = "";
        return result;
    }

    boolean backspace() {
        if (presses.isEmpty()) return false;
        presses = presses.substring(0, presses.length() - 1);
        return true;
    }

    /** Return the prefix ready to commit. pending() contains the rest. */
    String feed(String glyph) {
        if (glyph.isEmpty()) return "";
        if (glyph.length() != 1) return finish() + glyph;
        char key = glyph.charAt(0);
        if (!korean) return feedKana(key);
        if (INITIALS.indexOf(key) < 0 && !vowel(key)) return finish() + glyph;
        String next = presses + key;
        if (syllable(next) != 0) {
            presses = next;
            return "";
        }
        // A vowel moves the last final consonant into the next onset.
        // For a double final the first consonant stays in the old syllable.
        int last = presses.length() - 1;
        if (vowel(key) && last > 0 && INITIALS.indexOf(presses.charAt(last)) >= 0) {
            String prefix = String.valueOf(syllable(presses.substring(0, last)));
            presses = next.substring(last);
            return prefix;
        }
        String prefix = finish();
        presses = glyph;
        return prefix;
    }

    private String feedKana(char key) {
        if ((key == '゛' || key == '゜') && presses.length() == 1) {
            String marked = presses + (key == '゛' ? '\u3099' : '\u309a');
            if (Normalizer.normalize(marked, Normalizer.Form.NFC).length() == 1) {
                presses = marked;
                return "";
            }
        }
        String prefix = finish();
        if ((key >= 'ぁ' && key <= 'ゖ') || (key >= 'ァ' && key <= 'ヺ')) {
            presses = String.valueOf(key);
            return prefix;
        }
        return prefix + key;
    }

    // Modern Hangul L, V and T indices in Unicode syllable order. The empty
    // final is T=0. A two-key spelling still counts as a single component.
    private static final String INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    private static final String[] MEDIALS = {
            "ㅏ", "ㅐ", "ㅑ", "ㅒ", "ㅓ", "ㅔ", "ㅕ", "ㅖ", "ㅗ", "ㅗㅏ", "ㅗㅐ", "ㅗㅣ",
            "ㅛ", "ㅜ", "ㅜㅓ", "ㅜㅔ", "ㅜㅣ", "ㅠ", "ㅡ", "ㅡㅣ", "ㅣ"
    };
    private static final String[] FINALS = {
            "", "ㄱ", "ㄲ", "ㄱㅅ", "ㄴ", "ㄴㅈ", "ㄴㅎ", "ㄷ", "ㄹ", "ㄹㄱ", "ㄹㅁ", "ㄹㅂ", "ㄹㅅ", "ㄹㅌ",
            "ㄹㅍ", "ㄹㅎ", "ㅁ", "ㅂ", "ㅂㅅ", "ㅅ", "ㅆ", "ㅇ", "ㅈ", "ㅊ", "ㅋ", "ㅌ", "ㅍ", "ㅎ"
    };
    private static final String FINAL_JAMO = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";

    private static boolean vowel(char c) { return c >= 'ㅏ' && c <= 'ㅣ'; }

    private static int lookup(String[] components, String keys) {
        for (int i = 0; i < components.length; i++)
            if (components[i].equals(keys)) return i;
        return -1;
    }

    /** U+0000 means this sequence cannot be the contents of a single block. */
    private static char syllable(String keys) {
        if (keys.length() == 1) return keys.charAt(0);
        if (vowel(keys.charAt(0))) {
            int v = lookup(MEDIALS, keys);
            return v < 0 ? 0 : (char) ('ㅏ' + v);
        }
        if (!vowel(keys.charAt(1))) {
            int t = lookup(FINALS, keys);
            return t < 0 ? 0 : FINAL_JAMO.charAt(t);
        }
        int end = 2;
        while (end < keys.length() && vowel(keys.charAt(end))) end++;
        int l = INITIALS.indexOf(keys.charAt(0));
        int v = lookup(MEDIALS, keys.substring(1, end));
        int t = lookup(FINALS, keys.substring(end));
        if (l < 0 || v < 0 || t < 0) return 0;
        return (char) ('가' + (l * MEDIALS.length + v) * FINALS.length + t);
    }
}
