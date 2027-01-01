package eu.pulzargames.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** A TV has an independent transport and lifetime. Opening the full remote suspends
 * PC input through normal dialog focus without replacing the active PC session. */
final class TvPanel {
    private static final int BG = 0xff0c1117, SHELL = 0xff1c2833, LIGHT = 0xfff7fafc,
            MINT = 0xff93e7d6, SUB = 0xffb1c2cf, DEEP = 0xff0c2522;
    private static final String VOLUME = "tvVolumeKeys";
    private final Activity a;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final TvClient client;
    private View trigger;
    private LinearLayout quick;
    private boolean attached;
    private Dialog panel;
    private AlertDialog editor, pin;
    private LinearLayout primary, secondary, extras, body, chooser;
    private Button device, power, surface, switchPad, aim, type, scan, connection;
    private TextView status;
    private View dpad;
    private TvNavigation navigation;
    private boolean resume, paused, touch, wide, closed;
    private int columnWidth;
    private long volumeAt;
    private String previousDevice = "", lastList = "";
    private String pane = "Favorites";
    private final Map<String,Button> tabs = new LinkedHashMap<>();

    TvPanel(Activity activity, SharedPreferences prefs) {
        a = activity;
        this.prefs = prefs;
        client = new TvClient(a, () -> ui.post(this::changed));
    }

    private int dp(int units) { return Math.round(units * a.getResources().getDisplayMetrics().density); }

    void bindQuickControls(View trigger, LinearLayout bar, BooleanSupplier allowQuick, Runnable openRemote) {
        this.trigger = trigger;
        quick = bar;
        quick.setBackground(round(BG, 18));
        quick.setGravity(Gravity.CENTER);
        quick.setClickable(true); // Do not leak taps in the gaps to Windows.
        trigger.setOnClickListener(v -> {
            if (quick.getVisibility() == View.VISIBLE) hideQuick();
            else if (client.connected && allowQuick.getAsBoolean()) quick.setVisibility(View.VISIBLE);
            else openRemote.run();
        });
        trigger.setOnLongClickListener(v -> { openRemote.run(); return true; });
        equal(quick, key("−", "VOLDOWN", "TV volume down"), key("Mute", "MUTE"),
                key("+", "VOLUP", "TV volume up"), key("Input", "SOURCE"),
                button("TV", openRemote));
        changed();
    }

    private void hideQuick() { if (quick != null) quick.setVisibility(View.INVISIBLE); }
    boolean showing() { return attached || (panel != null && panel.isShowing()); }

    void pause() {
        paused = true;
        channelSequence++;
        hideQuick();
        stopAim();
        resume = client.connected;
        client.disconnect();
    }

    void resume() {
        paused = false;
        if (resume) client.resumeLast();
        resume = false;
        changed();
    }

    void close() {
        closed = true;
        attached = false;
        ui.removeCallbacksAndMessages(null);
        stopAim();
        if (editor != null) editor.dismiss();
        if (panel != null) panel.dismiss();
        client.close();
    }

    boolean volumeKey(KeyEvent event) {
        if (paused || !client.connected || !prefs.getBoolean(VOLUME, false)) return false;
        String action = switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_VOLUME_UP -> "VOLUP";
            case KeyEvent.KEYCODE_VOLUME_DOWN -> "VOLDOWN";
            case KeyEvent.KEYCODE_VOLUME_MUTE -> "MUTE";
            default -> null;
        };
        if (action == null) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && (event.getRepeatCount() == 0 ||
                (!action.equals("MUTE") && event.getEventTime() - volumeAt >= 120))) {
            volumeAt = event.getEventTime();
            client.key(action);
        }
        return true;
    }

    void stopAim() { if (navigation != null) navigation.stop(); }

    // TV-only uses the Activity window directly. The hybrid opens the same
    // controls in a dialog so the underlying gamepad can regain focus.
    void attach() {
        a.setContentView(build(a.getWindow(), null));
        attached = true;
        ready();
    }

    void open(String backLabel) {
        if (showing() || paused || closed) return;
        hideQuick();
        panel = new Dialog(a, android.R.style.Theme_Material_NoActionBar) {
            @Override public void onWindowFocusChanged(boolean focus) {
                super.onWindowFocusChanged(focus);
                if (!focus) stopAim();
            }

            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                return volumeKey(event) || super.dispatchKeyEvent(event);
            }
        };
        Window window = panel.getWindow();
        panel.setContentView(build(window, backLabel));
        panel.setOnDismissListener(d -> {
            channelSequence++;
            stopAim();
            navigation = null;
            tabs.clear();
            panel = null;
        });
        panel.show();
        window.setLayout(MATCH_PARENT, MATCH_PARENT);
        ready();
    }

    private View build(Window window, String backLabel) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = dp(8);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets safe = insets.getSystemWindowInsets();
            v.setPadding(p+safe.left, safe.top, p+safe.right, safe.bottom+p);
            return insets;
        });
        if (android.os.Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false);
        LinearLayout head = row();
        if (backLabel != null) head.addView(button(backLabel, panel::dismiss), dp(66), WRAP_CONTENT);
        device = button("Choose TV", this::choose);
        device.setSingleLine(true);
        device.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(device, weighted());
        head.addView(power = button("Power", this::power), dp(74), WRAP_CONTENT);
        root.addView(head);
        status = label("", 13, SUB);
        status.setMaxLines(3);
        status.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(status);
        // Change panes before measurement, never from onLayout. Both columns
        // must be measured on the very first frame after a fold or resize.
        body = new LinearLayout(a) {
            @Override protected void onMeasure(int ws, int hs) {
                int width = MeasureSpec.getSize(ws);
                if (body == this && primary != null && secondary != null) {
                    int column = width >= dp(600) ? Math.min(width/2, dp(480)) : 0;
                    if (column != columnWidth) reflow(column);
                }
                super.onMeasure(ws,hs);
            }
        };
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        root.addView(body, MATCH_PARENT, 0);
        ((LinearLayout.LayoutParams)body.getLayoutParams()).weight = 1;
        primary = column();
        secondary = column();
        remoteControls();
        tools();
        reflow(0);
        return root;
    }

    private void ready() {
        changed();
        if (!client.connected && !client.busy) {
            if (!client.saved.isEmpty()) client.resumeLast();
            else choose();
        }
    }

    private void reflow(int width) {
        // Preserve the driver's state and open pane across cover/inner display changes.
        columnWidth = width;
        wide = width > 0;
        if (primary.getParent() instanceof ViewGroup parent) parent.removeView(primary);
        if (secondary.getParent() instanceof ViewGroup parent) parent.removeView(secondary);
        body.removeAllViews();
        if (wide) {
            body.addView(scroll(primary), width, MATCH_PARENT);
            body.addView(scroll(secondary), width, MATCH_PARENT);
        } else {
            LinearLayout content = column();
            content.addView(primary);
            content.addView(secondary);
            body.addView(scroll(content), MATCH_PARENT, MATCH_PARENT);
        }
    }

    private void remoteControls() {
        LinearLayout deck = row();
        LinearLayout volume = rocker("VOL", key("+","VOLUP","Volume up"), key("−","VOLDOWN","Volume down"));
        LinearLayout channel = rocker("CH", key("▲","CHUP","Channel up"), key("▼","CHDOWN","Channel down"));
        deck.addView(volume, dp(52), MATCH_PARENT);
        FrameLayout center = new FrameLayout(a);
        LinearLayout wheel = column();
        wheel.setBackground(round(SHELL, 110));
        wheel.setGravity(Gravity.CENTER);
        Button ok = button("OK", () -> send("OK"));
        highlight(ok, true);
        ok.setBackground(ripple(MINT, 44));
        int size = dp(52);
        wheel.addView(key("▲","UP","Up"), size, size);
        LinearLayout middle = row();
        equal(middle, key("◀","LEFT","Left"), ok, key("▶","RIGHT","Right"));
        wheel.addView(middle);
        wheel.addView(key("▼","DOWN","Down"), size, size);
        center.addView(dpad = wheel, MATCH_PARENT, MATCH_PARENT);
        surface = button("", this::click);
        center.addView(surface, MATCH_PARENT, MATCH_PARENT);
        deck.addView(center, new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        deck.addView(channel, dp(52), MATCH_PARENT);
        primary.addView(deck, MATCH_PARENT, dp(182));
        switchPad = button("", () -> { touch = !touch; updateNavigation(); });
        aim = button("Hold to aim", this::click);
        aim.setContentDescription("Air mouse. Tap to click or hold half a second to point");
        navigation = new TvNavigation(prefs, client, surface, aim);
        primary.addView(buttons(switchPad, aim));
        primary.addView(buttons(key("Back","BACK"),key("Home","HOME"),key("Source","SOURCE")));
        primary.addView(buttons(key("Mute","MUTE"),key("Play","PLAY"),key("Pause","PAUSE"),key("Stop","STOP")));
        primary.addView(buttons(key("Guide","GUIDE"), key("◀◀","REWIND","Rewind"),
                key("▶▶","FF","Fast forward"), key("Info","INFO")));
    }

    private void updateNavigation() {
        if (!client.pointerReady) stopAim();
        aim.setVisibility(client.pointerReady ? View.VISIBLE : View.GONE);
        String mode = client.pointerReady ? "Touchpad" : "Swipes";
        switchPad.setText(touch ? "Use D-pad" : mode);
        surface.setText(client.pointerReady ? "Drag to point\nTap to click\nTwo fingers to scroll" : "Swipe to move\nTap for OK");
        surface.setVisibility(touch ? View.VISIBLE : View.GONE);
        dpad.setVisibility(touch ? View.GONE : View.VISIBLE);
    }

    private LinearLayout rocker(String name, Button up, Button down) {
        LinearLayout rocker = column();
        rocker.setGravity(Gravity.CENTER);
        rocker.addView(up, MATCH_PARENT, dp(60));
        rocker.addView(label(name,12,SUB));
        rocker.addView(down, MATCH_PARENT, dp(60));
        return rocker;
    }

    private void tools() {
        tabs.clear();
        type = button("Keyboard", this::typeText);
        secondary.addView(buttons(type, tab("123"), tab("More")));
        secondary.addView(buttons(tab("Favorites"), tab("Apps"), tab("Inputs")));
        secondary.addView(extras = column());
        Switch route = new Switch(a);
        route.setText("Phone volume keys control TV");
        route.setTextSize(14);
        route.setTextColor(LIGHT);
        route.setMinHeight(dp(52));
        route.setChecked(prefs.getBoolean(VOLUME,false));
        route.setOnCheckedChangeListener((v,on) -> prefs.edit().putBoolean(VOLUME,on).apply());
        secondary.addView(route);
        secondary.addView(buttons(button("Manage TVs", this::choose),
                connection = button("Connect", this::toggleConnection)));
        lastList = "";
    }

    private Button tab(String name) {
        Button b = button(name, () -> { pane = name; renderPane(); });
        tabs.put(name, b);
        return b;
    }

    private void changed() {
        if (closed || paused) return;
        if (trigger != null) {
            trigger.setSelected(client.connected);
            trigger.setContentDescription(client.connected ?
                    "TV controls. Hold for full TV Remote" : "TV Remote");
        }
        if (!client.connected) { hideQuick(); channelSequence++; }
        if (!showing()) return;
        TvClient.Device current = client.selected;
        String next = current == null ? "" : current.lg + "@" + current.host;
        if (!next.equals(previousDevice)) {
            previousDevice = next;
            stopAim();
            touch = false;
        }
        device.setText(current == null ? "Choose TV  ▾" : current.name + "  ▾");
        device.setTextColor(client.connected ? MINT : LIGHT);
        power.setText(client.connected ? "Power" : "Wake");
        power.setTextColor(client.connected ? 0xffff9a99 : MINT);
        status.setText(client.status);
        connection.setText(client.busy ? "Cancel" : client.connected ? "Disconnect" : "Connect");
        type.setTextColor(client.textReady ? MINT : LIGHT);
        updateNavigation();
        String key = next + "|" + client.apps + "|" + client.inputs;
        if (!lastList.equals(key)) {
            lastList = key;
            renderPane();
        }
        if (chooser != null) refreshChooser();
        if (!client.pinRequested && pin != null) pin.dismiss();
        if (client.pinRequested && editor == null) promptPin();
    }

    private void send(String key) { channelSequence++; if (online()) client.key(key); }
    private void click() {
        if (client.pointerReady) client.click();
        else send("OK");
    }

    private boolean online() {
        if (client.connected) return true;
        Toast.makeText(a, client.busy ? client.status : "Choose a connected TV first", Toast.LENGTH_SHORT).show();
        return false;
    }

    private void toggleConnection() {
        if (client.busy || client.connected) client.disconnect();
        else if (client.selected != null) client.connect(client.selected);
        else choose();
    }

    private void power() {
        TvClient.Device tv = client.selected;
        if (tv == null) { choose(); return; }
        if (client.connected) {
            show(new AlertDialog.Builder(a).setTitle("Turn off " + tv.name + "?")
                    .setPositiveButton("Power off", (d,i) -> {
                        if (client.selected == tv) send("POWER");
                    }).setNegativeButton("Cancel",null));
        } else if (tv.mac.isEmpty()) manual(tv);
        else client.wake();
    }

    private void show(AlertDialog.Builder builder) {
        if (editor != null) editor.dismiss();
        chooser = null;
        AlertDialog dialog = builder.create();
        editor = dialog;
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnKeyListener((d,code,e) -> volumeKey(e));
        dialog.setOnDismissListener(d -> {
            if (editor == dialog) {
                editor = null;
                chooser = null;
                if (pin == dialog) pin = null;
                if (client.pinRequested) ui.post(this::changed);
            }
        });
        dialog.show();
    }

    private void promptPin() {
        EditText code = field("TV PIN", "");
        code.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        code.setFilters(new InputFilter[]{new InputFilter.LengthFilter(10)});
        code.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        show(new AlertDialog.Builder(a).setTitle("Enter the PIN on your LG TV")
                .setView(code).setPositiveButton("Pair",null)
                .setNegativeButton("Cancel",(d,i) -> client.disconnect())
                .setOnCancelListener(d -> client.disconnect()));
        pin = editor;
        pin.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String digits = value(code);
            if (!digits.matches("[0-9]{4,10}")) { code.setError("Use 4 to 10 digits"); return; }
            code.setText("");
            if (client.pinRequested) client.submitPIN(digits);
            if (pin != null) pin.dismiss();
        });
        code.requestFocus();
        pin.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }

    private void choose() {
        LinearLayout list = column();
        scan = button("Find TVs", () -> client.discover());
        LinearLayout options = column();
        options.addView(buttons(scan, button("Enter IP", () -> manual(null))));
        options.addView(list);
        show(new AlertDialog.Builder(a).setTitle("TV Remote")
                .setView(scroll(options)).setNegativeButton("Close",null));
        chooser = list;
        refreshChooser();
        if (!client.scanning && !client.connected) client.discover();
    }

    private void refreshChooser() {
        scan.setText(client.scanning ? "Searching…" : "Find TVs");
        scan.setEnabled(!client.scanning);
        chooser.removeAllViews();
        if (!client.saved.isEmpty()) {
            chooser.addView(label("Saved TVs", 14, MINT));
            for (TvClient.Device tv : client.saved) {
                LinearLayout item = row();
                item.addView(selectTV(tv), weighted());
                item.addView(button("Edit", () -> manual(tv)), dp(60), WRAP_CONTENT);
                chooser.addView(item);
            }
        }
        chooser.addView(label("On this network", 14, MINT));
        for (TvClient.Device tv : client.found) chooser.addView(selectTV(tv));
        if (client.found.isEmpty()) chooser.addView(label(client.scanning ?
                "Looking for LG webOS and Samsung Tizen…" :
                "No TVs found. Turn on the TV and connect to the same network or enter its IP address.", 14, SUB));
        chooser.addView(label("Allow the connection on the selected TV.", 14, SUB));
    }

    private Button selectTV(TvClient.Device tv) {
        String mark = client.paired(tv) ? "  ·  Paired" : "";
        return button(tv.name + "  ·  " + tv.host + mark, () -> {
            editor.dismiss();
            client.connect(tv);
        });
    }

    private void manual(TvClient.Device original) {
        LinearLayout list = column();
        RadioGroup brands = new RadioGroup(a);
        brands.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton lg = new RadioButton(a), samsung = new RadioButton(a);
        lg.setId(View.generateViewId());
        samsung.setId(View.generateViewId());
        lg.setText("LG webOS");
        samsung.setText("Samsung Tizen");
        brands.addView(lg);
        brands.addView(samsung);
        brands.check(original == null || original.lg ? lg.getId() : samsung.getId());
        list.addView(brands);
        EditText host = field("TV IPv4 address", original == null ? "" : original.host);
        EditText name = field("Room or TV name (optional)", original == null ? "" : original.name);
        EditText mac = field("MAC address for wake (optional)", original == null ? "" : original.mac);
        list.addView(host);
        list.addView(name);
        list.addView(mac);
        list.addView(label("For wake, enter the MAC of the TV’s active network interface and enable network standby on the TV.", 13, SUB));
        AlertDialog.Builder builder = new AlertDialog.Builder(a).setTitle(original == null ? "Add TV" : "Edit TV")
                .setView(scroll(list)).setPositiveButton("Connect", null).setNegativeButton("Cancel", null);
        if (original != null) builder.setNeutralButton("Forget", (d,i) -> forget(original));
        show(builder);
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String address = value(host), label = value(name), hardware = value(mac);
            if (!TvProtocol.local(address)) { host.setError("Enter a private LAN IPv4 address"); return; }
            if (!hardware.isEmpty() && TvProtocol.mac(hardware).isEmpty()) {
                mac.setError("Use six pairs such as AA:BB:CC:DD:EE:FF");
                return;
            }
            if (label.isEmpty()) label = lg.isChecked() ? "LG webOS" : "Samsung Tizen";
            editor.dismiss();
            client.connect(new TvClient.Device(address, lg.isChecked(), label, hardware));
        });
    }

    private void forget(TvClient.Device tv) {
        show(new AlertDialog.Builder(a).setTitle("Forget " + tv.name + "?")
                .setMessage("Remove this TV’s credentials and favorites from this phone.")
                .setNegativeButton("Cancel", null).setPositiveButton("Forget", (d,i) -> {
                    prefs.edit().remove(favoriteKey(tv)).apply();
                    client.forget(tv);
                    renderPane();
                }));
    }

    private void typeText() {
        if (!online()) return;
        EditText text = field("Search or enter TV text", "");
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        text.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        text.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(512)});
        LinearLayout area = column();
        area.addView(label("Focus a text field on the TV. Some apps block remote typing.", 14, SUB));
        area.addView(text);
        area.addView(buttons(key("⌫", "DELETE", "Backspace on TV"), key("Enter", "ENTER")));
        show(new AlertDialog.Builder(a).setTitle("TV keyboard").setView(scroll(area))
                .setPositiveButton("Send", null).setNegativeButton("Done",null));
        Button send = editor.getButton(AlertDialog.BUTTON_POSITIVE);
        send.setOnClickListener(v -> {
            if (text.length() > 0 && online()) {
                client.text(text.getText().toString());
                text.setText("");
            }
        });
        text.setOnEditorActionListener((v,id,e) -> id == EditorInfo.IME_ACTION_SEND && send.performClick());
        text.requestFocus();
        editor.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE |
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private void renderPane() {
        for (Map.Entry<String,Button> t : tabs.entrySet()) highlight(t.getValue(), pane.equals(t.getKey()));
        extras.removeAllViews();
        switch (pane) {
            case "123" -> {
                for (int n=1; n<=7; n+=3) extras.addView(buttons(number(n), number(n+1), number(n+2)));
                extras.addView(buttons(key("⌫", "DELETE","Delete"), number(0), key("OK","OK")));
            }
            case "More" -> {
                extras.addView(buttons(key("Settings","SETTINGS"), key("Menu","MENU"),key("Exit","EXIT")));
                extras.addView(buttons(key("Red","RED"),key("Green","GREEN"),key("Yellow","YELLOW"),key("Blue","BLUE")));
            }
            case "Apps", "Inputs" -> {
                boolean apps = pane.equals("Apps");
                Map<String,String> items = apps ? client.apps : client.inputs;
                if (!apps) extras.addView(key("Open TV input menu", "SOURCE"));
                if (apps || client.selected == null || client.selected.lg)
                    extras.addView(button(apps ? "+ Save an app ID" : "+ Save an input ID",
                            () -> custom(apps ? "app" : "input")));
                if (items.isEmpty())
                    extras.addView(label("This TV has not reported any " + (apps ? "apps" : "inputs") + " yet.", 13, SUB));
                for (Map.Entry<String,String> item : items.entrySet())
                    shortcut(apps ? "app" : "input", item.getKey(), item.getValue(), false);
            }
            default -> {
                extras.addView(button("+ Favorite channel", () -> custom("channel")));
                JSONArray list = favorites();
                if (list.length()==0) extras.addView(label("Save a channel or use ☆ in Apps and Inputs.",13,SUB));
                for (int i=0; i<list.length(); i++) {
                    JSONArray f = list.optJSONArray(i);
                    if (f != null) shortcut(f.optString(0), f.optString(1), f.optString(2), true);
                }
            }
        }
    }

    private Button number(int n) { return key(Integer.toString(n), Integer.toString(n)); }

    private void custom(String kind) {
        if (client.selected == null) { choose(); return; }
        boolean channel = kind.equals("channel");
        EditText name = field("Name", "");
        EditText id = field(channel ? "Channel number" : kind.equals("app") ? "App ID on this TV" :
                client.selected.lg ? "Input ID, e.g. HDMI_1" : "Input ID, e.g. HDMI1", "");
        if (channel) id.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout form = column();
        form.addView(name);
        form.addView(id);
        show(new AlertDialog.Builder(a).setTitle("Save " + kind).setView(scroll(form))
                .setPositiveButton("Save",null).setNegativeButton("Cancel",null));
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String identifier = value(id);
            if (channel ? !identifier.matches("[0-9]{1,5}") : !identifier.matches("[a-zA-Z0-9_:.+-]{1,128}")) {
                id.setError(channel ? "Use up to five digits" : "Check the ID");
                return;
            }
            editor.dismiss();
            pane = "Favorites";
            save(kind, identifier, value(name).isEmpty() ? identifier : value(name), true);
        });
    }

    private void shortcut(String kind, String id, String name, boolean favoritesPane) {
        boolean saved = favoritesPane || index(favorites(), kind, id) >= 0;
        LinearLayout row = row();
        row.addView(button(name, () -> {
            if (!online()) return;
            switch (kind) {
                case "app" -> client.launch(id);
                case "input" -> client.input(id);
                case "channel" -> channel(id,client.selected,0);
            }
        }), weighted());
        Button star = button(saved ? "★" : "☆", () -> save(kind,id,name,!saved));
        star.setTextSize(21);
        star.setTextColor(MINT);
        star.setContentDescription((saved ? "Remove " : "Save ") + name + (saved ? " from favorites" : " to favorites"));
        row.addView(star,dp(56),WRAP_CONTENT);
        extras.addView(row);
    }

    // Some remotes coalesce rapid keypresses. Never finish a delayed sequence
    // after a TV change, dismissal, or transition to the background.
    private int channelSequence;
    private void channel(String id, TvClient.Device tv, int i) {
        if (client.selected != tv || !showing() || paused || !client.connected) return;
        int sequence = ++channelSequence;
        if (i == id.length()) client.key("OK");
        else {
            client.key(id.substring(i, i+1));
            ui.postDelayed(() -> {
                if (sequence == channelSequence) channel(id,tv,i+1);
            },180);
        }
    }

    private String favoriteKey(TvClient.Device tv) {
        return "tvFavorites:" + tv.lg + ":" + tv.host;
    }

    private JSONArray favorites() {
        if (client.selected != null) {
            try { return new JSONArray(prefs.getString(favoriteKey(client.selected), "[]")); }
            catch (org.json.JSONException ignored) { }
        }
        return new JSONArray();
    }

    private static int index(JSONArray list, String kind, String id) {
        for (int i = 0; i < list.length(); i++) {
            JSONArray f = list.optJSONArray(i);
            if (f != null && kind.equals(f.optString(0)) && id.equals(f.optString(1))) return i;
        }
        return -1;
    }

    private void save(String kind, String id, String name, boolean add) {
        if (client.selected == null) return;
        JSONArray list = favorites();
        int existing = index(list,kind,id);
        if (existing >= 0) list.remove(existing);
        if (add) list.put(new JSONArray().put(kind).put(id).put(name));
        prefs.edit().putString(favoriteKey(client.selected), list.toString()).apply();
        renderPane();
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(a);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(a);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout.LayoutParams weighted() {
        return new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
    }

    private void equal(LinearLayout group, Button... buttons) {
        for (Button button : buttons) group.addView(button, weighted());
    }

    private LinearLayout buttons(Button... buttons) {
        LinearLayout group = row();
        equal(group,buttons);
        return group;
    }

    private ScrollView scroll(View content) {
        ScrollView scroll = new ScrollView(a);
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT);
        return scroll;
    }

    private TextView label(String text, int sp, int color) {
        TextView t = new TextView(a);
        t.setGravity(Gravity.CENTER);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(sp);
        t.setPadding(dp(6),dp(7),dp(6),dp(7));
        return t;
    }

    private EditText field(String hint, String initial) {
        EditText input = new EditText(a);
        input.setHint(hint);
        input.setText(initial);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});
        return input;
    }

    private String value(EditText input) { return input.getText().toString().trim(); }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(radius));
        shape.setColor(color);
        return shape;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x4478abbb), round(color,radius), null);
    }

    private void highlight(Button b, boolean active) {
        b.setBackground(new android.graphics.drawable.InsetDrawable(ripple(active ? MINT : SHELL, 16), dp(3)));
        b.setTextColor(active ? DEEP : LIGHT);
    }

    private Button button(String text, Runnable task) {
        Button b = new Button(a);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(50));
        b.setMinimumHeight(dp(50));
        b.setText(text);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextSize(14);
        b.setPadding(dp(5),dp(4),dp(5),dp(4));
        b.setMaxLines(2);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setStateListAnimator(null);
        b.setElevation(0);
        highlight(b,false);
        b.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            task.run();
        });
        return b;
    }

    private Button key(String text, String command) { return key(text,command,text); }

    private Button key(String text, String command, String description) {
        Button b = button(text, () -> send(command));
        b.setContentDescription(description);
        if (switch (command) {
            case "VOLUP","VOLDOWN","CHUP","CHDOWN","UP","DOWN","LEFT","RIGHT","DELETE" -> true;
            default -> false;
        }) {
            b.setOnLongClickListener(v -> {
                if (!online()) return true;
                TvClient.Device tv = client.selected;
                new Runnable() {
                    @Override public void run() {
                        if (client.connected && !paused && v.isPressed() && v.isShown() &&
                                v.hasWindowFocus() && client.selected == tv) {
                            client.key(command);
                            v.postDelayed(this, 160);
                        }
                    }
                }.run();
                return true;
            });
        }
        return b;
    }
}
