package eu.pulzargames.remote;

import android.app.*;
import android.content.SharedPreferences;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.hardware.input.InputManager;
import android.os.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

public final class MainActivity extends Activity implements Link.Listener {
    Link link;
    SharedPreferences prefs;
    Controls controls;
    HardwarePad gamepad;
    AirMouse air;
    TvPanel tv;
    private GyroProfile gyroProfile;
    private boolean orientationLocked, sensorMissing, forwardGamepad, hardwareGyro;
    Options options;
    String lastStatus = "Disconnected";
    private boolean foreground, imeOpen, opening, automatic, pendingHint, virtualEnabled;
    private int imeRequest;
    private AlertDialog pairDialog;
    private static final int SCAN_PC = 101;
    private String scanned;
    private boolean returnToMenu, autoResume=true;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("controls", MODE_PRIVATE);
        link = new Link(this, this);
        controls = new Controls(this, link);
        air = new AirMouse(controls, link::connected, link::move);
        gamepad = new HardwarePad(this);
        options = new Options(this);
        tv = new TvPanel(this, prefs);
        tv.bindQuickControls(controls.tv, controls.tvQuick, link::connected, this::showTV);
        // Keep the paired PC's desktop and pairing data out of screenshots and recent tasks.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            controls.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() |
                        WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                imeVisibility(insets.isVisible(WindowInsets.Type.ime()));
                return insets;
            });
        } else {
            // Android 10 resizes the activity with adjustResize.
            controls.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                android.graphics.Rect visible = new android.graphics.Rect();
                controls.getWindowVisibleDisplayFrame(visible);
                imeVisibility(controls.getRootView().getHeight() - visible.bottom > dp(90));
            });
        }
        setContentView(controls);
        applyOptions();
        controls.menu.setOnClickListener(v -> {
            releaseInputs();
            keyboard(false);
            options.show();
        });
        controls.keyboard.setOnClickListener(v -> keyboard(!(imeOpen || opening)));
        controls.keyboard.setOnLongClickListener(v -> {
            getSystemService(InputMethodManager.class).showInputMethodPicker();
            return true;
        });
    }

    void applyOptions() {
        controls.leftHanded = prefs.getBoolean("left", false);
        controls.requestLayout();
        link.compensation(prefs.getBoolean("compensate", true));
        air.gain = prefs.getInt("gyro", 100) / 100f;
        air.point = prefs.getBoolean("point", true);
        air.loadDirections(prefs);
        virtualEnabled = prefs.getBoolean("virtualPad", false);
        gyroProfile = GyroProfiles.load(prefs).active();
        forwardGamepad = !virtualEnabled && prefs.getBoolean("gamepad", false);
        hardwareGyro = prefs.getBoolean("hardwareGyro", false);
        refreshOverlay();
        if (!prefs.getBoolean("autoIme", true)) pendingHint = false;
        RemotePad pad = controls.pad;
        pad.liveTyping = prefs.getBoolean("liveTyping", true);
        pad.scrollGain = prefs.getInt("scrollSpeed", 100) / 100f;
        pad.pointerGain = prefs.getInt("speed", 100) / 100f;
        pad.twoTap = prefs.getInt("two", 2);
        pad.threeTap = prefs.getInt("three", 3);
        pad.naturalScroll = prefs.getBoolean("scroll", true);
        pad.longPressDrag = prefs.getBoolean("drag", true);
        pad.nativePadGestures = prefs.getBoolean("precision", false);
        pad.localZoom = prefs.getBoolean("zoom", true);
        pad.previewOptions(prefs.getBoolean("touchpadPreview", false), PreviewSettings.margin(prefs));
    }

    void refreshOverlay() {
        boolean overlay = virtualEnabled && controls.pad.mode == RemotePad.Mode.PAD && link.connected();
        boolean hasProfile = gyroProfile != null && !gyroProfile.routes.isEmpty();
        boolean ready = !imeOpen && !opening && canControl();
        boolean use = overlay && hasProfile && ready;
        gamepad.configure(forwardGamepad && ready, hardwareGyro && hasProfile ? gyroProfile : null);
        GamepadMotion motion = controls.virtualPad.motion;
        boolean wasConfigured = motion.configured();
        if (!use && wasConfigured) {
            motion.stop();
            controls.air.setPressed(false);
            controls.virtualPad.reset();
        }
        controls.overlay(overlay && !imeOpen && !opening);
        if (use) {
            if (!motion.configured()) stopAir();
            if (!motion.start(gyroProfile)) {
                if (!sensorMissing) toast("No motion sensor available. Touch controls remain active.");
                sensorMissing = true;
            } else sensorMissing = false;
        }
        if (wasConfigured != motion.configured()) controls.requestLayout();
        updateMotionButton();
        // Keep the steering orientation through a menu or keyboard pause.
        boolean useProfile = overlay || (forwardGamepad && hardwareGyro && link.connected());
        boolean lock = foreground && useProfile && hasProfile && prefs.getBoolean("lockGyroOrientation",false);
        if (lock != orientationLocked) {
            orientationLocked = lock;
            setRequestedOrientation(lock ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
                    : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    void updateMotionButton() {
        GamepadMotion motion = gamepad.motion.configured() ? gamepad.motion : controls.virtualPad.motion;
        controls.buttonMotion = motion;
        controls.air.setContentDescription(!motion.configured() ? AirButton.LABEL :
                motion.holdMode() ? "Hold for gamepad motion" : "Recenter gamepad motion");
        controls.air.invalidate();
    }

    void imeVisibility(boolean visible) {
        if (imeOpen == visible) return;
        imeOpen = visible;
        opening = false;
        controls.keyboard.setSelected(visible);
        if (!visible) {
            automatic = false;
            controls.pad.invalidateEditor();
        }
        refreshOverlay();
    }

    private void keyboard(boolean show) { keyboard(show,false); }

    private void keyboard(boolean show, boolean fromHint) {
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        pendingHint = false;
        int request = ++imeRequest;
        automatic = show && fromHint;
        if (show) {
            if (!link.connected()) { controls.pad.offlineHint(); return; }
            opening = true;
            refreshOverlay(); // Release the virtual sticks before the first IME animation frame.
            controls.pad.requestFocus();
            controls.pad.post(() -> {
                if (request != imeRequest || !opening) return;
                if (!canControl()) {
                    pendingHint = fromHint && foreground && link.connected();
                    opening = false;
                    refreshOverlay();
                    return;
                }
                manager.restartInput(controls.pad);
                manager.showSoftInput(controls.pad, 0);
                if (Build.VERSION.SDK_INT >= 30 && controls.getWindowInsetsController() != null)
                    controls.getWindowInsetsController().show(WindowInsets.Type.ime());
                // Hardware keyboard policies can suppress the software IME.
                controls.postDelayed(() -> {
                    if (imeRequest == request && opening) {
                        opening = automatic = false;
                        refreshOverlay();
                    }
                },1500);
            });
        } else {
            opening = false;
            if (imeOpen && link.connected()) releaseInputs();
            manager.hideSoftInputFromWindow(controls.getWindowToken(), 0);
            controls.pad.invalidateEditor();
            refreshOverlay();
        }
    }

    private boolean canControl() {
        return foreground && hasWindowFocus() && !options.showing() && link.connected();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (foreground && tv != null && tv.volumeKey(e)) return true;
        if (canControl()) {
            if ((forwardGamepad || virtualEnabled) && gamepad.key(e)) return true;
            if (e.getDeviceId() > 0 && e.isFromSource(InputDevice.SOURCE_KEYBOARD)
                    && !e.isSystem() && RemoteInput.forward(link, e)) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        return (canControl() && gamepad.motion(e)) || super.dispatchGenericMotionEvent(e);
    }

    void stopAir() {
        controls.airButton.cancel();
    }

    private void releaseInputs() {
        stopAir();
        controls.virtualPad.motion.stop();
        controls.virtualPad.reset();
        controls.pad.cancelContacts();
        gamepad.reset();
        updateMotionButton();
        if (link.connected()) link.reset();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        if (options != null && options.showing()) controls.post(options::refreshAirDirection);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus && controls != null) releaseInputs();
        if (focus && controls != null && options != null) refreshOverlay();
        if (focus && pendingHint) controls.post(() -> { if (pendingHint) keyboardHint(true); });
    }

    void showTV() {
        releaseInputs();
        keyboard(false);
        tv.open("‹  PC");
    }

    void showPreviewSettings() { new PreviewSettings(this).show(); }
    @Override public void displayChanged() {
        if(foreground && !isDestroyed())controls.pad.displayChanged();
    }

    void scanPc() {
        startActivityForResult(new Intent(this, ScanActivity.class), SCAN_PC);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != SCAN_PC) return;
        scanned = resultCode == RESULT_OK && data != null ? data.getStringExtra(ScanActivity.RESULT_TEXT) : null;
        returnToMenu = scanned == null;
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        tv.resume();
        getSystemService(InputManager.class).registerInputDeviceListener(gamepad, null);
        if(autoResume && scanned==null && !returnToMenu) link.resumeLast();
        autoResume=false;
        if (scanned != null) {
            String result = scanned;
            scanned = null;
            try {
                link.connectQr(QrInvite.parse(result, System.currentTimeMillis()/1000));
            } catch (IllegalArgumentException ex) {
                toast(ex.getMessage());
                returnToMenu = true;
            }
        }
        if (returnToMenu) {
            returnToMenu = false;
            if (!options.showing()) options.show();
        }
    }

    @Override protected void onPause() {
        autoResume=link.connected();
        foreground = false;
        tv.pause();
        getSystemService(InputManager.class).unregisterInputDeviceListener(gamepad);
        releaseInputs();
        keyboard(false);
        dropPairing();
        link.disconnect();
        controls.pad.select(RemotePad.Mode.PAD);
        super.onPause();
    }

    @Override protected void onDestroy() {
        tv.close();
        options.dismiss();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        options.permissionResult(code, grants);
    }

    @Override public void status(String message, boolean connected) {
        if (isDestroyed()) return;
        lastStatus = message;
        controls.menu.setSelected(connected);
        controls.menu.setContentDescription("Connection and options. " + message);
        options.status(message);
        dropPairing();
        if (connected) {
            if (foreground) controls.pad.syncTouchpadPreview();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            releaseInputs();
            keyboard(false);
            if (controls.pad.mode != RemotePad.Mode.PAD) controls.pad.select(RemotePad.Mode.PAD);
            else controls.pad.syncTouchpadPreview();
        }
        refreshOverlay();
        if (foreground && !options.showing() && !tv.showing() && pairDialog == null) toast(message);
    }

    @Override public void pairing(String fingerprint, String pin) {
        if (!foreground || isDestroyed()) { link.acceptPairing(false); return; }
        dropPairing();
        options.dismiss();
        pairDialog = new AlertDialog.Builder(this)
                .setTitle("Verify this PC")
                .setMessage("Compare every group with the fingerprint on the Windows host. If any differ, cancel.\n\n"
                        + fingerprint)
                .setNegativeButton("Cancel", (d, i) -> rejectPairing())
                .setOnCancelListener(d -> rejectPairing())
                .setPositiveButton("Fingerprints match", (d, i) -> {
                    link.acceptPairing(true);
                    pairDialog = new AlertDialog.Builder(this)
                            .setTitle("Enter this PIN on Windows")
                            .setMessage(pin + "\n\nApprove only the request from this phone.")
                            .setNegativeButton("Cancel", (dialog, button) -> rejectPairing())
                            .setOnCancelListener(dialog -> rejectPairing())
                            .create();
                    pairDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                    pairDialog.show();
                }).create();
        pairDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        pairDialog.show();
    }

    @Override public void qrApproval(String address, String phoneCode) {
        if (!foreground || isDestroyed()) { link.disconnect(); return; }
        dropPairing();
        options.dismiss();
        pairDialog = new AlertDialog.Builder(this)
                .setTitle("Approve on Windows")
                .setMessage("Check that the phone code on your PC matches this one before approving.\n\n"
                        + phoneCode + "\n\nPC  " + address)
                .setNegativeButton("Cancel", (d, i) -> rejectPairing())
                .setOnCancelListener(d -> rejectPairing())
                .create();
        pairDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        pairDialog.show();
    }

    private void rejectPairing() {
        dropPairing();
        link.acceptPairing(false);
        link.disconnect();
    }

    private void dropPairing() {
        if (pairDialog != null) pairDialog.dismiss();
        pairDialog = null;
    }

    @Override public void frame(Bitmap bitmap, float x, float y, float w, float h) {
        if (foreground) controls.pad.showFrame(bitmap, x, y, w, h);
    }

    @Override public void keyboardHint(boolean show) {
        pendingHint = false;
        if (!prefs.getBoolean("autoIme", true) || !foreground || !link.connected()) return;
        if (!show) {
            if (automatic) keyboard(false);
        } else if (!imeOpen && !opening) {
            if (canControl()) keyboard(true,true);
            else pendingHint = true; // Windows can focus a field while a local dialog is still open.
        }
    }

    void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
    int dp(float units) { return Math.round(units * getResources().getDisplayMetrics().density); }
}
