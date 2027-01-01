package eu.pulzargames.keyboard;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Both app variants use the OS keyboard settings and picker. Activation is always explicit. */
public final class SetupActivity extends Activity {
    private static final int PANEL = 0xff10151b, FACE = 0xff242e39, LIGHT = 0xffeef3f9, MINT = 0xff91e4d7;
    private static final String CHOOSE_LAYOUT = "chooseLayout";
    private LinearLayout content;
    private TextView status, switchBadge, alternateName, alternateHint;
    private LayoutPicker picker;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getIntent().getBooleanExtra(CHOOSE_LAYOUT, false)) {
            picker = new LayoutPicker(this, state);
            show(picker);
            return;
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(PANEL);
        scroll.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setFocusableInTouchMode(true);
        int edge = Math.max(dp(22), (getResources().getDisplayMetrics().widthPixels - dp(560)) / 2);
        content.setPadding(edge, dp(18), edge, dp(32));
        scroll.addView(content);

        text(R.string.pc_keyboard_name, 30, LIGHT, 10).setTypeface(Typeface.DEFAULT_BOLD);
        status = text(R.string.pc_keyboard_pending, 14, MINT, 6);
        text(R.string.pc_keyboard_alternate, 18, LIGHT, 24).setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff), background(FACE), null));
        row.setFocusable(true);
        row.setOnClickListener(v -> startActivity(
                new Intent(this, SetupActivity.class).putExtra(CHOOSE_LAYOUT, true)));
        LinearLayout selection = new LinearLayout(this);
        selection.setOrientation(LinearLayout.VERTICAL);
        switchBadge = new TextView(this);
        switchBadge.setTextColor(MINT);
        switchBadge.setTextSize(15);
        switchBadge.setTypeface(Typeface.DEFAULT_BOLD);
        selection.addView(switchBadge);
        alternateName = new TextView(this);
        alternateName.setTextColor(LIGHT);
        alternateName.setTextSize(18);
        selection.addView(alternateName, params(4));
        row.addView(selection, new LinearLayout.LayoutParams(0, -2, 1));
        TextView change = new TextView(this);
        change.setText(R.string.pc_keyboard_change);
        change.setTextColor(MINT);
        change.setPadding(dp(10), 0, 0, 0);
        row.addView(change);
        content.addView(row, params(10));
        alternateHint = new TextView(this);
        alternateHint.setTextColor(MINT);
        content.addView(alternateHint, params(8));
        text(R.string.pc_keyboard_layout_help, 15, 0xffb5c3d2, 8);
        KeyboardPreferences preferences = KeyboardPreferences.of(this);
        Switch vibration = new Switch(this);
        vibration.setText(R.string.pc_keyboard_vibration);
        vibration.setTextColor(LIGHT);
        vibration.setTextSize(16);
        vibration.setMinHeight(dp(54));
        vibration.setSwitchPadding(dp(12));
        vibration.setPadding(dp(16), dp(10), dp(16), dp(10));
        vibration.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff), background(FACE), null));
        vibration.setChecked(preferences.vibrateOnKeypress());
        vibration.setOnCheckedChangeListener((button, checked) -> preferences.setVibrateOnKeypress(checked));
        content.addView(vibration, params(16));
        text(R.string.pc_keyboard_tip, 16, LIGHT, 24);
        Button enable = button(R.string.pc_keyboard_enable, true, 12);
        enable.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            } catch (ActivityNotFoundException unavailable) {
                Toast.makeText(this, R.string.pc_keyboard_unavailable, Toast.LENGTH_LONG).show();
            }
        });
        Button choose = button(R.string.pc_keyboard_switch, false, 10);
        choose.setOnClickListener(v -> getSystemService(InputMethodManager.class).showInputMethodPicker());

        EditText test = new EditText(this);
        test.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        test.setHint(R.string.pc_keyboard_test);
        test.setHintTextColor(0xffb5c3d2);
        test.setTextColor(LIGHT);
        test.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        test.setMinHeight(dp(60));
        test.setSaveEnabled(false);
        test.setPadding(dp(16), dp(12), dp(16), dp(12));
        test.setBackground(background(0xff171f28));
        test.setImportantForAutofill(EditText.IMPORTANT_FOR_AUTOFILL_NO);
        content.addView(test, params(18));
        text(R.string.pc_keyboard_shortcuts, 15, LIGHT, 24);
        text(R.string.pc_keyboard_private, 14, 0xffb5c3d2, 20);
        show(scroll);
    }

    private void show(View page) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets edges = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
                return insets;
            });
        }
        setContentView(page);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (picker != null) picker.save(state);
    }

    @Override protected void onResume() {
        super.onResume();
        if (picker != null) return;
        KeyboardLayout alt = KeyboardPreferences.of(this).alternative();
        switchBadge.setText(getString(R.string.pc_keyboard_pair, alt.badge));
        alternateName.setText(alt.name);
        alternateHint.setText(alt.hint);
        alternateHint.setVisibility(alt.hint.isEmpty() ? View.GONE : View.VISIBLE);
        ComponentName component = new ComponentName(this, PcKeyboardService.class);
        boolean enabled = false;
        for (InputMethodInfo ime : getSystemService(InputMethodManager.class).getEnabledInputMethodList()) {
            if (ime.getComponent().equals(component)) {
                enabled = true;
                break;
            }
        }
        status.setText(enabled ? R.string.pc_keyboard_ready : R.string.pc_keyboard_pending);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams params(int margin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(margin);
        return p;
    }

    private TextView text(int id, int size, int color, int margin) {
        TextView t = new TextView(this);
        t.setText(id);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        content.addView(t, params(margin));
        return t;
    }

    private GradientDrawable background(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(12));
        return bg;
    }

    private Button button(int id, boolean primary, int margin) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(id);
        b.setTextSize(16);
        b.setTextColor(primary ? PANEL : LIGHT);
        b.setBackground(background(primary ? MINT : FACE));
        b.setMinHeight(dp(54));
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        content.addView(b, params(margin));
        return b;
    }
}
