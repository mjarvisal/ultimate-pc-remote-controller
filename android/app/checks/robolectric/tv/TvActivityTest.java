package eu.pulzargames.remote;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getField;

import android.app.AlertDialog;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="en-rUS-w320dp-h568dp")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class TvActivityTest {
    @Test public void launchesIntoTvAndRestoresTheSameSurfaceOnResume() throws Exception {
        var controller = Robolectric.buildActivity(TvActivity.class).create();
        TvActivity activity = controller.get();
        TvPanel remote = getField(activity, "remote");
        TvClient client = getField(remote, "client");
        client.scanning = true; // Suppress real SSDP traffic on first launch.
        controller.start().resume().visible();
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals("eu.pulzargames.remote.tv", activity.getPackageName());
        PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(),
                PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES | PackageManager.GET_PERMISSIONS);
        assertEquals(1, info.activities.length);
        assertEquals(TvActivity.class.getName(), info.activities[0].name);
        assertTrue(info.services == null || info.services.length == 0);
        assertFalse(Arrays.asList(info.requestedPermissions).contains("android.permission.CAMERA"));
        assertFalse(Arrays.stream(info.requestedPermissions).anyMatch(p -> p.contains("BLUETOOTH")));

        AlertDialog chooser = getField(remote, "editor");
        assertTrue(chooser.isShowing());
        chooser.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(remote.showing());
        View root = activity.findViewById(android.R.id.content);
        ArrayList<View> matches = new ArrayList<>();
        root.findViewsWithText(matches, "PC", View.FIND_VIEWS_WITH_TEXT);
        assertTrue(matches.isEmpty());
        root.findViewsWithText(matches, "Manage TVs", View.FIND_VIEWS_WITH_TEXT);
        assertEquals(1, matches.size());

        client.connected = true;
        activity.getSharedPreferences("controls", 0).edit().putBoolean("tvVolumeKeys", true).apply();
        assertTrue(activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP)));
        controller.pause();
        assertFalse(client.connected);
        assertFalse(client.scanning);
        controller.resume();
        assertSame(root, activity.findViewById(android.R.id.content));
        assertTrue(matches.get(0).isAttachedToWindow());
        controller.pause().stop().destroy();
        assertFalse(remote.showing());
    }
}
