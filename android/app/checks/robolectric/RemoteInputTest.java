package eu.pulzargames.remote;

import static org.junit.Assert.*;

import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Drive the Android input connection and observe exactly what would be sent to Windows. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class RemoteInputTest {
    private static final int BACKSPACE = 0x08, TAB = 0x09, ENTER = 0x0D, DELETE = 0x2E;
    private final List<String> sent = new ArrayList<>();
    private boolean focused = true, connected = true;

    private final RemoteInput.Sink sink = new RemoteInput.Sink() {
        @Override public boolean connected() { return connected; }
        @Override public void text(String value) { sent.add(value); }
        @Override public void key(int vk, boolean pressed) { sent.add(pressed ? down(vk) : up(vk)); }
    };

    private static String down(int vk) { return "down " + vk; }
    private static String up(int vk) { return "up " + vk; }

    private RemoteInput open(boolean liveTyping) {
        View view = new View(RuntimeEnvironment.getApplication()) {
            @Override public boolean hasWindowFocus() { return focused; }
        };
        return new RemoteInput(view, sink, new EditorInfo(), liveTyping);
    }

    private void expect(String... events) {
        assertEquals(List.of(events), sent);
        sent.clear();
    }

    @Test
    public void liveCompositionSendsNewCharactersImmediatelyAndCommitsOnlyOnce() {
        RemoteInput input = open(true);
        assertTrue(input.setComposingText("h", 1));
        expect("h");
        assertTrue(input.setComposingText("he", 1));
        expect("e");
        assertTrue(input.setComposingText("he", 1));
        expect();
        assertTrue(input.setComposingText("hello", 1));
        expect("llo");
        assertTrue(input.commitText("hello", 1));
        assertTrue(input.finishComposingText());
        expect();
        assertEquals("", input.getEditable().toString());
        // A separate commit with the same contents is a new word.
        assertTrue(input.commitText("hello", 1));
        expect("hello");
    }

    @Test
    public void revisionsKeepWholeCodePointsAndReplaceOnlyTheChangedSuffix() {
        RemoteInput input = open(true);
        assertTrue(input.setComposingText("ä🙂x", 1));
        expect("ä🙂x");
        // Both emoji begin with the same UTF-16 high surrogate.
        assertTrue(input.setComposingText("ä🙃", 1));
        expect(down(BACKSPACE), up(BACKSPACE), down(BACKSPACE), up(BACKSPACE), "🙃");
        assertTrue(input.setComposingText("ä🙃ni", 1));
        expect("ni");
        assertTrue(input.commitText("ä🙃你", 1));
        expect(down(BACKSPACE), up(BACKSPACE), down(BACKSPACE), up(BACKSPACE), "你");
        assertTrue(input.finishComposingText());
        expect();
    }

    @Test
    public void cancellingTheCurrentDraftLeavesEarlierCommitsAlone() {
        RemoteInput input = open(true);
        assertTrue(input.commitText("kept", 1));
        assertTrue(input.setComposingText("🙂x", 1));
        expect("kept", "🙂x");
        assertTrue(input.setComposingText("", 1));
        expect(down(BACKSPACE), up(BACKSPACE), down(BACKSPACE), up(BACKSPACE));
        assertTrue(input.finishComposingText());
        assertTrue(input.commitText("new", 1));
        expect("new");
    }

    @Test
    public void finishingAndPressingEnterDoNotReplayLiveText() {
        RemoteInput input = open(true);
        assertTrue(input.setComposingText("first", 1));
        assertTrue(input.finishComposingText());
        assertTrue(input.finishComposingText());
        expect("first");
        assertTrue(input.setComposingText("next", 1));
        assertTrue(input.performEditorAction(EditorInfo.IME_ACTION_DONE));
        assertTrue(input.finishComposingText());
        expect("next", down(ENTER), up(ENTER));
        assertTrue(input.setComposingText("last", 1));
        assertTrue(input.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)));
        expect("last", down(ENTER));
        assertTrue(input.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)));
        assertTrue(input.finishComposingText());
        expect(up(ENTER));
    }

    @Test
    public void directCommitsMapLineBreaksAndTabsToPcKeys() {
        RemoteInput input = open(true);
        assertTrue(input.commitText("Ä€\r\n中\té", 1));
        expect("Ä€", down(ENTER), up(ENTER), "中", down(TAB), up(TAB), "é");
        assertTrue(input.commitText("\n", 1));
        expect(down(ENTER), up(ENTER));
        assertTrue(input.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)));
        expect(down(0x41));
        assertTrue(input.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A)));
        expect(up(0x41));
    }

    @Test
    public void returnCommitsTheDraftWithoutErasingOrReplayingIt() {
        RemoteInput input = open(true);
        assertTrue(input.setComposingText("one", 1));
        assertTrue(input.commitText("\n", 1));
        expect("one", down(ENTER), up(ENTER));
        assertTrue(input.setComposingText("two\n", 1));
        expect("two");
        assertTrue(input.commitText("two\n", 1));
        expect(down(ENTER), up(ENTER));
        assertTrue(input.setComposingText("three\n", 1));
        assertTrue(input.performEditorAction(EditorInfo.IME_ACTION_DONE));
        expect("three", down(ENTER), up(ENTER));
        assertTrue(input.setComposingText("four\r\n", 1));
        assertTrue(input.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)));
        expect("four", down(ENTER));
        assertTrue(input.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)));
        expect(up(ENTER));
    }

    @Test
    public void editingAnUncommittedMultilineDraftDoesNotTriggerReturn() {
        RemoteInput input = open(true);
        assertTrue(input.setComposingText("line\nx", 1));
        expect("line");
        assertTrue(input.deleteSurroundingText(1, 0));
        expect();
        assertTrue(input.commitText("line\n", 1));
        expect(down(ENTER), up(ENTER));
    }

    @Test
    public void explicitActionsConsumeOnlyOneMatchingTrailingAction() {
        RemoteInput input = open(true);
        assertTrue(input.setComposingText("one\ntwo\n\n", 1));
        expect("one");
        assertTrue(input.performEditorAction(EditorInfo.IME_ACTION_DONE));
        expect(down(ENTER), up(ENTER), "two", down(ENTER), up(ENTER), down(ENTER), up(ENTER));
        assertTrue(input.setComposingText("A\t", 1));
        assertTrue(input.commitText("\t", 1));
        expect("A", down(TAB), up(TAB));
        assertTrue(input.setComposingText("B\r", 1));
        assertTrue(input.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_NUMPAD_ENTER)));
        assertTrue(input.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_NUMPAD_ENTER)));
        expect("B", down(0x10D), up(0x10D));
    }

    @Test
    public void longDraftsBoundBackspacesAndDeliverTheEntireCommit() {
        RemoteInput input = open(true);
        String prefix = "A".repeat(63) + "🙂";
        String draft = prefix + "z".repeat(2000);
        assertTrue(input.setComposingText(draft, 1));
        expect(prefix);
        assertTrue(input.setComposingText("short", 1));
        assertEquals(129, sent.size());
        for (int i = 0; i < 128; i += 2) {
            assertEquals(down(BACKSPACE), sent.get(i));
            assertEquals(up(BACKSPACE), sent.get(i + 1));
        }
        assertEquals("short", sent.get(128));
        sent.clear();
        assertTrue(input.commitText("short", 1));
        assertTrue(input.setComposingText(draft, 1));
        assertTrue(input.deleteSurroundingText(1, 0));
        expect(prefix);
        assertTrue(input.commitText("\n", 1));
        expect("z".repeat(1999), down(ENTER), up(ENTER));
        assertTrue(input.commitText(draft, 1));
        expect(draft);
    }

    @Test
    public void surroundingDeletionKeepsLiveCompositionInSync() {
        RemoteInput input = open(true);
        assertTrue(input.setComposingText("ab🙂", 1));
        expect("ab🙂");
        assertTrue(input.deleteSurroundingTextInCodePoints(1, 0));
        expect(down(BACKSPACE), up(BACKSPACE));
        assertEquals("ab", input.getEditable().toString());
        assertTrue(input.deleteSurroundingText(1, 1));
        expect(down(BACKSPACE), up(BACKSPACE), down(DELETE), up(DELETE));
        assertTrue(input.setComposingText("ax", 1));
        expect("x");
        assertTrue(input.deleteSurroundingText(3, 0));
        expect(down(BACKSPACE), up(BACKSPACE), down(BACKSPACE), up(BACKSPACE),
                down(BACKSPACE), up(BACKSPACE));
        assertTrue(input.finishComposingText());
        assertFalse(input.deleteSurroundingText(-1, 0));
        assertFalse(input.deleteSurroundingText(0, 65));
        expect();
    }

    @Test
    public void utf16DeletionCannotLeaveHalfAnEmojiOrDeleteItsNeighbor() {
        RemoteInput input = open(true);
        assertTrue(input.setComposingText("A🙂", 1));
        expect("A🙂");
        assertTrue(input.deleteSurroundingText(2, 0));
        expect(down(BACKSPACE), up(BACKSPACE));
        assertEquals("A", input.getEditable().toString());
        assertTrue(input.setComposingText("A🙂", 1));
        expect("🙂");
        assertTrue(input.deleteSurroundingText(1, 0));
        expect(down(BACKSPACE), up(BACKSPACE));
        assertEquals("A", input.getEditable().toString());
        assertTrue(input.commitText("A", 1));
        expect();
    }

    @Test
    public void commitOnlyModeKeepsRevisionsLocalUntilAccepted() {
        RemoteInput input = open(false);
        assertTrue(input.setComposingText("n", 1));
        assertTrue(input.setComposingText("nix", 1));
        assertTrue(input.deleteSurroundingText(1, 0));
        expect();
        assertTrue(input.commitText("你", 1));
        assertTrue(input.finishComposingText());
        expect("你");
        assertTrue(input.setComposingText("word", 1));
        expect();
        assertTrue(input.performEditorAction(EditorInfo.IME_ACTION_DONE));
        expect("word", down(ENTER), up(ENTER));
        assertTrue(input.setComposingText("unsent", 1));
        input.closeConnection();
        expect();
    }

    @Test
    public void staleConnectionsCannotEditTheNextWindowOrSession() {
        RemoteInput old = open(true);
        assertTrue(old.setComposingText("old", 1));
        expect("old");
        focused = false;
        assertFalse(old.setComposingText("other", 1));
        assertFalse(old.performEditorAction(EditorInfo.IME_ACTION_DONE));
        focused = true;
        connected = false;
        assertFalse(old.commitText("offline", 1));
        assertFalse(old.deleteSurroundingText(1, 1));
        assertFalse(old.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)));
        old.closeConnection();
        old.closeConnection();
        connected = true;
        assertFalse(old.finishComposingText());
        assertFalse(old.commitText("late", 1));
        expect();
        RemoteInput current = open(true);
        assertTrue(current.setComposingText("new", 1));
        expect("new");
    }
}
