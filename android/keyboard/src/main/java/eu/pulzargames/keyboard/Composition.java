package eu.pulzargames.keyboard;

/** Per-editor preedit. A Windows text commit cannot be revised, so incomplete
 * syllables and accents stay on the phone until the next boundary or selection. */
final class Composition {
    private final KeyboardLayout layout;
    private final EastAsian syllable;
    private String pending = "";

    Composition(KeyboardLayout layout) {
        this.layout = layout;
        syllable = layout.hangul || layout.kana ? new EastAsian(layout.id) : null;
    }

    String pending() { return syllable == null ? pending : syllable.pending(); }

    String finish() {
        if (syllable != null) return syllable.finish();
        String result = pending;
        pending = "";
        return result;
    }

    boolean backspace() {
        if (syllable != null) return syllable.backspace();
        if (pending.isEmpty()) return false;
        pending = pending.substring(0,pending.offsetByCodePoints(pending.length(),-1));
        return true;
    }

    String candidates() {
        if (!layout.chinese || pending.isEmpty()) return "";
        return Pinyin.candidates(pending,layout.id.equals("zh-Hant"));
    }

    String choose(String candidate) {
        if (candidate == null || candidate.codePointCount(0,candidate.length()) != 1
                || (candidate.length() == 1 && Character.isSurrogate(candidate.charAt(0)))
                || !candidates().contains(candidate)) return "";
        pending = "";
        return candidate;
    }

    String feed(String glyph) {
        if (syllable != null) return syllable.feed(glyph);
        if (layout.chinese) {
            if (glyph.equals(" ") && !pending.isEmpty()) {
                String chars = candidates();
                if (!chars.isEmpty()) return choose(chars.substring(0,chars.offsetByCodePoints(0,1)));
            }
            if (glyph.length()==1 && glyph.charAt(0)>='a' && glyph.charAt(0)<='z') {
                String previous = pending.length()==6 ? finish() : "";
                pending += glyph;
                return previous;
            }
            return finish()+glyph;
        }
        if (!pending.isEmpty()) return layout.combined(finish(),glyph);
        if (layout.dead(glyph)) {
            pending = glyph;
            return "";
        }
        return glyph;
    }
}
