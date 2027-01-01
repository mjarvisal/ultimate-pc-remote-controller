package eu.pulzargames.keyboard;

/** Drive the label, modifier and dispatch paths into the same local composer as the IME. */
public final class CompositionChecks implements KeyDispatcher.Target {
    private static int checked;
    private final KeyboardLayout layout;
    private final KeyDispatcher keys = new KeyDispatcher(this);
    private final Composition input;
    private String sent;

    private CompositionChecks(String id, boolean remote) {
        layout = KeyboardLayout.byId(id);
        expect(id, layout.id);
        input = new Composition(layout);
        keys.remote = remote;
    }

    private static void expect(String expected, String actual) {
        if (!expected.equals(actual))
            throw new AssertionError("Expected [" + expected + "], got [" + actual + "]");
        checked++;
    }

    private static void require(boolean valid, String why) {
        if (!valid) throw new AssertionError(why);
        checked++;
    }

    @Override public void text(String value) {
        require(sent == null, "Duplicate text event");
        sent = input.feed(value);
    }

    @Override public void key(String name, boolean down) {
        throw new AssertionError("Unexpected physical event for " + name);
    }

    @Override public boolean editorAction() {
        throw new AssertionError("Unexpected editor action");
    }

    private void press(String name, String label, String commit) {
        expect(label, keys.label(name, layout));
        sent = null;
        keys.press(name, layout);
        expect(commit, sent);
    }

    private void spell(String letters) {
        for (char c : letters.toCharArray())
            press(String.valueOf(Character.toUpperCase(c)), String.valueOf(c), "");
        expect(letters, input.pending());
    }

    private void cleared() {
        expect("", input.pending());
        expect("", input.candidates());
        expect("", input.finish());
        require(!input.backspace(), "Backspace swallowed after commit");
    }

    private void pinyin(boolean traditional) {
        cleared();
        spell("guo");
        String country = traditional ? "國" : "国";
        require(input.candidates().startsWith(country), "Pinyin script mismatch for " + layout.id);
        press("SPACE", "Space", country);
        cleared();
        press("SPACE", "Space", " ");

        spell("ni");
        String choices = input.candidates();
        require(choices.startsWith("你泥"), "Missing Pinyin choices");
        expect("", input.choose(null));
        expect("", input.choose(""));
        expect("", input.choose("你泥"));
        expect("", input.choose("好"));
        expect("ni", input.pending());
        expect(choices, input.candidates());
        expect("泥", input.choose("泥"));
        cleared();
        expect("", input.choose("泥"));

        spell("hao");
        require(input.backspace(), "Pinyin Backspace failed");
        expect("ha", input.pending());
        expect("", input.choose("好"));
        expect("ha", input.finish());
        cleared();

        spell("nv");
        expect("女", input.choose("女"));
        spell("ni");
        press("COMMA", ",", "ni,");
        spell("ai");
        keys.press("SHIFT_LEFT", layout);
        press("A", "A", "aiA");
        cleared();
        spell("zhong");
        expect("zhong", input.finish());
        cleared();
        spell("zz");
        expect("", input.candidates());
        press("SPACE", "Space", "zz ");
        cleared();

        if (!traditional) {
            // A single candidate may occupy two UTF-16 code units.
            spell("cao");
            String choice = "𥕢";
            require(input.candidates().contains(choice), "Missing non-BMP candidate");
            expect("", input.choose(choice.substring(0, 1)));
            expect("", input.choose(choice.substring(1)));
            expect(choice, input.choose(choice));
            cleared();
        }
    }

    private void japanese() {
        press("T", "か", "");
        press("LEFT_BRACKET", "゛", "");
        expect("が", input.pending());
        expect("", input.candidates());
        require(input.backspace(), "Kana Backspace failed");
        expect("か", input.pending());
        press("SPACE", "Space", "か ");
        cleared();

        keys.beginModifier("ALT_RIGHT");
        press("F", "ハ", "");
        press("RIGHT_BRACKET", "゜", "");
        expect("パ", input.pending());
        press("Y", "ン", "パ");
        keys.press("SHIFT_LEFT", layout);
        press("7", "ャ", "ン");
        keys.endModifier("ALT_RIGHT", false, false);
        expect("ャ", input.finish());
        press("T", "か", "");
        expect("か", input.finish());
        cleared();
    }

    private void korean() {
        press("G", "ㅎ", "");
        press("K", "ㅏ", "");
        press("S", "ㄴ", "");
        expect("한", input.pending());
        press("R", "ㄱ", "한");
        press("M", "ㅡ", "");
        press("F", "ㄹ", "");
        expect("글", input.pending());
        press("SPACE", "Space", "글 ");
        cleared();
        keys.press("SHIFT_LEFT", layout);
        press("R", "ㄲ", "");
        press("K", "ㅏ", "");
        expect("까", input.pending());
        require(input.backspace(), "Hangul Backspace failed");
        expect("ㄲ", input.finish());
        cleared();
    }

    private void german() {
        press("EQUALS", "´", "");
        expect("´", input.pending());
        press("E", "e", "é");
        press("EQUALS", "´", "");
        keys.press("SHIFT_LEFT", layout);
        press("E", "E", "É");
        press("EQUALS", "´", "");
        press("SPACE", "Space", "´");
        press("EQUALS", "´", "");
        press("X", "x", "´x");
        press("GRAVE", "^", "");
        require(input.backspace(), "Dead key Backspace failed");
        press("O", "o", "o");
        cleared();
    }

    private void finnish() {
        press("EQUALS", "´", "´");
        press("E", "e", "e");
        press("RIGHT_BRACKET", "¨", "¨");
        keys.press("ALT_RIGHT", layout);
        press("E", "€", "€");
        cleared();
    }

    public static void main(String[] args) {
        for (boolean remote : new boolean[] { false, true }) {
            new CompositionChecks("zh", remote).pinyin(false);
            new CompositionChecks("zh-Hant", remote).pinyin(true);
            new CompositionChecks("ja", remote).japanese();
            new CompositionChecks("ko", remote).korean();
            new CompositionChecks("de", remote).german();
            new CompositionChecks("fi", remote).finnish();
        }
        System.out.println("PASS " + checked + " composition checks for Pinyin, kana, Hangul and accents");
    }
}
