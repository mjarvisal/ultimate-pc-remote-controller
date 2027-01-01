package eu.pulzargames.remote;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** Floating palette. Nothing in this class sends drawing commands to the PC. */
final class InkMenu {
    private static final int PAPER = 0xff17232d, SOFT = 0xff253440, MINT = 0xff93e7d6;
    private static final int[] COLORS = {
        0xfffc5c71, 0xffffa53e, 0xffffde62, 0xff93e7d6,
        0xff58a6ff, 0xffbd91ff, 0xff151923, 0xfff8fbff
    };
    private static final String[] NAMES = {"Coral", "Orange", "Yellow", "Mint",
            "Blue", "Violet", "Black", "White"};

    private final MainActivity a;
    private final InkLayer ink;
    private final RemotePad pad;
    private final SharedPreferences prefs;
    private Dialog panel;

    InkMenu(MainActivity activity, RemotePad pad, InkLayer ink) {
        this.a = activity;
        this.pad = pad;
        this.ink = ink;
        prefs = a.getSharedPreferences("local_pen", Context.MODE_PRIVATE);
        ink.style = InkLayer.Style.values()[read("style", ink.style.ordinal(), 0, InkLayer.Style.values().length - 1)];
        ink.lifetime = InkLayer.Lifetime.values()[read("life", ink.lifetime.ordinal(), 0, InkLayer.Lifetime.values().length - 1)];
        ink.color = prefs.getInt("color", ink.color);
        ink.widthDp = read("width", ink.widthDp, 1, 24);
        ink.delayMs = read("delay", ink.delayMs, 0, 10000);
        ink.fadeMs = read("duration", ink.fadeMs, 200, 5000);
    }

    private int read(String key, int fallback, int low, int high) {
        return Math.max(low, Math.min(high, prefs.getInt(key, fallback)));
    }

    void dismiss() {
        if (panel != null) panel.dismiss();
    }

    void show() {
        if (panel != null || pad.mode != RemotePad.Mode.DRAW || !a.link.connected()) return;
        pad.cancelContacts();
        Dialog dialog = new Dialog(a, android.R.style.Theme_Material_Dialog_NoActionBar);
        panel = dialog;
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(d -> {
            if (panel == dialog) panel = null;
            prefs.edit().putInt("style", ink.style.ordinal()).putInt("color", ink.color)
                    .putInt("life", ink.lifetime.ordinal()).putInt("width", ink.widthDp)
                    .putInt("delay", ink.delayMs).putInt("duration", ink.fadeMs).apply();
        });

        LinearLayout card = column();
        card.setBackground(round(PAPER, 22));
        card.setPadding(dp(16), dp(6), dp(16), dp(8));
        LinearLayout header = row(card);
        header.addView(label("Local pen", 21, true), weight());
        header.addView(button("Done", MINT, dialog::dismiss));
        ScrollView scroll = new ScrollView(a);
        card.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout body = column();
        scroll.addView(body);
        TextView note = label("This ink appears only on your phone. Choose the Windows brush in your PC app.", 14, false);
        note.setPadding(0, 0, 0, dp(12));
        body.addView(note);

        LinearLayout tools = column(), timing = column();
        body.addView(segments(new String[]{"Fade", "Keep", "Off"}, ink.lifetime.ordinal(), n -> {
            ink.lifetime = InkLayer.Lifetime.values()[n];
            tools.setVisibility(ink.lifetime == InkLayer.Lifetime.OFF ? View.GONE : View.VISIBLE);
            timing.setVisibility(ink.lifetime == InkLayer.Lifetime.FADE ? View.VISIBLE : View.GONE);
            resize();
            a.controls.pen.invalidate();
        }));
        body.addView(tools);
        tools.setVisibility(ink.lifetime == InkLayer.Lifetime.OFF ? View.GONE : View.VISIBLE);
        heading(tools, "Brush");
        Sample sample = new Sample();
        tools.addView(segments(new String[]{"Pen", "Marker", "Dashed"}, ink.style.ordinal(), n -> {
            ink.style = InkLayer.Style.values()[n];
            sample.invalidate();
        }));
        tools.addView(sample, new LinearLayout.LayoutParams(-1, dp(64)));
        Button[] swatches = new Button[COLORS.length];
        LinearLayout line = null;
        for (int i = 0; i < COLORS.length; i++) {
            int k = i;
            if (i % 4 == 0) line = row(tools);
            Button b = button("", Color.WHITE, () -> {
                ink.color = COLORS[k];
                updateSwatches(swatches);
                sample.invalidate();
                a.controls.pen.invalidate();
            });
            b.setContentDescription(NAMES[i]);
            b.setPadding(0, 0, 0, 0);
            b.setMinimumWidth(0);
            line.addView(b, weight());
            swatches[i] = b;
        }
        updateSwatches(swatches);
        slider(tools, "Width", 1, 24, ink.widthDp, n -> n + " dp", n -> {
            ink.widthDp = n;
            sample.invalidate();
        });
        tools.addView(timing);
        timing.setVisibility(ink.lifetime == InkLayer.Lifetime.FADE ? View.VISIBLE : View.GONE);
        slider(timing, "Delay after lift", 0, 100, ink.delayMs / 100, InkMenu::seconds, n -> ink.delayMs = 100 * n);
        slider(timing, "Fade time", 2, 50, ink.fadeMs / 100, InkMenu::seconds, n -> ink.fadeMs = 100 * n);

        body.addView(label("Changes apply to new strokes.", 13, false));
        LinearLayout actions = row(body);
        actions.addView(button("Reset zoom", MINT, () -> {
            dialog.dismiss();
            pad.resetZoom();
        }), weight());
        actions.addView(button("Preview settings", MINT, () -> {
            dialog.dismiss();
            a.showPreviewSettings();
        }), weight());

        Button clear = button("Clear all local ink", 0xffffb1ae, () -> {
            ink.clear();
            pad.invalidate();
            dialog.dismiss();
        });
        clear.setBackground(round(0xff402b32, 13));
        clear.setEnabled(!ink.empty());
        clear.setAlpha(clear.isEnabled() ? 1f : .45f);
        card.addView(clear);
        dialog.setContentView(card);
        Window window = dialog.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(.25f);
        window.setGravity(Gravity.TOP | Gravity.START);
        resize();
        dialog.show();
    }

    void resize() {
        if (panel == null) return;
        Window window = panel.getWindow();
        int height = switch (ink.lifetime) {
            case FADE -> 740;
            case KEEP -> 600;
            case OFF -> 330;
        };
        WindowManager.LayoutParams layout = window.getAttributes();
        layout.x = dp(12);
        layout.y = dp(10);
        layout.width = Math.min(dp(370), Math.max(1, pad.getWidth() - dp(24)));
        layout.height = Math.min(dp(height), Math.max(dp(180), pad.getHeight() - dp(20)));
        window.setAttributes(layout);
    }

    private int dp(int value) { return a.dp(value); }

    private static String seconds(int tenths) {
        return String.format(Locale.getDefault(), "%.1f s", tenths / 10f);
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable r = new GradientDrawable();
        r.setCornerRadius(dp(radius));
        r.setColor(color);
        return r;
    }

    private LinearLayout column() {
        LinearLayout out = new LinearLayout(a);
        out.setOrientation(LinearLayout.VERTICAL);
        return out;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout out = new LinearLayout(a);
        out.setOrientation(LinearLayout.HORIZONTAL);
        out.setGravity(Gravity.CENTER_VERTICAL);
        out.setBaselineAligned(false);
        parent.addView(out);
        return out;
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, -2, 1);
    }

    private TextView label(String name, int size, boolean bold) {
        TextView label = new TextView(a);
        label.setText(name);
        label.setTextSize(size);
        label.setTextColor(bold ? 0xfff3f7fa : 0xffbed0db);
        if (bold) label.setTypeface(Typeface.DEFAULT_BOLD);
        return label;
    }

    private void heading(LinearLayout parent, String name) {
        TextView title = label(name, 15, true);
        title.setPadding(0, dp(10), 0, dp(6));
        parent.addView(title);
    }

    private Button button(String text, int color, Runnable listener) {
        Button b = new Button(a, null, android.R.attr.borderlessButtonStyle);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(15);
        b.setTextColor(color);
        b.setMinHeight(dp(48));
        b.setMinWidth(0);
        b.setPadding(dp(6), dp(4), dp(6), dp(4));
        b.setOnClickListener(v -> listener.run());
        return b;
    }

    private LinearLayout segments(String[] options, int index, IntConsumer changed) {
        LinearLayout bar = new LinearLayout(a);
        bar.setBaselineAligned(false);
        bar.setBackground(round(SOFT, 14));
        bar.setPadding(dp(3), dp(3), dp(3), dp(3));
        Button[] buttons = new Button[options.length];
        IntConsumer select = selected -> {
            for (int i = 0; i < buttons.length; i++) {
                Button b = buttons[i];
                boolean active = i == selected;
                b.setBackground(round(active ? MINT : Color.TRANSPARENT, 11));
                b.setTextColor(active ? 0xff0c2522 : 0xfff0f7f9);
                b.setSelected(active);
            }
        };
        for (int i = 0; i < options.length; i++) {
            int k = i;
            buttons[i] = button(options[i], MINT, () -> { select.accept(k); changed.accept(k); });
            bar.addView(buttons[i], weight());
        }
        select.accept(index);
        return bar;
    }

    private void updateSwatches(Button[] swatches) {
        for (int i = 0; i < swatches.length; i++) {
            boolean active = COLORS[i] == ink.color;
            Button b = swatches[i];
            b.setSelected(active);
            GradientDrawable fill = round(COLORS[i], 11);
            fill.setStroke(dp(active ? 2 : 1), active ? Color.WHITE : 0x55ffffff);
            b.setBackground(new InsetDrawable(fill, dp(3), dp(4), dp(3), dp(4)));
            b.setText(active ? "✓" : "");
            b.setTextSize(19);
            b.setTextColor(COLORS[i] == 0xff151923 ? Color.WHITE : 0xff0c1117);
        }
    }

    private void slider(LinearLayout parent, String title, int min, int max, int value,
                        IntFunction<String> format, IntConsumer onChange) {
        LinearLayout line = row(parent);
        TextView name = label(title, 15, true);
        name.setPadding(0, dp(9), 0, 0);
        line.addView(name, weight());
        TextView number = label(format.apply(value), 15, true);
        number.setPadding(0, dp(9), 0, 0);
        number.setTextColor(MINT);
        line.addView(number);
        SeekBar bar = new SeekBar(a);
        bar.setContentDescription(title);
        bar.setMinimumHeight(dp(48));
        bar.setMin(min);
        bar.setMax(max);
        bar.setProgress(value);
        bar.setKeyProgressIncrement(1);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean user) {
                number.setText(format.apply(progress));
                onChange.accept(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        parent.addView(bar);
    }

    // Preview the current nib on dark and light backgrounds, without capturing any desktop content.
    private final class Sample extends View {
        private final Path path = new Path();
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Sample() { super(a); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), mid = h / 2;
            p.setColor(0xff091019);
            c.drawRoundRect(0, dp(7), w, h - dp(7), dp(12), dp(12), p);
            p.setColor(0xffeff3f6);
            c.drawRoundRect(w / 2, dp(7), w, h - dp(7), dp(12), dp(12), p);
            c.drawRect(w / 2, dp(7), w / 2 + dp(14), h - dp(7), p);
            path.rewind();
            path.moveTo(dp(20), mid);
            path.cubicTo(.20f * w, 0, .32f * w, h, .50f * w, mid);
            path.cubicTo(.69f * w, 0, .75f * w, h, w - dp(20), mid);
            c.drawPath(path, InkLayer.brush(ink.style, ink.color, dp(ink.widthDp)));
        }
    }
}
