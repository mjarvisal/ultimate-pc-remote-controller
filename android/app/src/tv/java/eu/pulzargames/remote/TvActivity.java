package eu.pulzargames.remote;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;

/** The TV-only launcher owns a single remote, with normal Android back navigation. */
public final class TvActivity extends Activity {
    private TvPanel remote;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        remote = new TvPanel(this, getSharedPreferences("controls", MODE_PRIVATE));
    }

    @Override protected void onResume() {
        super.onResume();
        remote.resume();
        if (!remote.showing()) remote.attach();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return remote.volumeKey(event) || super.dispatchKeyEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus && remote != null) remote.stopAim();
    }

    @Override protected void onPause() {
        remote.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        remote.close();
        super.onDestroy();
    }
}
