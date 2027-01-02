package eu.pulzargames.remote;

import android.app.AlertDialog;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en-rUS-w360dp-h780dp")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class PreviewTabTest {
    private static <T extends View> T find(View root, Class<T> type, String label) {
        if (type.isInstance(root) && (root instanceof TextView text
                ? text.getText().toString().equals(label)
                : String.valueOf(root.getContentDescription()).startsWith(label))) return type.cast(root);
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                T match = find(group.getChildAt(i), type, label);
                if (match != null) return match;
            }
        }
        return null;
    }

    @Test public void inlineControlsPersistAndShortcutOpensSameTab() {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            a.controls.menu.performClick();
            AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
            View root = menu.getWindow().getDecorView();
            find(root, Button.class, "Windows preview").performClick();
            assertSame(menu, ShadowAlertDialog.getLatestAlertDialog());
            assertNull(find(root, Button.class, "Screen preview, FPS and margins"));
            Switch touch = find(root, Switch.class, "Show preview on touchpad");
            assertTrue(touch.isShown());
            touch.performClick();
            find(root, SeekBar.class, "Preview margin").setProgress(8);
            find(root, SeekBar.class, "Frame rate limit").setProgress(24);
            find(root, SeekBar.class, "Resolution limit").setProgress(5);
            find(root, RadioButton.class, "HEVC if allowed").performClick();
            find(root, SeekBar.class, "Bandwidth target").setProgress(12);
            find(root, Switch.class, "Adapt to slower connections").performClick();

            find(root, Button.class, "Connections").performClick();
            assertFalse(touch.isShown());
            find(root, Button.class, "Windows preview").performClick();
            assertTrue(touch.isChecked());
            menu.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(menu.isShowing());
            assertTrue(a.prefs.getBoolean("touchpadPreview", false));
            assertEquals(8, PreviewSettings.margin(a.prefs));
            PreviewRate rate = PreviewRate.rate(a.prefs);
            assertEquals(24, rate.fps);
            assertEquals(1920, rate.edge);
            assertEquals(2, rate.codec);
            assertEquals(6000, rate.kbps);
            assertFalse(rate.adaptive);

            a.showPreviewSettings();
            AlertDialog shortcut = ShadowAlertDialog.getLatestAlertDialog();
            View again = shortcut.getWindow().getDecorView();
            assertTrue(find(again, Switch.class, "Show preview on touchpad").isShown());
            assertTrue(find(again, RadioButton.class, "HEVC if allowed").isChecked());
            assertEquals("Done", shortcut.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
            find(again, Button.class, "Reset preview settings").performClick();
            shortcut.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(a.prefs.getBoolean("touchpadPreview", true));
            assertEquals(5, PreviewSettings.margin(a.prefs));
            rate = PreviewRate.rate(a.prefs);
            assertEquals(10, rate.fps);
            assertEquals(1280, rate.edge);
            assertEquals(1, rate.codec);
            assertEquals(4000, rate.kbps);
            assertTrue(rate.adaptive);
        }
    }
}
