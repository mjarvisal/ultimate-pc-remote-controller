package eu.pulzargames.remote;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntConsumer;

import static android.content.DialogInterface.*;
import static eu.pulzargames.remote.GyroProfile.*;

/** The whole editor is a draft. Only the outer Apply button writes preferences. */
final class GyroEditor {
    private static final int LIGHT = 0xfff3f7fa, SOFT = 0xffbcd0dd, MINT = 0xff93e7d6, RED = 0xffffaaa6;
    private static final String[] TRIGGERS = {"Always on", "Hold the aim button", "Hold LT", "Hold RT", "Hold LB", "Hold RB"};
    private static final String[] AXES = {"Yaw", "Pitch", "Roll"};
    private static final String[] SIGNALS = {"Angle", "Rotation rate"};
    private static final String[] TARGETS = {"Left stick X", "Left stick Y", "Right stick X", "Right stick Y",
            "Left trigger", "Right trigger", "Mouse X", "Mouse Y"};
    private static final String[] DIRECTIONS = {"Both directions", "Positive only", "Negative only"};
    private static final String[] MIXES = {"Add", "Subtract"};
    private final MainActivity a;
    private final Runnable onSaved;
    private AlertDialog sheet, detail;
    private GyroProfiles draft;
    private ScrollView scroll;
    private LinearLayout body;
    private Spinner profiles;

    GyroEditor(MainActivity activity, Runnable onSaved) {
        a = activity;
        this.onSaved = onSaved;
    }

    void show() {
        if (sheet != null && sheet.isShowing()) return;
        draft = GyroProfiles.load(a.prefs);
        body = column();
        scroll = scroll(body);
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("Gamepad gyro")
                .setView(scroll).setNegativeButton("Cancel",null)
                .setPositiveButton("Apply",null).create();
        sheet = dialog;
        dialog.setOnDismissListener(d -> {
            if (sheet == dialog) {
                if (detail != null) detail.dismiss();
                sheet = null;
            }
        });
        render(true);
        open(dialog);
        dialog.getButton(BUTTON_POSITIVE).setOnClickListener(v -> {
            for (GyroProfile p : draft.profiles) {
                if (!p.preset && p.routes.isEmpty()) {
                    draft.selected = p.id;
                    render(true);
                    label(body,"Add a mapping or delete this empty profile before applying.",false).setTextColor(RED);
                    scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                    return;
                }
            }
            draft.save(a.prefs);
            dialog.dismiss();
            onSaved.run();
        });
    }

    void dismiss() {
        if (detail != null) detail.dismiss();
        if (sheet != null) sheet.dismiss();
    }

    private void render(boolean top) {
        body.removeAllViews();
        GyroProfile p = draft.active();
        boolean off = p.id.equals("off");
        String[] names = new String[draft.profiles.size()];
        int current = 0, custom = 0;
        for (int i = 0; i < names.length; i++) {
            GyroProfile item = draft.profiles.get(i);
            names[i] = item.name;
            if (item.id.equals(p.id)) current = i;
            if (!item.preset) custom++;
        }
        Spinner picker = profiles = picker(body,"Profile",names,current);
        listen(picker,i -> {
            if (picker != profiles || draft.profiles.get(i).id.equals(draft.selected)) return;
            draft.selected = draft.profiles.get(i).id;
            render(true);
        });
        label(body,off ? "Select a preset or create a profile for the virtual gamepad or a connected controller."
                : p.preset ? "Preset · Edit a copy to keep the original settings."
                : "Custom profile · Uses phone motion with the virtual gamepad or a connected controller.", false);

        if (custom < MAX_CUSTOM) {
            LinearLayout actions = row(body);
            actions.addView(action("New profile",MINT,() -> nameProfile(null,false)),weight());
            if (!off) actions.addView(action(p.preset ? "Edit a copy" : "Duplicate",MINT,
                    () -> nameProfile(p,false)),weight());
        } else label(body,"You have " + MAX_CUSTOM + " custom profiles. Delete one to make room for a new profile.",false);
        if (!p.preset && !off) {
            LinearLayout actions = row(body);
            actions.addView(action("Rename",MINT,() -> nameProfile(p,true)),weight());
            actions.addView(action("Delete profile",RED,() -> removeProfile(p)),weight());
        }
        if (!off) {
            if (p.preset) label(body,TRIGGERS[p.activation.ordinal()],true);
            else {
                Spinner activation = picker(body,"Activation",TRIGGERS,p.activation.ordinal());
                listen(activation,i -> {
                    if (profiles != picker || i == draft.active().activation.ordinal()) return;
                    replace(p.name,Activation.values()[i],p.routes);
                });
            }
            label(body,p.activation == Activation.HOLD
                    ? "Press HOLD to start from your current position. Release to stop."
                    : "Motion starts from your current position. Tap ZERO to re-centre.",false);
            label(body,"Axis mappings  ·  " + p.routes.size() + " / " + MAX_ROUTES,true);
            if (p.routes.isEmpty()) label(body,"Add a mapping to send motion to a stick, trigger or mouse axis.",false);
            for (int i = 0; i < p.routes.size(); i++) mapping(p,i);
            if (!p.preset && p.routes.size() < MAX_ROUTES)
                body.addView(action("Add mapping",MINT,() -> editRoute(p,-1)));
        }
        if (top) scroll.scrollTo(0,0);
    }

    private void replace(String name, Activation activation, List<Route> routes) {
        GyroProfile old = draft.active();
        if (old.preset) return;
        draft.profiles.set(draft.profiles.indexOf(old),new GyroProfile(old.id,name,activation,routes,false));
        render(false);
    }

    private String copyName(String name) {
        for (int n = 1; ; n++) {
            String suffix = n == 1 ? " copy" : " copy " + n;
            int end = Math.min(name.length(),MAX_NAME - suffix.length());
            if (end > 0 && Character.isHighSurrogate(name.charAt(end - 1))) end--;
            String candidate = name.substring(0,end).trim() + suffix;
            boolean taken = false;
            for (GyroProfile p : draft.profiles) if (p.name.equalsIgnoreCase(candidate)) taken = true;
            if (!taken) return candidate;
        }
    }

    private void nameProfile(GyroProfile source, boolean rename) {
        LinearLayout form = column();
        EditText name = new EditText(a);
        name.setSingleLine();
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        name.setHint("Profile name");
        name.setContentDescription("Profile name");
        name.setSelectAllOnFocus(true);
        if (source != null) name.setText(rename ? source.name : copyName(source.name));
        form.addView(name);
        label(form,"Choose a unique name up to " + MAX_NAME + " characters.",false);
        AlertDialog dialog = new AlertDialog.Builder(a)
                .setTitle(rename ? "Rename profile" : source == null ? "New profile" : "Copy profile")
                .setView(scroll(form)).setNegativeButton("Cancel",null)
                .setPositiveButton(rename ? "Rename" : "Create",null).create();
        subdialog(dialog);
        Runnable accept = () -> {
            if (!dialog.isShowing()) return;
            String value = name.getText().toString().trim();
            if (value.isEmpty() || value.length() > MAX_NAME || value.matches(".*\\p{Cntrl}.*")) {
                name.setError("Use 1 to " + MAX_NAME + " characters");
                return;
            }
            for (GyroProfile p : draft.profiles) {
                if (p.name.equalsIgnoreCase(value) && !(rename && p.id.equals(source.id))) {
                    name.setError("This name is already in use");
                    return;
                }
            }
            dialog.dismiss();
            if (rename) replace(value,source.activation,source.routes);
            else {
                String id = UUID.randomUUID().toString();
                draft.profiles.add(new GyroProfile(id,value,source == null ? Activation.HOLD : source.activation,
                        source == null ? new ArrayList<>() : new ArrayList<>(source.routes),false));
                draft.selected = id;
                render(true);
            }
        };
        dialog.getButton(BUTTON_POSITIVE).setOnClickListener(v -> accept.run());
        name.setOnEditorActionListener((v,action,event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            accept.run();
            return true;
        });
        name.requestFocus();
        name.selectAll();
        name.post(() -> {
            if (dialog.isShowing() && name.hasFocus())
                a.getSystemService(InputMethodManager.class).showSoftInput(name,0);
        });
    }

    private void removeProfile(GyroProfile p) {
        subdialog(new AlertDialog.Builder(a).setTitle("Delete profile?")
                .setMessage("Remove “" + p.name + "” and its mappings? The selected profile will switch to Off.")
                .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,i) -> {
                    draft.profiles.remove(p);
                    draft.selected = "off";
                    render(true);
                }).create());
        detail.getButton(BUTTON_POSITIVE).setTextColor(RED);
    }

    private void mapping(GyroProfile p, int index) {
        Route r = p.routes.get(index);
        LinearLayout card = column();
        card.setFocusableInTouchMode(false);
        card.setBackground(surface());
        card.setPadding(a.dp(12),a.dp(2),a.dp(12),a.dp(8));
        String title = AXES[r.axis.ordinal()] + "  →  " + TARGETS[r.target.ordinal()];
        LinearLayout first = row(card);
        TextView heading = label(first,title,true);
        heading.setLayoutParams(weight());
        if (!p.preset) label(first,"Edit",false).setTextColor(MINT);
        String mode = SIGNALS[r.signal.ordinal()] + "  ·  " + DIRECTIONS[r.polarity.ordinal()] + "  ·  " + MIXES[r.mix.ordinal()];
        String gain = r.sensitivity + "% sensitivity  ·  " + r.deadzone + "% dead zone";
        label(card,mode,false);
        label(card,gain,false);
        if (!p.preset) {
            card.setFocusable(true);
            card.setContentDescription("Edit mapping " + (index + 1) + ", " + title + ", " + mode + ", " + gain);
            card.setOnClickListener(v -> editRoute(p,index));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin = a.dp(8);
        body.addView(card,lp);
    }

    private void editRoute(GyroProfile p, int index) {
        Route r = index < 0 ? new Route(Axis.YAW, Signal.ANGLE, Target.LX, Polarity.BOTH, Mix.ADD,100,5)
                : p.routes.get(index);
        LinearLayout form = column();
        Spinner axis = picker(form,"Phone axis",AXES,r.axis.ordinal());
        label(form,"Positive yaw turns right. Positive pitch raises the top edge. Positive roll turns clockwise.",false);
        Spinner signal = picker(form,"Motion",SIGNALS,r.signal.ordinal());
        label(form,"At 100% sensitivity, full scale is 45° of tilt or a rotation rate of 180° per second.",false);
        Spinner target = picker(form,"Output",TARGETS,r.target.ordinal());
        TextView mouse = label(form,"Positive X moves right and positive Y moves up. Angle controls pointer speed. Rotation rate follows your turns.",false);
        listen(target,i -> mouse.setVisibility(isMouse(i) ? View.VISIBLE : View.GONE));
        mouse.setVisibility(isMouse(r.target.ordinal()) ? View.VISIBLE : View.GONE);
        Spinner direction = picker(form,"Direction",DIRECTIONS,r.polarity.ordinal());
        label(form,"Positive only and Negative only convert the chosen direction to a positive amount. Select Subtract to reverse it.",false);
        Spinner mix = picker(form,"Mix with gamepad",MIXES,r.mix.ordinal());
        Amount sensitivity = new Amount(form,"Sensitivity",1,400,r.sensitivity);
        Amount deadzone = new Amount(form,"Dead zone",0,40,r.deadzone);
        label(form,"Tap a number for exact entry. The dead zone ignores small movements near centre.",false);
        AlertDialog.Builder builder = new AlertDialog.Builder(a).setTitle(index < 0 ? "Add mapping" : "Edit mapping")
                .setView(scroll(form)).setNegativeButton("Cancel",null)
                .setPositiveButton(index < 0 ? "Add" : "Update",null);
        if (index >= 0) builder.setNeutralButton("Delete",(d,i) -> {
            List<Route> routes = new ArrayList<>(p.routes);
            routes.remove(index);
            replace(p.name,p.activation,routes);
        });
        AlertDialog dialog = builder.create();
        subdialog(dialog);
        dialog.getButton(BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!sensitivity.valid() || !deadzone.valid()) return;
            Route route = new Route(Axis.values()[axis.getSelectedItemPosition()],
                    Signal.values()[signal.getSelectedItemPosition()],Target.values()[target.getSelectedItemPosition()],
                    Polarity.values()[direction.getSelectedItemPosition()],Mix.values()[mix.getSelectedItemPosition()],
                    sensitivity.read(),deadzone.read());
            List<Route> routes = new ArrayList<>(p.routes);
            if (index < 0) routes.add(route); else routes.set(index,route);
            dialog.dismiss();
            replace(p.name,p.activation,routes);
        });
    }

    private static boolean isMouse(int index) {
        return index == Target.MOUSE_X.ordinal() || index == Target.MOUSE_Y.ordinal();
    }

    private void open(AlertDialog dialog) {
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        for (int id : new int[]{BUTTON_POSITIVE, BUTTON_NEGATIVE, BUTTON_NEUTRAL}) {
            Button button = dialog.getButton(id);
            if (button != null) {
                button.setAllCaps(false);
                button.setTextColor(id == BUTTON_NEUTRAL ? RED : MINT);
            }
        }
    }

    private void subdialog(AlertDialog dialog) {
        if (detail != null) detail.dismiss();
        detail = dialog;
        dialog.setOnDismissListener(d -> { if (detail == dialog) detail = null; });
        open(dialog);
    }

    private LinearLayout column() {
        LinearLayout v = new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(a.dp(20),a.dp(8),a.dp(20),a.dp(8));
        v.setFocusableInTouchMode(true);
        return v;
    }

    private ScrollView scroll(LinearLayout body) {
        ScrollView scroll = new ScrollView(a);
        scroll.addView(body);
        return scroll;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout v = new LinearLayout(a);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setBaselineAligned(false);
        parent.addView(v);
        return v;
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, -2, 1);
    }

    private TextView label(LinearLayout parent, String text, boolean heading) {
        TextView v = new TextView(a);
        v.setText(text);
        v.setTextColor(heading ? LIGHT : SOFT);
        v.setTextSize(heading ? 16 : 14);
        if (heading) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0,a.dp(heading ? 10 : 4),0,a.dp(4));
        parent.addView(v);
        return v;
    }

    private Button action(String title, int color, Runnable listener) {
        Button b = new Button(a, null, android.R.attr.borderlessButtonStyle);
        b.setAllCaps(false);
        b.setText(title);
        b.setTextColor(color);
        b.setTextSize(15);
        b.setMinWidth(0);
        b.setMinHeight(a.dp(48));
        b.setPadding(a.dp(5),a.dp(3),a.dp(5),a.dp(3));
        b.setOnClickListener(v -> listener.run());
        return b;
    }

    private RippleDrawable surface() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff20313e);
        bg.setCornerRadius(a.dp(12));
        return new RippleDrawable(ColorStateList.valueOf(0x4093e7d6),bg,null);
    }

    private Spinner picker(LinearLayout body, String title, String[] choices, int current) {
        TextView label = label(body,title,true);
        Spinner s = new Spinner(a);
        s.setId(View.generateViewId());
        label.setLabelFor(s.getId());
        s.setContentDescription(title);
        s.setMinimumHeight(a.dp(48));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(a,android.R.layout.simple_spinner_item,choices);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(adapter);
        s.setSelection(current);
        body.addView(s);
        return s;
    }

    private void listen(Spinner s, IntConsumer changed) {
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(AdapterView<?> list) { }
            @Override public void onItemSelected(AdapterView<?> list, View v, int pos, long id) {
                if (pos == s.getSelectedItemPosition()) changed.accept(pos);
            }
        });
    }

    private final class Amount {
        private final EditText value;
        private final int low, high;
        private boolean syncing;

        Amount(LinearLayout body, String title, int min, int max, int start) {
            low = min;
            high = max;
            label(body,title + "  ·  " + low + "–" + high + "%",true);
            LinearLayout row = row(body);
            SeekBar slider = new SeekBar(a);
            slider.setMin(min);
            slider.setMax(max);
            slider.setKeyProgressIncrement(1);
            slider.setProgress(start);
            slider.setMinimumHeight(a.dp(48));
            slider.setContentDescription(title);
            row.addView(slider,weight());
            value = new EditText(a);
            value.setSingleLine();
            value.setRawInputType(InputType.TYPE_CLASS_NUMBER);
            value.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            value.setContentDescription(title + " percent");
            value.setSelectAllOnFocus(true);
            value.setGravity(Gravity.CENTER);
            value.setTextColor(MINT);
            value.setTextSize(17);
            value.setText(Integer.toString(start));
            value.setBackground(surface());
            row.addView(value,new LinearLayout.LayoutParams(a.dp(72),a.dp(48)));
            value.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s,int p,int c,int n) {}
                @Override public void onTextChanged(CharSequence s,int p,int b,int c) {}
                @Override public void afterTextChanged(Editable s) {
                    if (syncing) return;
                    value.setError(null);
                    int n = read();
                    if (n >= low && n <= high) {
                        syncing = true;
                        slider.setProgress(n);
                        syncing = false;
                    }
                }
            });
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onStartTrackingTouch(SeekBar s) { }
                @Override public void onStopTrackingTouch(SeekBar s) { }
                @Override public void onProgressChanged(SeekBar s,int n,boolean user) {
                    if (syncing) return;
                    syncing = true;
                    value.setError(null);
                    value.setText(Integer.toString(n));
                    value.setSelection(value.length());
                    syncing = false;
                }
            });
        }

        int read() {
            String text = value.getText().toString().trim();
            if (!text.matches("[0-9]+")) return -1;
            try { return Integer.parseInt(text); }
            catch (NumberFormatException e) { return -1; }
        }

        boolean valid() {
            int n = read();
            if (n >= low && n <= high) return true;
            value.requestFocus();
            value.setError("Enter a whole number from " + low + " to " + high);
            value.selectAll();
            return false;
        }
    }
}
