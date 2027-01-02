package eu.pulzargames.remote;

import android.Manifest;
import android.app.AlertDialog;
import android.bluetooth.*;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

final class Options {
    private static final int PICK_PRIMARY = 71, PICK_SECONDARY = 72;
    private static final int DEFAULT_PORT = 47381;
    private static final int MINT = 0xFF93E7D6;
    private final MainActivity a;
    private final SharedPreferences prefs;
    private AlertDialog sheet, percentEditor;
    private GyroEditor gyroEditor;
    private LinearLayout body;
    private EditText host, port;
    private TextView status, route;
    private TextView airDirection;
    private Button airPanel;
    private final EnumMap<AirMouse.Direction, Switch> directions = new EnumMap<>(AirMouse.Direction.class);
    private static final String[] PANELS = {"Automatic", "Cover screen", "Inner screen"};
    private String secondary;
    private boolean connectedAtOpen;

    Options(MainActivity activity) {
        a = activity;
        prefs = a.prefs;
    }

    boolean showing() { return sheet != null && sheet.isShowing(); }
    void dismiss() {
        if (gyroEditor != null) gyroEditor.dismiss();
        if (percentEditor != null) percentEditor.dismiss();
        if (sheet != null) sheet.dismiss();
    }
    void status(String message) {
        if (!showing()) return;
        // A timeout or completed handshake can change the available controls under an open sheet.
        if (connectedAtOpen != a.link.connected()) {
            dismiss();
            return;
        }
        status.setText(message);
    }

    private LinearLayout tabs;
    private HorizontalScrollView strip;
    private FrameLayout pages;
    private int selected;

    private void page(String name) {
        int index = tabs.getChildCount();
        Button tab = new Button(a, null, android.R.attr.borderlessButtonStyle);
        tab.setAllCaps(false);
        tab.setText(name);
        tab.setMinHeight(a.dp(48));
        tab.setPadding(a.dp(14), 0, a.dp(14), 0);
        tab.setOnClickListener(v -> selectPage(index));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(a.dp(6));
        tabs.addView(tab, lp);
        ScrollView scroll = new ScrollView(a);
        scroll.setVisibility(View.GONE);
        body = new LinearLayout(a);
        body.setPadding(a.dp(20), a.dp(4), a.dp(20), a.dp(12));
        body.setOrientation(LinearLayout.VERTICAL);
        body.setFocusableInTouchMode(true);
        scroll.addView(body);
        pages.addView(scroll);
    }

    private void selectPage(int index) {
        selected = index;
        for (int i = 0; i < tabs.getChildCount(); i++) {
            boolean active = i == index;
            Button tab = (Button) tabs.getChildAt(i);
            tab.setSelected(active);
            tab.setTextColor(active ? 0xFF0C2522 : MINT);
            tab.setBackground(buttonBackground(active));
            pages.getChildAt(i).setVisibility(active ? View.VISIBLE : View.GONE);
        }
        View current = tabs.getChildAt(index);
        strip.post(() -> strip.smoothScrollTo(current.getLeft() -
                (strip.getWidth() - current.getWidth()) / 2, 0));
        if (showing()) {
            a.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(strip.getWindowToken(), 0);
            sheet.getButton(AlertDialog.BUTTON_POSITIVE).setText(
                    index == 0 && !connectedAtOpen ? "Connect" : "Done");
            sheet.getButton(AlertDialog.BUTTON_NEGATIVE).setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        }
    }

    private SeekBar delaySlider(int max) {
        SeekBar bar = new SeekBar(a);
        bar.setMax(max / AirTiming.STEP);
        bar.setKeyProgressIncrement(1);
        bar.setMinimumHeight(a.dp(48));
        bar.setProgressTintList(ColorStateList.valueOf(MINT));
        bar.setThumbTintList(ColorStateList.valueOf(MINT));
        body.addView(bar);
        return bar;
    }

    private void timingControls() {
        heading("Air mouse button");
        TextView aimLabel = note("");
        SeekBar aim = delaySlider(AirTiming.MAX_AIM);
        TextView moveLabel = note("");
        SeekBar move = delaySlider(AirTiming.MAX_MOVE);
        TextView help = note("");
        class TimingListener implements SeekBar.OnSeekBarChangeListener {
            void render(AirTiming t, boolean save) {
                aim.setProgress(t.aim / AirTiming.STEP);
                move.setMin(t.aim / AirTiming.STEP);
                move.setProgress(t.move / AirTiming.STEP);
                aimLabel.setText("Start gyro aiming  ·  " + t.aim + " ms");
                moveLabel.setText("Allow repositioning  ·  " + t.move + " ms");
                aim.setContentDescription(aimLabel.getText());
                move.setContentDescription(moveLabel.getText());
                help.setText((t.aim == 0 ? "Instant aim disables tap-to-click. Tap the touchpad to click."
                        : "Release before aiming to left-click. Pointer movement pauses for the full aim delay.")
                        + " Both delays start at touch-down. Slide after the second delay and lift to save the position.");
                if (save) prefs.edit().putInt(AirTiming.AIM, t.aim).putInt(AirTiming.MOVE, t.move).apply();
            }
            public void onProgressChanged(SeekBar bar, int n, boolean user) {
                if (user) render(new AirTiming(aim.getProgress() * AirTiming.STEP,
                        move.getProgress() * AirTiming.STEP), true);
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        }
        TimingListener listener = new TimingListener();
        listener.render(AirButton.readTiming(prefs), false);
        aim.setOnSeekBarChangeListener(listener);
        move.setOnSeekBarChangeListener(listener);
        action("Reset both delays", () -> listener.render(
                new AirTiming(AirTiming.DEFAULT_AIM, AirTiming.DEFAULT_MOVE), true));
    }

    void show() { show(false); }

    void show(boolean openPreview) {
        connectedAtOpen = a.link.connected();
        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        strip = new HorizontalScrollView(a);
        tabs = new LinearLayout(a);
        tabs.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        strip.addView(tabs);
        panel.addView(strip, -1, -2);
        pages = new FrameLayout(a);
        panel.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));

        page("Connections");
        heading("Connection");
        status = note(a.lastStatus);
        status.setTextColor(MINT);
        var saved=a.link.servers();
        if(!saved.isEmpty()){
            heading("Paired servers");
            for(String key:saved){
                String label=key.replace("#","  ·  ")+(key.equals(a.link.lastServer())?"  ·  Last connected":"");
                action(label,()->{
                    a.controls.pad.select(RemotePad.Mode.PAD);
                    dismiss();
                    a.link.saved(key,1);
                });
            }
            if(!connectedAtOpen)action("Stop connection attempts",()->a.link.disconnect());
        }
        if (!connectedAtOpen) {
            Button scan = action("Scan PC QR code", () -> { dismiss(); a.scanPc(); });
            scan.setBackground(buttonBackground(true));
            scan.setTextColor(0xFF0C2522);
            scan.setTypeface(Typeface.DEFAULT_BOLD);
            scan.setGravity(Gravity.CENTER);
            note("On Windows, start listening and select Pair with QR. Scan the code here within 90 seconds.");
            heading("Manual connection");
            note("For first-time manual pairing, choose Pair with PIN on Windows. Verify the fingerprint and enter the phone’s PIN on the PC.");
            host = field("PC address or DNS name", prefs.getString("host", ""), false);
            port = field("TCP port", Integer.toString(prefs.getInt("port", DEFAULT_PORT)), true);
            secondary = prefs.getString("secondary", "");
            action("Use a paired Bluetooth PC", () -> bluetooth(PICK_PRIMARY));
            action("Add a Bluetooth backup", () -> bluetooth(PICK_SECONDARY));
            route = note("");
            updateRoute();
            action("Forget PC identity…", this::forget);
        } else {
            note(prefs.getString("host", ""));
            heading("Control mode");
            action("Touchpad", () -> switchMode(RemotePad.Mode.PAD));
            action("Windows touchscreen", () -> switchMode(RemotePad.Mode.TOUCH));
            action("Drawing and handwriting", () -> switchMode(RemotePad.Mode.DRAW));
            note("Enable Share screen on Windows and choose a display for touch and drawing. The shared screen may contain private information. Use the touchpad for general control.");
        }

        page("Air mouse");
        timingControls();
        slider("Air mouse", "gyro");
        toggle("Aim with the phone’s top edge", "point", true);
        note("Hold the pointer button and point the top edge toward the screen. Release and hold again to re-centre. Turn off to steer by tilting instead.");
        airMouseDirections();

        page("Touchpad");
        heading("Pointer");
        slider("Touchpad pointer", "speed");
        note("Tap a percentage to type an exact sensitivity from 25% to 300%.");
        toggle("Hold to drag", "drag", true);
        toggle("Compensate for pointer latency", "compensate", true);
        note("Adds a small lead to steady mouse movements on slower connections. Turn off for precise positioning.");
        toggle("Windows Precision Touchpad", "precision", false);
        note("Native mode sends up to five contacts to Windows. Leave it off to use Android’s pointer and scroll sensitivity settings and custom gestures.");

        page("Multi-touch");
        heading("Two and three fingers");
        slider("Two-finger scrolling", "scrollSpeed");
        toggle("Natural two-finger scrolling", "scroll", true);
        tapAction("Two-finger tap", "two", 2);
        tapAction("Three-finger tap", "three", 3);

        page("Drawing");
        heading("Drawing");
        toggle("Use two fingers to zoom and pan", "zoom", true);
        note("Draw with one finger or a stylus. Turn local zoom off to forward all fingers as Windows touch gestures.");

        int previewIndex = tabs.getChildCount();
        page("Windows preview");
        heading("Shared desktop");
        note("Enable Share screen on Windows to see the desktop here.");
        PreviewSettings preview = new PreviewSettings(a, body);
        action("Reset preview settings", preview::reset);

        page("Keyboard");
        heading("Keyboard");
        toggle("Follow Windows text focus", "autoIme", true);
        note("Turn on Keyboard hints on Windows. Long-press the keyboard button here to choose an enabled Android keyboard.");
        toggle("Send text while composing", "liveTyping", true);
        note("Show typing immediately. Suggestions replace the current word using Backspace. Turn off if your keyboard or language needs to finish a word before sending it.");
        action("Set up the included PC keyboard", () -> {
            dismiss();
            a.startActivity(new Intent(a, eu.pulzargames.keyboard.SetupActivity.class));
        });
        action("Choose system keyboard", () -> {
            dismiss();
            a.getSystemService(InputMethodManager.class).showInputMethodPicker();
        });
        note("Leaving this screen for another app or keyboard setup closes the remote session.");

        page("Gamepad");
        heading("Game controller");
        Switch overlay = toggle("Virtual gamepad on touchpad", "virtualPad", false);
        Switch hardware = toggle("Forward a connected gamepad", "gamepad", false);
        Switch mix = toggle("Mix phone gyro into connected gamepad", "hardwareGyro", false);
        Runnable updateGamepad = () -> {
            hardware.setEnabled(!overlay.isChecked());
            mix.setEnabled(hardware.isEnabled() && hardware.isChecked());
        };
        overlay.setOnCheckedChangeListener((v, checked) -> {
            prefs.edit().putBoolean("virtualPad",checked).apply();
            updateGamepad.run();
        });
        hardware.setOnCheckedChangeListener((v, checked) -> {
            prefs.edit().putBoolean("gamepad",checked).apply();
            updateGamepad.run();
        });
        updateGamepad.run();
        note("For a Bluetooth or USB controller, turn off the virtual gamepad and enable forwarding. To add phone motion, enable mixing, choose a gyro profile and move a stick to start.");
        note("Choose Xbox 360 (ViGEmBus) on Windows for one controller per phone. The virtual gamepad takes priority. Opening the keyboard pauses gamepad input.");

        page("Layout");
        heading("Thumb controls");
        toggle("Left-handed thumb control", "left", false);
        action("Reset air mouse position", () -> a.controls.airButton.resetPosition());
        note("To move the air mouse, hold and slide it. Adjust the hold time in Air mouse.");

        page("Gyro profiles");
        heading("Gamepad gyro");
        toggle("Lock orientation for gamepad gyro", "lockGyroOrientation", false);
        note("Tap ZERO to recenter or press HOLD for hold profiles. Choose Off to disable gyro.");
        LinearLayout presets = new LinearLayout(a);
        presets.setOrientation(LinearLayout.VERTICAL);
        body.addView(presets);

        page("Custom gyro profiles");
        heading("Custom gyro profiles");
        note("Create a profile or edit a copy of a preset. Apply saves your mappings and activates the selected profile.");
        action("Create or edit profiles", () -> {
            gyroEditor = new GyroEditor(a, this::refreshProfiles);
            gyroEditor.show();
        });
        LinearLayout custom = new LinearLayout(a);
        custom.setOrientation(LinearLayout.VERTICAL);
        body.addView(custom);
        presetList = presets;
        customList = custom;
        refreshProfiles();
        sheet = new AlertDialog.Builder(a).setView(panel)
                .setPositiveButton(connectedAtOpen ? "Done" : "Connect", null)
                .setNegativeButton(connectedAtOpen ? "Disconnect" : "Close", null)
                .create();
        sheet.setOnDismissListener(d -> {
            preview.save();
            a.applyOptions();
        });
        sheet.show();
        sheet.getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        sheet.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN |
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        selectPage(openPreview ? previewIndex : 0);
        pages.getChildAt(selected).requestFocus();
        sheet.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (selected != 0 || connectedAtOpen || a.link.connected()) dismiss();
            else connect();
        });
        sheet.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            if (connectedAtOpen && a.link.connected()) {
                a.controls.pad.select(RemotePad.Mode.PAD);
                a.link.disconnect();
            }
            dismiss();
        });
    }

    private LinearLayout presetList, customList;

    private void refreshProfiles() {
        presetList.removeAllViews();
        customList.removeAllViews();
        GyroProfiles profiles = GyroProfiles.load(prefs);
        for (GyroProfile profile : profiles.profiles) {
            Button button = new Button(a, null, android.R.attr.borderlessButtonStyle);
            boolean active = profile.id.equals(profiles.active().id);
            button.setAllCaps(false);
            button.setSelected(active);
            button.setText((active ? "✓  " : "") + profile.name);
            button.setTextColor(active ? 0xFF0C2522 : MINT);
            button.setBackground(buttonBackground(active));
            button.setMinHeight(a.dp(48));
            button.setOnClickListener(v -> {
                profiles.selected = profile.id;
                profiles.save(prefs);
                refreshProfiles();
            });
            (profile.preset ? presetList : customList).addView(button);
        }
    }

    private void switchMode(RemotePad.Mode mode) {
        if (!a.link.connected()) { dismiss(); return; }
        a.applyOptions();
        dismiss();
        a.controls.pad.select(mode);
    }

    private void updateRoute() {
        route.setText(secondary.isEmpty() ? "No secondary path" : "Backup  " + secondary + "  ·  Tap to remove");
        route.setOnClickListener(v -> { secondary = ""; updateRoute(); });
    }

    private int portValue() {
        try {
            int value = Integer.parseInt(port.getText().toString());
            if (value > 0 && value <= 65535) return value;
        } catch (NumberFormatException ignored) {}
        port.setError("Use a port between 1 and 65535");
        return 0;
    }

    private String address() {
        String value = host.getText().toString().trim();
        if (value.startsWith("[") && value.endsWith("]")) value = value.substring(1, value.length() - 1);
        if (value.isEmpty() || value.contains("/") || value.contains(" ")
                || value.startsWith("bt:") && !BluetoothAdapter.checkBluetoothAddress(value.substring(3))) {
            host.setError("Enter a PC address without a URL, or choose a bonded device");
            return "";
        }
        return value;
    }

    private void connect() {
        String value = address();
        int number = portValue();
        if (value.isEmpty() || number == 0) return;
        if (value.startsWith("bt:")) secondary = "";
        if ((value.startsWith("bt:") || !secondary.isEmpty()) && !permitted()) {
            a.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},
                    value.startsWith("bt:") ? PICK_PRIMARY : PICK_SECONDARY);
            return;
        }
        prefs.edit().putString("host", value).putInt("port", number).putString("secondary", secondary).apply();
        dismiss();
        if (secondary.isEmpty()) a.link.connect(value, number);
        else a.link.connect(value, number, secondary);
    }

    private void forget() {
        String value = address();
        int number = portValue();
        if (value.isEmpty() || number == 0) return;
        new AlertDialog.Builder(a).setTitle("Forget this PC?")
                .setMessage("Remove the saved identity for " + value
                        + (secondary.isEmpty() ? "" : " and " + secondary)
                        + " on this phone. Revoke this phone separately on Windows.")
                .setPositiveButton("Forget", (d, i) -> {
                    a.link.forget(value, number);
                    if (!secondary.isEmpty()) a.link.forget(secondary, number);
                    prefs.edit().remove("host").remove("secondary").apply();
                    secondary = "";
                    updateRoute();
                    status("Saved identity removed. Pair again to connect.");
                }).setNegativeButton("Cancel", null).show();
    }

    private boolean permitted() {
        return Build.VERSION.SDK_INT < 31 ||
                a.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    void permissionResult(int code, int[] grants) {
        if (!showing() || (code != PICK_PRIMARY && code != PICK_SECONDARY)) return;
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) bluetooth(code);
        else status("Bluetooth permission denied. TCP still works.");
    }

    private void bluetooth(int choice) {
        if (!permitted()) {
            a.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, choice);
            return;
        }
        try {
            BluetoothManager manager = a.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null) { status("Bluetooth is unavailable."); return; }
            List<BluetoothDevice> devices = new ArrayList<>(adapter.getBondedDevices());
            String[] labels = new String[devices.size()];
            for (int i = 0; i < devices.size(); i++) {
                BluetoothDevice device = devices.get(i);
                labels[i] = (device.getName() == null ? "Paired device" : device.getName()) + "\n" + device.getAddress();
            }
            AlertDialog.Builder prompt = new AlertDialog.Builder(a)
                    .setTitle(choice == PICK_PRIMARY ? "Choose a paired PC" : "Choose the same PC")
                    .setNegativeButton("Cancel", null)
                    .setNeutralButton("Bluetooth settings", (d, i) -> {
                        if (new Intent(Settings.ACTION_BLUETOOTH_SETTINGS).resolveActivity(a.getPackageManager()) != null)
                            a.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                        else a.startActivity(new Intent(Settings.ACTION_SETTINGS));
                    });
            if (devices.isEmpty()) prompt.setMessage("Turn on Bluetooth and pair with Windows in Android settings first.");
            else prompt.setItems(labels, (d, i) -> {
                String address = "bt:" + devices.get(i).getAddress();
                if (choice == PICK_PRIMARY) {
                    host.setText(address);
                    secondary = "";
                } else {
                    if (host.getText().toString().startsWith("bt:")) host.setText("");
                    secondary = address;
                }
                updateRoute();
            });
            prompt.show();
        } catch (SecurityException error) {
            status("Android blocked access to bonded devices.");
        }
    }

    private void heading(String caption) {
        TextView v = new TextView(a);
        v.setText(caption);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextSize(20);
        v.setPadding(0, a.dp(12), 0, a.dp(6));
        body.addView(v);
    }

    private TextView note(String text) {
        TextView v = new TextView(a);
        v.setText(text);
        v.setTextSize(14);
        v.setTextColor(0xFFB8C6D0);
        v.setPadding(0, a.dp(6), 0, a.dp(8));
        body.addView(v);
        return v;
    }

    private EditText field(String hint, String text, boolean number) {
        EditText v = new EditText(a);
        v.setInputType(number ? InputType.TYPE_CLASS_NUMBER :
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        v.setSingleLine();
        v.setHint(hint);
        v.setContentDescription(hint);
        v.setText(text);
        body.addView(v);
        return v;
    }

    private Button action(String title, Runnable run) {
        Button b = new Button(a, null, android.R.attr.borderlessButtonStyle);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setAllCaps(false);
        b.setText(title);
        b.setTextSize(16);
        b.setTextColor(0xFF93E7D6);
        b.setMinHeight(a.dp(48));
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(v -> run.run());
        body.addView(b);
        return b;
    }

    private Switch toggle(String title, String key, boolean def) {
        Switch s = new Switch(a);
        s.setText(title);
        s.setTextSize(16);
        s.setSwitchPadding(a.dp(12));
        s.setMinHeight(a.dp(48));
        s.setChecked(prefs.getBoolean(key, def));
        s.setOnCheckedChangeListener((v, checked) -> prefs.edit().putBoolean(key, checked).apply());
        body.addView(s);
        return s;
    }

    private RippleDrawable buttonBackground(boolean filled) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(filled ? MINT : 0xFF192D32);
        background.setCornerRadius(a.dp(12));
        if (!filled) background.setStroke(a.dp(1), 0xFF558A84);
        return new RippleDrawable(ColorStateList.valueOf(filled ? 0x30000000 : 0x3593E7D6),
                background, null);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        body.addView(row);
        return row;
    }

    private void slider(String title, String key) {
        LinearLayout caption = row();
        TextView label = new TextView(a);
        label.setText(title);
        label.setTextSize(16);
        label.setTextColor(0xFFF3F7FA);
        caption.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        Button reset = new Button(a, null, android.R.attr.borderlessButtonStyle);
        reset.setAllCaps(false);
        reset.setText("Reset");
        reset.setTextColor(MINT);
        reset.setContentDescription("Reset " + title + " to 100 percent");
        reset.setMinHeight(a.dp(48));
        caption.addView(reset);

        LinearLayout controls = row();
        controls.setPadding(0, 0, 0, a.dp(6));
        SeekBar s = new SeekBar(a);
        s.setMin(Sensitivity.MIN);
        s.setMax(Sensitivity.MAX);
        s.setKeyProgressIncrement(1);
        s.setProgress(prefs.getInt(key, Sensitivity.DEFAULT));
        s.setMinimumHeight(a.dp(48));
        s.setProgressTintList(ColorStateList.valueOf(MINT));
        s.setThumbTintList(ColorStateList.valueOf(MINT));
        controls.addView(s, new LinearLayout.LayoutParams(0, -2, 1));
        Button value = new Button(a, null, android.R.attr.borderlessButtonStyle);
        value.setTextColor(MINT);
        value.setBackground(buttonBackground(false));
        value.setMinWidth(a.dp(80));
        value.setMinHeight(a.dp(48));
        value.setPadding(a.dp(10), 0, a.dp(10), 0);
        value.setTextSize(16);
        value.setOnClickListener(v -> editPercent(title, s));
        controls.addView(value);
        reset.setOnClickListener(v -> s.setProgress(Sensitivity.DEFAULT));
        Runnable refresh = () -> {
            int n = s.getProgress();
            value.setText(n + "%");
            value.setContentDescription("Edit " + title + ", " + n + " percent");
            s.setContentDescription(title + ", " + n + " percent");
            reset.setEnabled(n != Sensitivity.DEFAULT);
            reset.setAlpha(reset.isEnabled() ? 1f : .45f);
        };
        refresh.run();
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            @Override public void onProgressChanged(SeekBar bar, int n, boolean user) {
                refresh.run();
                if (!dragging) prefs.edit().putInt(key, n).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                prefs.edit().putInt(key, bar.getProgress()).apply();
            }
        });
    }

    private void editPercent(String title, SeekBar slider) {
        if (percentEditor != null) return;
        EditText input = new EditText(a);
        input.setSingleLine();
        // Request a number pad without silently stripping signs or decimals from pasted input.
        input.setRawInputType(InputType.TYPE_CLASS_NUMBER);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setContentDescription(title + " percentage, 25 to 300");
        input.setText(Integer.toString(slider.getProgress()));
        input.setSelectAllOnFocus(true);
        input.setTextSize(22);
        FrameLayout content = new FrameLayout(a);
        content.setPadding(a.dp(22), a.dp(6), a.dp(22), a.dp(4));
        content.addView(input, new FrameLayout.LayoutParams(-1, -2));
        AlertDialog editor = new AlertDialog.Builder(a).setTitle(title)
                .setMessage("Enter a whole percentage from 25 to 300.")
                .setView(content)
                .setPositiveButton("Apply", null)
                .setNegativeButton("Cancel", null)
                .create();
        percentEditor = editor;
        editor.setOnDismissListener(d -> percentEditor = null);
        Runnable apply = () -> {
            int n = Sensitivity.parse(input.getText().toString());
            if (n < 0) {
                input.setError("Use a whole number from 25 to 300");
                input.selectAll();
                return;
            }
            slider.setProgress(n);
            editor.dismiss();
        };
        input.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE ||
                    (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) apply.run();
                return true;
            }
            return false;
        });
        editor.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE |
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        input.requestFocus();
        editor.show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> apply.run());
    }

    private void airMouseDirections() {
        directions.clear();
        if (!AirMouse.isGalaxyFold()) {
            for (AirMouse.Direction d : new AirMouse.Direction[]{
                    AirMouse.Direction.INNER_PORTRAIT, AirMouse.Direction.INNER_LANDSCAPE}) {
                String orientation = d == AirMouse.Direction.INNER_PORTRAIT ? "portrait" : "landscape";
                toggle("Invert vertical air mouse in " + orientation, d.key, d.initial);
            }
            return;
        }

        heading("Invert vertical air mouse");
        airDirection = note("");
        airDirection.setTextColor(MINT);
        airDirection.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        airPanel = action("", () -> new AlertDialog.Builder(a).setTitle("Air mouse screen")
                .setSingleChoiceItems(PANELS, a.air.panel(), (dialog, index) -> {
                    prefs.edit().putInt(AirMouse.PANEL_KEY, index).apply();
                    refreshAirDirection();
                    dialog.dismiss();
                }).show());
        note("If raising the phone moves the cursor down, flip the highlighted switch. If the screen is wrong, choose it manually. Select Automatic to follow folding again.");
        for (AirMouse.Direction d : AirMouse.Direction.values()) {
            Switch s = toggle(d.label, d.key, d.initial);
            // A drag on a Switch can change its checked state without a click.
            s.setOnCheckedChangeListener((v, checked) -> {
                prefs.edit().putBoolean(d.key, checked).apply();
                refreshAirDirection();
            });
            directions.put(d, s);
        }
        action("Restore cover defaults", () -> {
            for (AirMouse.Direction d : new AirMouse.Direction[]{
                    AirMouse.Direction.COVER_PORTRAIT, AirMouse.Direction.COVER_LANDSCAPE})
                directions.get(d).setChecked(d.initial);
            refreshAirDirection();
        });
        note("HOLD and ZERO use the gamepad gyro profile. Adjust those directions under Gyro profiles.");
        refreshAirDirection();
    }

    void refreshAirDirection() {
        if (directions.isEmpty()) return;
        a.air.loadDirections(prefs);
        AirMouse.Direction active = a.air.activeDirection();
        airPanel.setText("Air mouse screen  ·  " + PANELS[a.air.panel()]);
        airDirection.setText("Active · " + active.label + (a.air.inverted(active) ? " · inverted" : " · normal"));
        directions.forEach((direction, s) -> {
            s.setTextColor(direction == active ? MINT : 0xFFE2E9F0);
            s.setTypeface(Typeface.DEFAULT, direction == active ? Typeface.BOLD : Typeface.NORMAL);
        });
    }

    private void tapAction(String title, String key, int def) {
        String[] names = {"Off", "Left click", "Right click", "Middle click"};
        Button b = action(title + "  ·  " + names[prefs.getInt(key, def)], () -> {});
        b.setOnClickListener(v -> new AlertDialog.Builder(a).setTitle(title)
                .setSingleChoiceItems(names, prefs.getInt(key, def), (dialog, index) -> {
                    prefs.edit().putInt(key, index).apply();
                    b.setText(title + "  ·  " + names[index]);
                    dialog.dismiss();
                }).show());
    }
}
