package eu.pulzargames.remote;

import android.text.Editable;
import android.text.InputType;
import android.text.Selection;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;

import static android.view.KeyEvent.*;

/**
 * The IME sees only a disposable local pre-edit buffer, never the PC field contents.
 * Mirror just the changed suffix of the current draft. Never read or cache the PC document.
 */
final class RemoteInput extends BaseInputConnection {
    // Keep a full draft replacement within the same Backspace budget as an explicit deletion.
    private static final int MAX_EDIT = 64;
    private final View view;
    interface Sink {
        boolean connected();
        void key(int vk, boolean down);
        void text(String value);
    }
    private final Sink link;
    private final boolean liveTyping;
    private String mirrored = "";
    private boolean closed;

    RemoteInput(View view, Sink link, EditorInfo out, boolean liveTyping) {
        super(view, true);
        this.view = view;
        this.link = link;
        this.liveTyping = liveTyping;
        out.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
        out.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_ACTION_NONE;
        out.privateImeOptions = "eu.pulzargames.keyboard.remote";
        out.initialSelStart = out.initialSelEnd = 0;
    }

    private boolean live() { return !closed && link.connected() && view.hasWindowFocus(); }

    boolean hasLiveDraft() { return !mirrored.isEmpty(); }

    private void changed() {
        Editable e = getEditable();
        view.getContext().getSystemService(InputMethodManager.class).updateSelection(view,
                Selection.getSelectionStart(e), Selection.getSelectionEnd(e),
                getComposingSpanStart(e), getComposingSpanEnd(e));
    }

    private void clearBuffer() {
        Editable e = getEditable();
        removeComposingSpans(e);
        e.clear();
        mirrored = "";
        Selection.setSelection(e, 0);
    }

    @Override public boolean setComposingText(CharSequence text, int cursor) {
        if (!live()) return false;
        boolean ok = super.setComposingText(text, cursor);
        if (ok) preview();
        changed();
        return ok;
    }

    private void preview() {
        if (!liveTyping) return;
        // Keep actions and the rest of long drafts local until the IME commits them.
        Editable draft = getEditable();
        int end = 0;
        for (int i = 0; i < MAX_EDIT && end < draft.length(); i++) {
            int cp = Character.codePointAt(draft, end);
            if (cp == '\n' || cp == '\r' || cp == '\t') break;
            end += Character.charCount(cp);
        }
        mirror(TextUtils.substring(draft, 0, end));
    }

    @Override public boolean commitText(CharSequence text, int cursor) {
        if (!live()) return false;
        // Some keyboards send the action alone after a composing word.
        String value = text.toString();
        switch (value) {
            case "\n", "\r", "\r\n" -> {
                finishBefore(KEYCODE_ENTER);
                tap(0x0D);
            }
            case "\t" -> {
                finishBefore(KEYCODE_TAB);
                tap(0x09);
            }
            default -> commit(value);
        }
        return true;
    }

    private void commit(String value) {
        if (liveTyping) mirror(value);
        else send(value);
        clearBuffer();
        changed();
    }

    private void finishBefore(int key) {
        if (getEditable().length() == 0) return;
        String value = getEditable().toString();
        // The upcoming key supplies one trailing action. Preserve interior line breaks.
        if (key == KEYCODE_ENTER || key == KEYCODE_NUMPAD_ENTER) {
            if (value.endsWith("\r\n")) value = value.substring(0, value.length() - 2);
            else if (value.endsWith("\n") || value.endsWith("\r"))
                value = value.substring(0, value.length() - 1);
        } else if (key == KEYCODE_TAB && value.endsWith("\t")) {
            value = value.substring(0, value.length() - 1);
        }
        commit(value);
    }

    private void mirror(String next) {
        if (mirrored.equals(next)) return;
        int split = 0;
        // Never split a surrogate pair when a suggestion changes an emoji.
        while (split < mirrored.length() && split < next.length()) {
            int cp = mirrored.codePointAt(split);
            if (cp != next.codePointAt(split)) break;
            split += Character.charCount(cp);
        }
        int erase = mirrored.codePointCount(split, mirrored.length());
        for (int i=0; i<erase; i++) tap(0x08);
        if (next.length() > split) send(next.substring(split));
        mirrored = next;
    }

    private void send(String value) {
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\n' && c != '\r' && c != '\t') continue;
            if (i > start) link.text(value.substring(start, i));
            tap(c == '\t' ? 0x09 : 0x0D);
            if (c == '\r' && i + 1 < value.length() && value.charAt(i + 1) == '\n') i++;
            start = i + 1;
        }
        if (start < value.length()) link.text(value.substring(start));
    }

    @Override public boolean finishComposingText() {
        if (!live()) return false;
        if (getEditable().length() == 0) return super.finishComposingText();
        commit(getEditable().toString());
        return true;
    }

    @Override public void closeConnection() {
        if (closed) return;
        closed = true;
        clearBuffer();
        super.closeConnection();
    }

    private void tap(int vk) {
        link.key(vk, true);
        link.key(vk, false);
    }

    @Override public boolean performEditorAction(int actionCode) {
        if (!live()) return false;
        finishBefore(KEYCODE_ENTER);
        tap(0x0D);
        return true;
    }

    @Override public boolean deleteSurroundingTextInCodePoints(int before, int after) {
        return delete(before,after,true);
    }

    @Override public boolean deleteSurroundingText(int before, int after) {
        return delete(before,after,false);
    }

    private boolean delete(int before, int after, boolean codePoints) {
        if (!live() || before < 0 || after < 0 || before > MAX_EDIT || after > MAX_EDIT) return false;
        Editable e = getEditable();
        int n = Math.min(before, codePoints ? Character.codePointCount(e, 0, e.length()) : e.length());
        if (n > 0) {
            int start = codePoints ? Character.offsetByCodePoints(e,e.length(),-n) : e.length()-n;
            if (start>0 && Character.isLowSurrogate(e.charAt(start)) && Character.isHighSurrogate(e.charAt(start-1)))
                start--;
            e.delete(start,e.length());
            Selection.setSelection(e,e.length());
            preview();
            changed();
        }
        for (int i = n; i < before; i++) tap(0x08);
        for (int i = 0; i < after; i++) tap(0x2E);
        return true;
    }

    @Override public boolean sendKeyEvent(KeyEvent event) {
        if (!live()) return false;
        if (event.getAction() == ACTION_MULTIPLE && event.getCharacters() != null)
            return commitText(event.getCharacters(), 1);
        if (event.getAction() == ACTION_DOWN) finishBefore(event.getKeyCode());
        return forward(link, event);
    }

    static boolean forward(Sink link, KeyEvent event) {
        int vk = virtualKey(event.getKeyCode(), event.getScanCode());
        if (vk == 0 || (event.getAction() != ACTION_DOWN && event.getAction() != ACTION_UP))
            return false;
        link.key(vk, event.getAction() == ACTION_DOWN);
        return true;
    }

    // Linux KEY_102ND identifies the extra ISO key beside left Shift.
    static int virtualKey(int key, int scanCode) {
        if (key == KEYCODE_BACKSLASH) {
            if (scanCode == 86) return 0xE2;
            if (scanCode == 0x10C1) return 0xC1; // Brazilian ABNT_C1
            if (scanCode == 0x10DF) return 0xDF; // VK_OEM_8
        }
        return virtualKey(key);
    }

    // KEYCODE_NUMPAD_ENTER uses the wire's explicit extended-Return variant.
    static int virtualKey(int key) {
        if (key >= KEYCODE_A && key <= KEYCODE_Z) return 0x41 + key - KEYCODE_A;
        if (key >= KEYCODE_0 && key <= KEYCODE_9) return 0x30 + key - KEYCODE_0;
        if (key >= KEYCODE_F1 && key <= KEYCODE_F12) return 0x70 + key - KEYCODE_F1;
        if (key >= KEYCODE_NUMPAD_0 && key <= KEYCODE_NUMPAD_9) return 0x60 + key - KEYCODE_NUMPAD_0;
        return switch (key) {
            case KEYCODE_DEL -> 0x08;
            case KEYCODE_TAB -> 0x09;
            case KEYCODE_ENTER -> 0x0D;
            case KEYCODE_BREAK -> 0x13;
            case KEYCODE_CAPS_LOCK -> 0x14;
            case KEYCODE_ESCAPE -> 0x1B;
            case KEYCODE_SPACE -> 0x20;
            case KEYCODE_PAGE_UP -> 0x21;
            case KEYCODE_PAGE_DOWN -> 0x22;
            case KEYCODE_MOVE_HOME -> 0x24;
            case KEYCODE_MOVE_END -> 0x23;
            case KEYCODE_DPAD_LEFT -> 0x25;
            case KEYCODE_DPAD_UP -> 0x26;
            case KEYCODE_DPAD_RIGHT -> 0x27;
            case KEYCODE_DPAD_DOWN -> 0x28;
            case KEYCODE_SYSRQ -> 0x2C;
            case KEYCODE_INSERT -> 0x2D;
            case KEYCODE_FORWARD_DEL -> 0x2E;
            case KEYCODE_META_LEFT -> 0x5B;
            case KEYCODE_META_RIGHT -> 0x5C;
            case KEYCODE_MENU -> 0x5D;
            case KEYCODE_NUMPAD_MULTIPLY -> 0x6A;
            case KEYCODE_NUMPAD_ADD -> 0x6B;
            case KEYCODE_NUMPAD_COMMA -> 0x6C;
            case KEYCODE_NUMPAD_SUBTRACT -> 0x6D;
            case KEYCODE_NUMPAD_DOT -> 0x6E;
            case KEYCODE_NUMPAD_DIVIDE -> 0x6F;
            case KEYCODE_NUM_LOCK -> 0x90;
            case KEYCODE_SCROLL_LOCK -> 0x91;
            case KEYCODE_SHIFT_LEFT -> 0xA0;
            case KEYCODE_SHIFT_RIGHT -> 0xA1;
            case KEYCODE_CTRL_LEFT -> 0xA2;
            case KEYCODE_CTRL_RIGHT -> 0xA3;
            case KEYCODE_ALT_LEFT -> 0xA4;
            case KEYCODE_ALT_RIGHT -> 0xA5;
            case KEYCODE_VOLUME_MUTE -> 0xAD;
            case KEYCODE_VOLUME_DOWN -> 0xAE;
            case KEYCODE_VOLUME_UP -> 0xAF;
            case KEYCODE_MEDIA_NEXT -> 0xB0;
            case KEYCODE_MEDIA_PREVIOUS -> 0xB1;
            case KEYCODE_MEDIA_STOP -> 0xB2;
            case KEYCODE_MEDIA_PLAY_PAUSE -> 0xB3;
            case KEYCODE_SEMICOLON -> 0xBA;
            case KEYCODE_EQUALS, KEYCODE_NUMPAD_EQUALS -> 0xBB;
            case KEYCODE_COMMA -> 0xBC;
            case KEYCODE_MINUS -> 0xBD;
            case KEYCODE_PERIOD -> 0xBE;
            case KEYCODE_SLASH -> 0xBF;
            case KEYCODE_GRAVE -> 0xC0;
            case KEYCODE_LEFT_BRACKET -> 0xDB;
            case KEYCODE_BACKSLASH -> 0xDC;
            case KEYCODE_RIGHT_BRACKET -> 0xDD;
            case KEYCODE_APOSTROPHE -> 0xDE;
            case KEYCODE_NUMPAD_ENTER -> 0x10D;
            default -> 0;
        };
    }
}
