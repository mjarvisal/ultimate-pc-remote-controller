package eu.pulzargames.keyboard;

import static org.junit.Assert.*;

import android.content.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en-rUS-w411dp-h860dp")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class UITest {
    static <T extends View> T find(View root, Class<T> cls, String txt) {
        if (cls.isInstance(root)
                && (txt == null
                        || root instanceof TextView
                                && ((TextView) root).getText().toString().equals(txt)))
            return cls.cast(root);
        if (root instanceof ViewGroup g)
            for (int i = 0; i < g.getChildCount(); i++) {
                T x = find(g.getChildAt(i), cls, txt);
                if (x != null) return x;
            }
        return null;
    }

    static void click(ListView list, int index) {
        list.performItemClick(list.getAdapter().getView(index, null, list), index, index);
    }

    // The IME is bottom-aligned inside its own window. Model a gesture handle
    // and a larger switcher/hide strip separately, as on the unfolded phone.
    static WindowInsets bars(int handle, int controls) {
        return new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0,0,0,handle))
                .setInsets(WindowInsets.Type.captionBar(), android.graphics.Insets.of(0,0,0,controls))
                .setInsets(WindowInsets.Type.statusBars(), android.graphics.Insets.of(0,48,0,0))
                .setInsets(WindowInsets.Type.ime(), android.graphics.Insets.of(0,0,0,512))
                .build();
    }

    private static void measure(View board) {
        board.measure(View.MeasureSpec.makeMeasureSpec(1160, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1536, View.MeasureSpec.AT_MOST));
        board.layout(0, 0, board.getMeasuredWidth(), board.getMeasuredHeight());
    }

    @Test
    @Config(sdk = 35, qualifiers = "en-rUS-w825dp-h1092dp-225dpi")
    public void gestureControlsLiftTheWholeRowWithoutShrinkingKeys() {
        var svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        var board = (LinearLayout) svc.onCreateInputView();
        svc.onStartInputView(new EditorInfo(), false);
        measure(board);
        int height = board.getHeight(), top = board.getPaddingTop();
        int keyHeight = find(board,TextView.class,"End").getHeight();
        for (int strip : new int[]{80, 80, 20, 0, 80}) {
            board.dispatchApplyWindowInsets(bars(Math.min(20,strip), strip));
            measure(board);
            assertEquals(height + strip, board.getHeight());
            assertEquals(top, board.getPaddingTop());
            for (String label : new String[]{"Home","←","↑","↓","→","End"}) {
                TextView key = find(board,TextView.class,label);
                assertEquals(keyHeight,key.getHeight());
                android.graphics.Rect rect = new android.graphics.Rect();
                key.getDrawingRect(rect);
                board.offsetDescendantRectToMyCoords(key,rect);
                assertTrue(label,rect.bottom <= board.getHeight() - strip);
            }
        }
    }

    @Test
    public void consumedInsetsOnlyReserveTheUncoveredPart() {
        var svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        var board = (KeyboardPanel) svc.onCreateInputView();
        int bottom = board.getPaddingBottom(), edge = board.getPaddingLeft();
        WindowInsets window = new WindowInsets.Builder(bars(22,80))
                .setInsets(WindowInsets.Type.displayCutout(), android.graphics.Insets.of(32,0,0,0))
                .build();
        var root = new FrameLayout(svc) {
            @Override public WindowInsets getRootWindowInsets() { return window; }
        };
        root.addView(board,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        for (int gap : new int[]{80, 22, 0, 100, 80}) {
            root.setPadding(12,0,0,gap);
            measure(root);
            // This parent consumes the entire dispatch, even if it handles only
            // part of the gap. A correction must settle in a single extra pass.
            if (!board.onPreDraw()) measure(root);
            assertTrue(board.onPreDraw());
            assertEquals(bottom + Math.max(0,80-gap),board.getPaddingBottom());
            assertEquals(edge + 20,board.getPaddingLeft());
            assertEquals(edge,board.getPaddingRight());
            assertEquals(root.getHeight()-Math.max(80,gap)-bottom,
                    board.getTop()+board.getChildAt(board.getChildCount()-1).getBottom());
        }
    }

    @Test
    public void sideNavigationAndGestureChangesSurviveModeAndPickerChanges() {
        var svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        var board = (LinearLayout) svc.onCreateInputView();
        svc.onStartInputView(new EditorInfo(),false);
        int edge = board.getPaddingLeft(), bottom = board.getPaddingBottom();
        var side = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(),android.graphics.Insets.of(0,0,92,0))
                .setInsets(WindowInsets.Type.mandatorySystemGestures(),android.graphics.Insets.of(0,0,0,24))
                .setInsets(WindowInsets.Type.tappableElement(),android.graphics.Insets.of(0,0,0,15))
                .build();
        board.dispatchApplyWindowInsets(side);
        for (String action : new String[]{"Split","123","Pad","PC","Pad","Compact"}) {
            find(board,TextView.class,action).performClick();
            measure(board);
            assertEquals(edge,board.getPaddingLeft());
            assertEquals(edge+92,board.getPaddingRight());
            assertEquals(bottom+24,board.getPaddingBottom());
            assertNotNull(find(board,TextView.class,"End"));
        }
        int height = board.getHeight();
        find(board,TextView.class,"US").performLongClick();
        measure(board);
        assertEquals(height,board.getHeight());
        board.dispatchApplyWindowInsets(bars(72,0));
        measure(board);
        assertEquals(height+48,board.getHeight());
        find(board,TextView.class,"Cancel").performClick();
        measure(board);
        assertEquals(height+48,board.getHeight());
        assertEquals(edge,board.getPaddingRight());
        assertEquals(bottom+72,board.getPaddingBottom());
    }

    @Test
    public void rawTouchTargetsMoveWithNavigationKeysAndLeaveSystemStripFree() {
        var svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        var board = (LinearLayout) svc.onCreateInputView();
        var info = new EditorInfo();
        info.privateImeOptions = "eu.pulzargames.keyboard.remote";
        svc.onStartInputView(info,false);
        find(board,TextView.class,"PC").performClick();
        find(board,TextView.class,"Raw").performClick();
        board.dispatchApplyWindowInsets(bars(24,78));
        measure(board);
        for (String text : new String[]{"Home","←","↑","↓","→","End"}) {
            TextView key = find(board,TextView.class,text);
            android.graphics.Rect r = new android.graphics.Rect();
            key.getDrawingRect(r);
            board.offsetDescendantRectToMyCoords(key,r);
            markFeedback(board);
            assertTrue(touch(board,MotionEvent.ACTION_DOWN,r.centerX(),r.centerY()));
            assertPress(board);
            assertTrue(text,key.isPressed());
            markFeedback(board);
            assertTrue(touch(board,MotionEvent.ACTION_UP,r.centerX(),r.centerY()));
            assertFalse(key.isPressed());
            assertFalse(touch(board,MotionEvent.ACTION_DOWN,r.centerX(),board.getHeight()-38));
            assertNoPress(board);
        }
    }

    private static boolean touch(View board, int action, int x, int y) {
        MotionEvent e = MotionEvent.obtain(10,10,action,x,y,0);
        try { return board.dispatchTouchEvent(e); }
        finally { e.recycle(); }
    }

    // Use a different effect as a sentinel. Robolectric records haptic
    // requests on the view, independently of any physical vibration motor.
    private static void markFeedback(View board) {
        board.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    private static void assertPress(View board) {
        assertEquals(HapticFeedbackConstants.KEYBOARD_PRESS, Shadows.shadowOf(board).lastHapticFeedbackPerformed());
    }

    private static void assertNoPress(View board) {
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, Shadows.shadowOf(board).lastHapticFeedbackPerformed());
    }

    @Test
    public void vibrationDefaultsOnAndToggleReachesAnOpenKeyboard() {
        var svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        KeyboardPreferences.of(svc).activate(KeyboardLayout.FI);
        var board = svc.onCreateInputView();
        svc.onStartInputView(new EditorInfo(),false);
        measure(board);
        var key = find(board,TextView.class,"a");
        var setup = Robolectric.buildActivity(SetupActivity.class).setup();
        Switch vibrate = find(setup.get().getWindow().getDecorView(),Switch.class,"Vibrate on keypress");
        assertTrue(vibrate.isChecked());
        assertTrue(touch(key,MotionEvent.ACTION_DOWN,5,5));
        assertPress(board);
        touch(key,MotionEvent.ACTION_CANCEL,5,5);
        vibrate.performClick();
        assertFalse(KeyboardPreferences.of(svc).vibrateOnKeypress());
        markFeedback(board);
        assertTrue(touch(key,MotionEvent.ACTION_DOWN,5,5));
        touch(key,MotionEvent.ACTION_UP,5,5);
        assertNoPress(board);
        setup.recreate();
        Switch reopened = find(setup.get().getWindow().getDecorView(),Switch.class,"Vibrate on keypress");
        assertFalse(reopened.isChecked());
        reopened.performClick();
        assertTrue(touch(key,MotionEvent.ACTION_DOWN,5,5));
        assertPress(board);
        touch(key,MotionEvent.ACTION_CANCEL,5,5);
        assertSame(KeyboardLayout.FI, KeyboardPreferences.of(svc).current());
    }

    @Test
    public void onlyFingerDownVibratesForRepeatsModifiersAndTools() {
        var svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        var board = svc.onCreateInputView();
        svc.onStartInputView(new EditorInfo(),false);
        measure(board);
        for (String label : new String[]{"←","⇧","Pad","Space"}) {
            var key = find(board, TextView.class, label);
            markFeedback(board);
            assertTrue(touch(key, MotionEvent.ACTION_DOWN, 5, 5));
            assertPress(board);
            markFeedback(board);
            touch(key,MotionEvent.ACTION_MOVE,6,6);
            if (label.equals("←")) {
                assertFalse(key.isHapticFeedbackEnabled());
                assertTrue(key.performLongClick());
            }
            touch(key,MotionEvent.ACTION_CANCEL,6,6);
            assertNoPress(board);
        }
        find(board,TextView.class,"a").performClick();
        assertNoPress(board);
    }

    @Test
    public void secondFingerOfChordHasItsOwnPulse() {
        var svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        var board = (KeyboardPanel) svc.onCreateInputView();
        svc.onStartInputView(new EditorInfo(),false);
        measure(board);
        MotionEvent.PointerProperties[] ids = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] points = new MotionEvent.PointerCoords[2];
        for (int i=0; i<2; ++i) {
            var key = find(board,TextView.class,i == 0 ? "Ctrl" : "a");
            android.graphics.Rect r = new android.graphics.Rect();
            key.getDrawingRect(r);
            board.offsetDescendantRectToMyCoords(key,r);
            ids[i] = new MotionEvent.PointerProperties();
            ids[i].id = i;
            ids[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            points[i] = new MotionEvent.PointerCoords();
            points[i].x = r.centerX();
            points[i].y = r.centerY();
            int action = i == 0 ? MotionEvent.ACTION_DOWN
                    : MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
            MotionEvent event = MotionEvent.obtain(1,1+i,action,i+1,ids,points,0,0,1,1,0,0,
                    InputDevice.SOURCE_TOUCHSCREEN,0);
            markFeedback(board);
            try { assertTrue(board.dispatchTouchEvent(event)); }
            finally { event.recycle(); }
            assertPress(board);
        }
        markFeedback(board);
        touch(board,MotionEvent.ACTION_CANCEL,0,0);
        assertNoPress(board);
    }

    @Test
    public void settingsSearchPersistsChoice() {
        var ctl = Robolectric.buildActivity(SetupActivity.class).setup();
        SetupActivity setup = ctl.get();
        var root = setup.getWindow().getDecorView();
        assertEquals("fi", KeyboardPreferences.of(setup).alternative().id);
        ((View) find(root, TextView.class, "Change").getParent()).performClick();
        Intent i = Shadows.shadowOf(setup).getNextStartedActivity();
        assertTrue(i.getBooleanExtra("chooseLayout", false));
        var child = Robolectric.buildActivity(SetupActivity.class, i).setup();
        View choices = child.get().getWindow().getDecorView();
        var search = find(choices, EditText.class, null);
        var list = find(choices, ListView.class, null);
        assertEquals(KeyboardLayout.alternatives().size(), list.getCount());
        search.setText("zzzzzzzzzzzz");
        assertEquals(0, list.getCount());
        search.setText("Shqip");
        assertTrue(list.getCount() > 0);
        search.setText("German");
        assertTrue(list.getCount() > 0);
        int index = -1;
        for (int n = 0; n < list.getCount(); n++) {
            View item = list.getAdapter().getView(n, null, list);
            if (find(item, TextView.class, "DE") != null) {
                index = n;
                break;
            }
        }
        assertTrue(index >= 0);
        click(list, index);
        assertTrue(child.get().isFinishing());
        assertEquals("de", KeyboardPreferences.of(setup).alternative().id);
        ctl.pause().resume();
        assertNotNull(find(root, TextView.class, KeyboardPreferences.of(setup).alternative().name));
    }

    @Test
    public void keyboardPickerRetainsAlternateAcrossInputSessions() {
        PcKeyboardService svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        KeyboardPreferences.of(svc).activate(KeyboardLayout.US);
        View board = svc.onCreateInputView();
        svc.onStartInputView(new EditorInfo(), false);
        find(board, TextView.class, "US").performClick();
        assertSame(KeyboardLayout.FI, KeyboardPreferences.of(svc).current());
        find(board, TextView.class, KeyboardPreferences.of(svc).alternative().badge)
                .performLongClick();
        ListView list = find(board, ListView.class, null);
        assertNotNull(list);
        int index = KeyboardLayout.alternatives().indexOf(KeyboardLayout.alternative("de"));
        click(list, index);
        assertEquals("de", KeyboardPreferences.of(svc).alternative().id);
        assertEquals("de", KeyboardPreferences.of(svc).current().id);
        assertNotNull(find(board, TextView.class, "DE"));
        find(board, TextView.class, "DE").performClick();
        assertNotNull(find(board, TextView.class, "US"));
        assertSame(KeyboardLayout.US, KeyboardPreferences.of(svc).current());
        svc.onFinishInputView(true);
        svc.onStartInputView(new EditorInfo(), false);
        find(board, TextView.class, "US").performClick();
        assertNotNull(find(board, TextView.class, "DE"));
    }

    private static final class Typing {
        final SetupActivity host = Robolectric.buildActivity(SetupActivity.class).setup().get();
        final PcKeyboardService svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        final EditText editor = new EditText(host);
        final EditorInfo info = new EditorInfo();
        final View board = svc.onCreateInputView();
        final java.util.Map<String, TextView> keys =
                org.robolectric.util.ReflectionHelpers.getField(svc, "buttons");

        Typing() {
            host.setContentView(board);
            org.robolectric.util.ReflectionHelpers.setField(
                    svc, "mStartedInputConnection", editor.onCreateInputConnection(info));
        }

        void open(String locale, String mode) {
            KeyboardPreferences.of(svc).activate(KeyboardLayout.byId(locale));
            svc.onStartInputView(info, false);
            tool(mode);
            measure(board);
        }

        void tool(String label) { find(board, TextView.class, label).performClick(); }
        void tap(String id) { assertTrue(id, keys.get(id).performClick()); }
        String label(String id) { return keys.get(id).getText().toString(); }
        String result() { return editor.getText().toString(); }
    }

    @Test
    public void finnishNumbersAndPunctuationCommitAboveTheLetterRows() {
        Typing ime = new Typing();
        for (String mode : new String[] {"Compact", "Split", "PC"}) {
            ime.open("fi", mode);
            View digits = (View) ime.keys.get("1").getParent();
            View letters = (View) ime.keys.get("Q").getParent();
            assertEquals(mode, digits.getBottom(), letters.getTop());
            assertTrue(mode, digits.getHeight() > 0);
            ime.tap("1");
            ime.tap("SHIFT_LEFT");
            assertEquals("!", ime.label("1"));
            ime.tap("1");
            ime.tap("ALT_RIGHT");
            assertEquals("@", ime.label("2"));
            ime.tap("2");
            if (mode.equals("PC")) {
                assertFalse(ime.keys.containsKey("?"));
                ime.tap("SHIFT_LEFT");
                assertEquals("?", ime.label("MINUS"));
                ime.tap("MINUS");
            } else {
                ime.tap("?");
            }
            assertEquals(mode, "1!@?", ime.result());
            ime.editor.setText("");
        }
    }

    @Test
    public void localizedNumbersKeepTheirPrimaryTextAndOfferDigitsOnHold() {
        Typing ime = new Typing();
        ime.open("fr", "Compact");
        assertTrue(ime.label("2").startsWith("é"));
        assertTrue(ime.label("2").endsWith("2"));
        ime.tap("2");
        ime.tap("SHIFT_LEFT");
        assertEquals("2", ime.label("2"));
        ime.tap("2");
        assertTrue(ime.keys.get("2").performLongClick());
        assertEquals("é22", ime.result());
        ime.open("ja", "Split");
        assertTrue(ime.label("1").startsWith("ぬ"));
        assertTrue(ime.keys.get("1").performLongClick());
        ime.tap("!");
        ime.tap("?");
        assertEquals("é221!?", ime.result());
    }

    @Test
    public void modifiersCarryAcrossSymbolAndPadToggles() {
        Typing ime = new Typing();
        ime.open("pl-extended", "Split");
        ime.tap("SHIFT_LEFT");
        ime.tap("ALT_RIGHT");
        ime.tap("A");
        assertEquals("Ą", ime.result());
        ime.tap("SHIFT_LEFT");
        ime.tool("123");
        assertEquals("!", ime.label("1"));
        ime.tap("1");
        ime.tool("Pad");
        ime.tap("?");
        ime.tap("SHIFT_LEFT");
        ime.tool("Pad");
        assertEquals("!", ime.label("1"));
        ime.tap("1");
        assertEquals("Ą!?!", ime.result());
    }

    @Test
    public void modifiersAndCandidateCommitVisibleText() {
        var host = Robolectric.buildActivity(SetupActivity.class).setup().get();
        PcKeyboardService svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        KeyboardPreferences.of(svc).activate(KeyboardLayout.FI);
        var editor = new EditText(host);
        var info = new EditorInfo();
        // Attach a live EditText to the IME without a hardware or emulator session.
        org.robolectric.util.ReflectionHelpers.setField(
                svc, "mStartedInputConnection", editor.onCreateInputConnection(info));
        View board = svc.onCreateInputView();
        host.setContentView(board);
        svc.onStartInputView(info, false);
        find(board, TextView.class, "PC").performClick();
        find(board, TextView.class, "AltGr").performClick();
        find(board, TextView.class, "€").performClick();
        assertEquals("€", editor.getText().toString());
        find(board, TextView.class, "⇧").performClick();
        find(board, TextView.class, "Ä").performClick();
        assertEquals("€Ä", editor.getText().toString());
        find(board, TextView.class, "FI").performLongClick();
        var list = find(board, ListView.class, null);
        click(list, KeyboardLayout.alternatives().indexOf(KeyboardLayout.alternative("zh")));
        find(board, TextView.class, "n").performClick();
        find(board, TextView.class, "i").performClick();
        assertEquals("€Ä", editor.getText().toString());
        TextView candidate = find(board, TextView.class, "你");
        markFeedback(board);
        assertTrue(touch(candidate,MotionEvent.ACTION_DOWN,1,1));
        assertPress(board);
        touch(candidate,MotionEvent.ACTION_CANCEL,1,1);
        candidate.performClick();
        assertEquals("€Ä你", editor.getText().toString());
    }

    @Test
    public void remoteSwitchAndCancel() {
        PcKeyboardService svc = Robolectric.buildService(PcKeyboardService.class).create().get();
        KeyboardPreferences prefs = KeyboardPreferences.of(svc);
        prefs.activate(KeyboardLayout.byId("de"));
        EditorInfo info = new EditorInfo();
        info.privateImeOptions = "eu.pulzargames.keyboard.remote";
        View board = svc.onCreateInputView();
        svc.onStartInputView(info, false);
        find(board, TextView.class, "PC").performClick();
        assertNotNull(find(board, TextView.class, "Raw"));
        find(board, TextView.class, "AltGr").performClick();
        assertNotNull(find(board, TextView.class, "@"));
        find(board, TextView.class, "DE").performLongClick();
        find(board, TextView.class, "Cancel").performClick();
        assertEquals("de", prefs.current().id);
        assertNotNull(find(board, TextView.class, "q"));
        find(board, TextView.class, "DE").performLongClick();
        var list = find(board, ListView.class, null);
        click(list, KeyboardLayout.alternatives().indexOf(KeyboardLayout.byId("sq")));
        assertNotNull(find(board, TextView.class, "ë"));
        assertNotNull(find(board, TextView.class, "ç"));
        find(board, TextView.class, "SQ").performClick();
        assertNotNull(find(board, TextView.class, "US"));
        find(board, TextView.class, "US").performClick();
        assertEquals("sq", prefs.current().id);
        assertNotNull(find(board, TextView.class, "SQ"));
        assertNotNull(find(board, TextView.class, "Raw"));
    }
}
