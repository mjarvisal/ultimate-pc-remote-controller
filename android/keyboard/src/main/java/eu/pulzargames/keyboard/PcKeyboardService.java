package eu.pulzargames.keyboard;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.SuperscriptSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static android.view.KeyEvent.*;
import static eu.pulzargames.keyboard.KeyLayout.Mode;

/** The IME interacts only with Android's current editor, including the remote's virtual editor. */
public final class PcKeyboardService extends InputMethodService implements KeyDispatcher.Target {
    private static final String REMOTE = "eu.pulzargames.keyboard.remote";
    private static final int PANEL = 0xff10151b, FACE = 0xff29323e, TOOL = 0xff1a222d;
    private static final int LIGHT = 0xfff2f6fa, ACCENT = 0xff91e4d7;
    private final KeyDispatcher keys = new KeyDispatcher(this);
    private final Map<String, TextView> buttons = new HashMap<>();
    private final Map<String, Long> starts = new HashMap<>();
    private KeyboardPanel board;
    private Mode mode = Mode.COMPACT;
    private boolean symbols, pad, raw;
    private KeyboardLayout layout, alternative;
    private Composition composition;
    private CompositionBar compositionBar;
    private SharedPreferences choices;
    private int repeatGeneration;

    @Override public void onCreate() {
        super.onCreate();
        choices = getSharedPreferences("pc-keyboard", MODE_PRIVATE);
        mode = Mode.valueOf(choices.getString("mode", Mode.COMPACT.name()));
        readLayout();
    }

    private void readLayout() {
        KeyboardPreferences preferences = KeyboardPreferences.of(this);
        alternative = preferences.alternative();
        layout = preferences.current();
        composition = new Composition(layout);
    }

    private void changeLayout(KeyboardLayout next) {
        // Balance physical holds before switching their Windows mappings.
        keys.clear();
        flush();
        KeyboardPreferences.of(this).activate(next);
        layout = next;
        composition = new Composition(layout);
        render();
    }

    private void pickLayout() {
        // Stay inside the IME window. Launching another Activity would suspend
        // the foreground editor and the controller deliberately disconnects then.
        keys.clear();
        repeatGeneration++;
        buttons.clear();
        int height = board.getHeight() - board.getPaddingTop() - board.getPaddingBottom();
        board.removeAllViews();
        QuickLayoutPicker picker = new QuickLayoutPicker(this,alternative,chosen -> {
            alternative = chosen;
            changeLayout(chosen);
        }, this::render);
        board.addView(picker,new LinearLayout.LayoutParams(-1,Math.max(dp(156),height)));
    }

    // Keep the touch surface visible in landscape instead of opening the extract editor.
    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public View onCreateInputView() {
        board = new KeyboardPanel(this, dp(3), dp(4));
        board.setBackgroundColor(PANEL);
        render();
        return board;
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        stopInput();
        readLayout();
        keys.remote = info != null && REMOTE.equals(info.privateImeOptions);
        if (!restarting) symbols = pad = raw = false;
        if (!keys.remote) raw = false;
        render();
        if (board != null) board.requestApplyInsets();
    }

    @Override public void onFinishInputView(boolean finishingInput) {
        stopInput();
        super.onFinishInputView(finishingInput);
    }

    @Override public void onFinishInput() {
        stopInput();
        super.onFinishInput();
    }

    @Override public void onWindowHidden() {
        stopInput();
        super.onWindowHidden();
    }

    private void stopInput() {
        repeatGeneration++;
        // Do not forward unfinished text after an editor or focus change.
        if (composition != null) composition.finish();
        compositionBar = null;
        keys.reset();
        starts.clear();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout newRow(int height) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setMotionEventSplittingEnabled(true);
        board.addView(row, new LinearLayout.LayoutParams(-1, dp(height)));
        return row;
    }

    private void render() { render(false); }

    private void render(boolean keepOneShot) {
        if (board == null) return;
        if (!keepOneShot || keys.touching()) keys.clear();
        repeatGeneration++;
        buttons.clear();
        board.removeAllViews();
        boolean full = mode == Mode.PC;
        Configuration config = getResources().getConfiguration();
        boolean sidePad = full && !symbols && pad && config.screenWidthDp >= 720;
        List<String[]> rows = KeyLayout.rows(mode, symbols, pad && !sidePad, layout);
        boolean showBar = !raw && (layout.chinese || layout.hangul || layout.kana);
        int screen = config.screenHeightDp;
        int lineHeight = Math.max(21, Math.min(full ? 44 : 52,
                Math.round(screen * (screen < 500 ? .68f : .54f) / (rows.size() + (showBar ? 2 : 1)))));
        int toolbarHeight = Math.max(25, Math.min(42, lineHeight));
        LinearLayout tools = newRow(toolbarHeight);
        tool(tools, "Compact", 1.65f, mode == Mode.COMPACT, () -> select(Mode.COMPACT));
        tool(tools, "Split", 1.1f, mode == Mode.SPLIT, () -> select(Mode.SPLIT));
        tool(tools, "PC", .85f, full, () -> select(Mode.PC));
        if (full && keys.remote) {
            tool(tools, "Raw", 1, raw, () -> { flush(); raw = !raw; render(); });
        } else {
            tool(tools, symbols ? "ABC" : "123", 1, symbols, () -> {
                symbols = !symbols;
                pad = false;
                render(true);
            });
        }
        tool(tools, "Pad", 1, pad, () -> { pad = !pad; render(!raw); });
        boolean alternate = layout != KeyboardLayout.US;
        KeyboardLayout next = alternate ? KeyboardLayout.US : alternative;
        TextView language = tool(tools, layout.badge, .96f, alternate, () -> changeLayout(next));
        language.setContentDescription(layout.name + ". Switch to " + next.name
                + ". Hold to choose an alternate layout.");
        language.setOnLongClickListener(v -> { pickLayout(); return true; });
        tool(tools, "IME", 1, false, () -> {
            keys.clear();
            flush();
            getSystemService(InputMethodManager.class).showInputMethodPicker();
        });
        tool(tools, "Hide", 1.1f, false, () -> {
            keys.clear();
            flush();
            requestHideSelf(0);
        });

        compositionBar = null;
        if (showBar) {
            compositionBar = new CompositionBar(board,layout,composition,this::commit);
            board.addView(compositionBar,new LinearLayout.LayoutParams(-1,dp(toolbarHeight)));
        }
        for (int i = 0; i < rows.size(); ++i) {
            LinearLayout row = newRow(lineHeight);
            String[] extra = sidePad ? KeyLayout.sidePad(i) : null;
            if (extra == null) {
                addKeys(row, rows.get(i), pad && !sidePad);
            } else {
                addKeys(section(row, 14), rows.get(i), false);
                row.addView(new View(this), new LinearLayout.LayoutParams(dp(6), -1));
                addKeys(section(row, 4), extra, true);
            }
        }
        refresh();
    }

    private LinearLayout section(LinearLayout row, int weight) {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.HORIZONTAL);
        group.setMotionEventSplittingEnabled(true);
        row.addView(group, new LinearLayout.LayoutParams(0, -1, weight));
        return group;
    }

    private void addKeys(LinearLayout row, String[] rowKeys, boolean numeric) {
        boolean wide = getResources().getConfiguration().screenWidthDp >= 550;
        for (String id : rowKeys) {
            if (KeyLayout.GAP.equals(id)) {
                row.addView(new View(this), new LinearLayout.LayoutParams(0, -1,
                        rowKeys.length * (wide ? .32f : .12f)));
                continue;
            }
            float weight = switch (id) {
                case "SPACE" -> numeric ? 1f : mode == Mode.PC ? 4.5f : 2.4f;
                case "ALT_RIGHT" -> layout.altGr ? 1.4f : 1f;
                case "CAPS_LOCK", "SHIFT_LEFT", "SHIFT_RIGHT", "DEL", "ENTER" -> numeric ? 1f : 1.35f;
                default -> 1f;
            };
            TextView button = button(row, weight, rowKeys.length > 12 ? 15 : 18);
            buttons.put(id, button);
            button.setContentDescription(description(id));
            if (raw) bindRaw(button, id);
            else bindText(button, id);
        }
    }

    private void select(Mode choice) {
        mode = choice;
        choices.edit().putString("mode", choice.name()).apply();
        symbols = pad = raw = false;
        render();
    }

    private TextView button(LinearLayout parent, float weight, int font) {
        TextView view = board.newKey();
        view.setTextColor(LIGHT);
        view.setGravity(Gravity.CENTER);
        view.setMaxLines(1);
        view.setHorizontallyScrolling(false);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setAutoSizeTextTypeUniformWithConfiguration(8, font, 1, TypedValue.COMPLEX_UNIT_DIP);
        view.setPadding(0, 0, 0, 0);
        view.setFocusable(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, weight);
        int gap = dp(1.25f);
        params.setMargins(gap, gap, gap, gap);
        parent.addView(view, params);
        return view;
    }

    private void style(TextView button, int color, boolean active) {
        if (button.getTag() instanceof Integer old && old == (active ? ACCENT : color)) return;
        GradientDrawable face = new GradientDrawable();
        face.setCornerRadius(dp(6));
        face.setColor(active ? ACCENT : color);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55ffffff), face, null));
        button.setTextColor(active ? PANEL : LIGHT);
        button.setSelected(active);
        button.setTag(active ? ACCENT : color);
    }

    private TextView tool(LinearLayout row, String label, float width, boolean active, Runnable action) {
        TextView view = button(row, width, 13);
        view.setText(label);
        style(view, TOOL, active);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private void refresh() {
        for (Map.Entry<String, TextView> item : buttons.entrySet()) {
            refreshKey(item.getKey(), item.getValue());
        }
    }

    private void refreshKey(String id, TextView button) {
        boolean altGr = keys.altGr(layout);
        String label = keys.label(id, layout);
        boolean plain = KeyboardLayout.printable(id);
        boolean printable = plain || KeyLayout.literal(id) || KeyLayout.padText(id, layout) != null;
        String glyph = layout.text(id,keys.shifted(),keys.caps,altGr);
        boolean mapped = altGr && glyph != null;
        boolean dim = plain && glyph == null;
        if (!raw && compositionBar == null && !composition.pending().isEmpty() && glyph != null) {
            String result = layout.combined(composition.pending(),glyph);
            if (result.length()==1) {
                label = result;
                mapped = true;
            }
        }
        boolean hint = !raw && !keys.touching() && !keys.armed()
                && KeyLayout.digitHint(id, layout) && !id.equals(label);
        if (hint) {
            // Preserve AZERTY, kana and other native top-row mappings. The small
            // digit is a long-press alternative, never part of the text sent.
            SpannableString face = new SpannableString(label + "\u2009" + id);
            int start = face.length() - 1;
            face.setSpan(new RelativeSizeSpan(.67f),start,face.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            face.setSpan(new SuperscriptSpan(),start,face.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            button.setText(face);
        } else if (!label.contentEquals(button.getText())) button.setText(label);
        String spoken = printable || layout.altGr && id.equals("ALT_RIGHT") ? label : description(id);
        if (hint) spoken += ", hold for " + id;
        if (dim) spoken += altGr ? ", no AltGr symbol" : ", no character";
        if (!spoken.contentEquals(button.getContentDescription())) button.setContentDescription(spoken);
        boolean active = keys.active(id);
        style(button, mapped ? 0xff1d4849 : printable ? FACE : TOOL, active);
        int color = active ? PANEL : mapped ? ACCENT : dim ? 0xff96a4b3 : LIGHT;
        if (button.getCurrentTextColor() != color) button.setTextColor(color);
    }

    private static String description(String name) {
        return switch (name) {
            case "DEL" -> "Backspace";
            case "FORWARD_DEL" -> "Delete";
            case "BREAK" -> "Pause";
            case "SYSRQ" -> "Print screen";
            default -> name.replace("META", "WIN").replace('_', ' ');
        };
    }

    private void type(String name) {
        boolean update = KeyDispatcher.modifier(name) || name.endsWith("_LOCK") || keys.armed();
        String before = composition.pending();
        if (!(name.equals("DEL") && !keys.touching() && !keys.armed() && composition.backspace()))
            keys.press(name, layout);
        if (compositionBar != null) compositionBar.update();
        if (update || (compositionBar == null && !before.equals(composition.pending()))) refresh();
    }

    private void bindText(TextView view, String name) {
        // Retain performClick for accessibility and non-touch activation.
        view.setOnClickListener(v -> type(name));
        if (KeyDispatcher.modifier(name)) {
            view.setOnTouchListener((v, event) -> {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        keys.beginModifier(name);
                        v.setPressed(true);
                        refresh();
                    }
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        boolean outside = event.getX() < 0 || event.getX() >= v.getWidth()
                                || event.getY() < 0 || event.getY() >= v.getHeight();
                        boolean cancelled = outside || event.getActionMasked() == MotionEvent.ACTION_CANCEL;
                        boolean longPress = event.getEventTime() - event.getDownTime()
                                >= ViewConfiguration.getLongPressTimeout();
                        keys.endModifier(name, cancelled, longPress);
                        v.setPressed(false);
                        refresh();
                    }
                }
                return true;
            });
            view.setOnLongClickListener(v -> { keys.modifierAlone(name); refresh(); return true; });
            return;
        }
        // While a modifier is physically held, take the chord at key-down. Android
        // normally posts a click after key-up, by which point the thumb may have lifted.
        view.setOnTouchListener(new View.OnTouchListener() {
            private boolean captured;
            @Override public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    captured = keys.touching();
                    if (captured) {
                        v.setPressed(true);
                        type(name);
                        if (KeyLayout.repeatable(name)) repeat(v, name, ViewConfiguration.getLongPressTimeout());
                    }
                } else if (captured && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
                    v.setPressed(false);
                    captured = false;
                    return true;
                }
                return captured;
            }
        });
        if (KeyLayout.repeatable(name)) {
            view.setOnLongClickListener(v -> { repeat(v, name, 0); return true; });
        } else if (KeyLayout.digitHint(name, layout)) {
            view.setOnLongClickListener(v -> {
                if (keys.armed() || keys.touching()) return false;
                flush();
                commit(name);
                refresh();
                return true;
            });
        }
    }

    private void repeat(View view, String name, int delay) {
        int generation = ++repeatGeneration;
        Runnable action = new Runnable() {
            @Override public void run() {
                if (generation != repeatGeneration || !view.isPressed() || !view.isAttachedToWindow()) return;
                type(name);
                view.postDelayed(this, 62);
            }
        };
        if (delay == 0) action.run();
        else view.postDelayed(action, delay);
    }

    /** In Raw mode use physical down/up timing and allow multiple independently held keys. */
    private void bindRaw(TextView view, String name) {
        view.setOnClickListener(v -> { keys.rawDown(name); keys.up(name); refresh(); });
        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> { keys.rawDown(name); v.setPressed(true); }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { keys.up(name); v.setPressed(false); }
                default -> { return true; }
            }
            if (KeyDispatcher.modifier(name) || name.endsWith("_LOCK")) refresh();
            else refreshKey(name, view);
            return true;
        });
    }

    @Override public void text(String value) {
        commit(composition.feed(value));
    }

    private void flush() {
        commit(composition.finish());
        if (compositionBar != null) compositionBar.update();
    }

    private void commit(String value) {
        if (value.isEmpty()) return;
        InputConnection input = getCurrentInputConnection();
        if (input != null) input.commitText(value, 1);
    }

    @Override public boolean editorAction() {
        flush();
        return sendDefaultEditorAction(true);
    }

    @Override public void key(String name, boolean down) {
        if (down && !composition.pending().isEmpty()) flush();
        InputConnection input = getCurrentInputConnection();
        String mapped = keys.remote ? layout.physical(name) : name;
        // The extra ISO key uses Linux KEY_102ND. Two private software-only
        // scan codes identify positions lacking a dedicated Android key code.
        int scan = switch (mapped) {
            case KeyLayout.ISO -> 86;
            case KeyLayout.ABNT -> 0x10C1;
            case "OEM_8" -> 0x10DF;
            default -> 0;
        };
        if (scan != 0) mapped = "BACKSLASH";
        int code = KeyEvent.keyCodeFromString("KEYCODE_" + mapped);
        if (input == null || code == KEYCODE_UNKNOWN) return;
        long now = SystemClock.uptimeMillis();
        if (down) starts.put(name, now);
        Long start = down ? starts.get(name) : starts.remove(name);
        if (start == null) return;
        int meta = 0;
        for (String held : starts.keySet()) {
            meta |= switch (held) {
                case "SHIFT_LEFT" -> META_SHIFT_LEFT_ON;
                case "SHIFT_RIGHT" -> META_SHIFT_RIGHT_ON;
                case "ALT_LEFT" -> META_ALT_LEFT_ON;
                case "ALT_RIGHT" -> META_ALT_RIGHT_ON;
                case "CTRL_LEFT" -> META_CTRL_LEFT_ON;
                case "CTRL_RIGHT" -> META_CTRL_RIGHT_ON;
                case "META_LEFT" -> META_META_LEFT_ON;
                case "META_RIGHT" -> META_META_RIGHT_ON;
                default -> 0;
            };
        }
        input.sendKeyEvent(new KeyEvent(start, now, down ? ACTION_DOWN : ACTION_UP, code,
                0, KeyEvent.normalizeMetaState(meta), KeyCharacterMap.VIRTUAL_KEYBOARD, scan,
                FLAG_SOFT_KEYBOARD, InputDevice.SOURCE_KEYBOARD));
    }
}
