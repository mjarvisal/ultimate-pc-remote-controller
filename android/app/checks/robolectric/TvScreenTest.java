package eu.pulzargames.remote;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

import android.app.AlertDialog;
import android.app.Dialog;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import java.util.ArrayList;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Full-remote interactions on an unpaired phone, with no PC and no LAN traffic. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="en-rUS-w320dp-h568dp")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class TvScreenTest {
    private MainActivity activity;
    private TvClient tv;
    private TvPanel remote;
    private Dialog full;

    @Before public void setup() {
        activity = Robolectric.buildActivity(MainActivity.class).setup().windowFocusChanged(true).get();
        remote = activity.tv;
        tv = getField(remote, "client");
        tv.scanning = true; // Simulate an existing scan instead of opening an SSDP socket.
        activity.controls.tv.performClick();
        idle();
        assertTrue(remote.showing());
        full = getField(remote, "panel");
    }

    private void idle() { shadowOf(Looper.getMainLooper()).idle(); }

    private AlertDialog editor() {
        AlertDialog editor = getField(remote,"editor");
        assertTrue(editor.isShowing());
        return editor;
    }

    private void click(Dialog dialog, String label) {
        ArrayList<View> views = new ArrayList<>();
        dialog.getWindow().getDecorView().findViewsWithText(views,label,View.FIND_VIEWS_WITH_TEXT);
        for (View v : views) {
            if (v instanceof Button b && label.contentEquals(b.getText())) {
                b.performClick();
                idle();
                return;
            }
        }
        fail("Missing " + label);
    }

    @Test public void setupValidationNavigationFavoritesAndPin() {
        click(editor(), "Enter IP");
        AlertDialog manual = editor();
        manual.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        idle();
        assertTrue(manual.isShowing()); // No address.
        manual.dismiss();
        idle();

        tv.selected = new TvClient.Device("192.168.10.20",true,"Living room","");
        tv.connected = tv.pointerReady = true;
        tv.apps.put("abc","Example app");
        tv.inputs.put("HDMI_1","Input");
        callInstanceMethod(remote,"changed");
        idle();
        click(full,"Touchpad");
        click(full,"Use D-pad");
        click(full,"123");
        click(full,"More");
        click(full,"Apps");
        click(full,"☆");
        click(full,"Inputs");
        click(full,"☆");
        click(full,"Favorites");
        click(full,"★");
        click(full,"Keyboard");
        editor().dismiss();
        idle();
        click(full,"Manage TVs");
        editor().dismiss();
        idle();

        tv.connected = tv.pointerReady = false;
        tv.busy = tv.pinRequested = true;
        callInstanceMethod(remote,"changed");
        idle();
        editor().cancel();
        idle();
        assertFalse(tv.pinRequested);
        assertFalse(tv.busy);
        full.dismiss();
        idle();
        assertFalse(remote.showing());
    }

    @Test @Config(qualifiers="en-rUS-w860dp-h411dp-land")
    public void wideScreenMeasuresBothColumnsOnFirstFrame() {
        editor().dismiss();
        idle();
        LinearLayout body = getField(remote,"body");
        assertEquals(2, body.getChildCount());
        int col = body.getWidth() / 2;
        assertTrue(col > 0);
        assertEquals(col, body.getChildAt(0).getWidth());
        assertEquals(col, body.getChildAt(1).getWidth());
        View dpad = getField(remote,"dpad");
        assertTrue(dpad.getWidth() >= activity.dp(132));
        assertTrue(dpad.getWidth() < col);
        full.dismiss();
        idle();
    }
}
