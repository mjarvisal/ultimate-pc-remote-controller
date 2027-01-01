package eu.pulzargames.keyboard;

/** Lowercase keys mean an unshifted key, uppercase indicates Shift. */
public final class EastAsianChecks {
    private static int checked;

    private static void expect(String expected, String actual) {
        if (!expected.equals(actual))
            throw new AssertionError("Expected [" + expected + "], got [" + actual + "]");
        checked++;
    }

    private static void require(boolean valid) {
        if (!valid) throw new AssertionError("Condition failed at check " + checked);
        checked++;
    }

    private static String type(EastAsian editor, String language, String keys, boolean altGr) {
        StringBuilder ready = new StringBuilder();
        for (char c : keys.toCharArray()) {
            String name = String.valueOf(Character.toUpperCase(c));
            String glyph = EastAsian.glyph(language, name, Character.isUpperCase(c), altGr);
            if (glyph == null) throw new AssertionError("Missing key " + name);
            ready.append(editor.feed(glyph));
        }
        return ready.toString();
    }

    private static String korean(String keys) {
        EastAsian editor = new EastAsian("ko");
        return type(editor, "ko", keys, false) + editor.finish();
    }

    private static void hangul() {
        // Type every modern syllable from two-set physical keys in Unicode order.
        char expected = '가';
        for (char initial : "rRseEfaqQtTdwWczxvg".toCharArray())
            for (String vowel : "k o i O j p u P h hk ho hl y n nj np nl b m ml l".split(" "))
                for (String tail : " r R rt s sw sg e f fr fa fq ft fx fv fg a q qt t T d w c z x v g".split(" "))
                    expect(String.valueOf(expected++), korean(initial + vowel + tail));
        require(expected == '힣' + 1);
        expect("한글", korean("gksrmf"));
        expect("안녕하세요", korean("dkssudgktpdy"));
        expect("한국어", korean("gksrnrdj"));
        expect("가나", korean("rksk"));
        expect("달가", korean("ekfrk"));
        expect("과외", korean("rhkdhl"));
        expect("ㄱㄱ", korean("rr"));
        expect("ㅘ", korean("hk"));
        expect("ㄳ", korean("rt"));
        expect("ㄱ사", korean("rtk"));
        require(EastAsian.glyph("ko", "1", false) == null);
        require(EastAsian.glyph("ko", "A", false, true) == null);

        EastAsian editor = new EastAsian("ko");
        expect("", type(editor, "ko", "rhksg", false));
        for (String block : new String[] {"괂", "관", "과", "고", "ㄱ"}) {
            expect(block, editor.pending());
            require(editor.backspace());
        }
        require(!editor.backspace());
        expect("", editor.pending());
        expect("한", type(editor, "ko", "gksrmf", false));
        expect("글", editor.pending());
        expect("글 ", editor.feed(" "));
        expect("", editor.finish());
        expect("", type(editor, "ko", "rk", false));
        expect("가🙂", editor.feed("🙂"));
        expect("", editor.finish());
    }

    private static void kana() {
        EastAsian editor = new EastAsian("ja");
        expect("こんにち", type(editor, "ja", "byiaf", false));
        expect("は", editor.pending());
        expect("は", editor.finish());
        expect("", editor.finish());
        expect("カタカ", type(editor, "ja", "tqtu", true));
        expect("ナ", editor.finish());
        expect("っ", EastAsian.glyph("ja", "Z", true));
        expect("ゃ", EastAsian.glyph("ja", "7", true));
        expect("ィ", EastAsian.glyph("ja", "E", true, true));
        expect("ョ", EastAsian.glyph("ja", "9", true, true));
        expect("ヲ", EastAsian.glyph("ja", "0", true, true));
        expect("ー", EastAsian.glyph("ja", "GRAVE", false));
        expect("ろ", EastAsian.glyph("ja", "GRAVE", true));
        expect("ロ", EastAsian.glyph("ja", "ISO_102", false, true));
        require(EastAsian.glyph("ja", "ENTER", false) == null);
        String dakuten = EastAsian.glyph("ja", "LEFT_BRACKET", false);
        String handakuten = EastAsian.glyph("ja", "RIGHT_BRACKET", false);
        expect("", editor.feed("か"));
        expect("", editor.feed(dakuten));
        expect("が", editor.pending());
        require(editor.backspace());
        expect("か", editor.pending());
        require(editor.backspace());
        require(!editor.backspace());
        expect("", editor.feed("ハ"));
        expect("", editor.feed(handakuten));
        expect("パ", editor.pending());
        expect("パ", editor.feed("ウ"));
        expect("", editor.feed(dakuten));
        expect("ヴ。", editor.feed(EastAsian.glyph("ja", "PERIOD", true)));
        expect("", editor.pending());
        expect("", editor.feed("あ"));
        expect("あ゜", editor.feed(handakuten));
        expect("゛", editor.feed(dakuten));
        expect("", editor.finish());
        require(EastAsian.glyph("en", "T", false) == null);
    }

    public static void main(String[] args) {
        hangul();
        kana();
        System.out.println("PASS " + checked + " checks including 11,172 Hangul syllables and Japanese kana");
    }
}
