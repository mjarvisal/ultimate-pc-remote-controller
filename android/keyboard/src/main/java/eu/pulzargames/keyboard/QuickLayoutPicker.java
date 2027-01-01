package eu.pulzargames.keyboard;

import android.content.Context;
import android.graphics.Typeface;
import android.text.BidiFormatter;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

/** In-IME layout choice. No Activity, editor, focus transfer or side effects on the connection. */
final class QuickLayoutPicker extends LinearLayout {
    private static final int PANEL = 0xff10151b, FACE = 0xff1a242e, MINT = 0xff91e4d7;
    private static final int LIGHT = 0xffeef3f9, MUTED = 0xffb5c3d2, SELECTED = 0xff173539;
    private final List<KeyboardLayout> layouts = KeyboardLayout.alternatives();
    private final HorizontalScrollView index;
    private final LinearLayout letters;
    private TextView activeLetter;

    QuickLayoutPicker(Context context, KeyboardLayout currentAlternative,
                      Consumer<KeyboardLayout> onSelect, Runnable onCancel) {
        super(context);
        setOrientation(VERTICAL);
        setBackgroundColor(PANEL);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);

        LinearLayout header = new LinearLayout(context);
        TextView title = label(15, LIGHT);
        title.setText(R.string.pc_keyboard_alternate);
        title.setAccessibilityHeading(true);
        title.setPadding(dp(10), 0, 0, 0);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        header.addView(title, new LayoutParams(0, -1, 1));
        TextView pair = label(14, MINT);
        pair.setText(context.getString(R.string.pc_keyboard_pair, currentAlternative.badge));
        pair.setPadding(dp(8), 0, dp(12), 0);
        header.addView(pair, new LayoutParams(-2, -1));
        TextView cancel = label(14, MINT);
        cancel.setText(R.string.pc_keyboard_cancel);
        cancel.setBackgroundColor(FACE);
        cancel.setOnClickListener(v -> onCancel.run());
        header.addView(cancel, new LayoutParams(dp(76), -1));
        addView(header, new LayoutParams(-1, dp(40)));

        ListView list = new ListView(context);
        list.setAdapter(new LayoutRows(currentAlternative.id));
        list.setOnItemClickListener((parent, view, position, id) -> onSelect.accept(layouts.get(position)));

        // Every represented initial has a direct jump. Narrow screens can swipe the strip.
        index = new HorizontalScrollView(context);
        index.setBackgroundColor(FACE);
        index.setFillViewport(true);
        index.setHorizontalScrollBarEnabled(false);
        index.setHorizontalFadingEdgeEnabled(true);
        index.setFadingEdgeLength(dp(14));
        letters = new LinearLayout(context);
        index.addView(letters, new HorizontalScrollView.LayoutParams(-2, -1));
        int selectedPosition = 0;
        for (int i = 0; i < layouts.size(); ++i) {
            KeyboardLayout layout = layouts.get(i);
            if (layout.id.equals(currentAlternative.id)) selectedPosition = i;
            char initial = initial(i);
            if (i > 0 && initial == initial(i - 1)) continue;
            int first = i;
            TextView letter = label(15, MINT);
            letter.setText(String.valueOf(initial));
            letter.setOnClickListener(v -> list.setSelectionFromTop(first, 0));
            letters.addView(letter, new LayoutParams(dp(36), -1, 1));
        }
        addView(index, new LayoutParams(-1, dp(36)));
        addView(list, new LayoutParams(-1, 0, 1));
        list.setSelectionFromTop(selectedPosition, 0);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {}
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {
                if (visible > 0) highlight(initial(first));
            }
        });
    }

    private char initial(int position) {
        return Character.toUpperCase(layouts.get(position).name.charAt(0));
    }

    private void highlight(char initial) {
        if (activeLetter != null && activeLetter.getText().charAt(0) == initial) return;
        for (int i = 0; i < letters.getChildCount(); ++i) {
            TextView letter = (TextView) letters.getChildAt(i);
            if (letter.getText().charAt(0) != initial) continue;
            if (activeLetter != null) {
                activeLetter.setTextColor(MINT);
                activeLetter.setBackgroundColor(FACE);
            }
            activeLetter = letter;
            letter.setTextColor(PANEL);
            letter.setBackgroundColor(MINT);
            index.post(() -> {
                if (activeLetter == letter)
                    index.scrollTo(letter.getLeft() - (index.getWidth() - letter.getWidth()) / 2, 0);
            });
            return;
        }
    }

    private final class LayoutRows extends BaseAdapter {
        private final String selectedId;
        LayoutRows(String selectedId) { this.selectedId = selectedId; }
        @Override public int getCount() { return layouts.size(); }
        @Override public KeyboardLayout getItem(int position) { return layouts.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            TextView row;
            if (recycled instanceof TextView existing) row = existing;
            else {
                row = label(15, LIGHT);
                row.setTypeface(Typeface.DEFAULT);
                row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(6), dp(14), dp(6));
                row.setMinHeight(dp(48));
            }
            KeyboardLayout layout = getItem(position);
            boolean selected = layout.id.equals(selectedId);
            String nativeName = layout.nativeName();
            String detail = nativeName.equalsIgnoreCase(layout.name) ? layout.tag : nativeName;
            SpannableStringBuilder text = new SpannableStringBuilder();
            text.append(selected ? "✓  " : "").append(layout.badge);
            text.setSpan(new ForegroundColorSpan(MINT), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new StyleSpan(Typeface.BOLD), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.append("    ").append(layout.name);
            int start = text.length();
            text.append("   ·   ").append(BidiFormatter.getInstance(false).unicodeWrap(detail));
            text.setSpan(new ForegroundColorSpan(MUTED), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new RelativeSizeSpan(.9f), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            row.setText(text);
            row.setContentDescription(selected
                    ? getContext().getString(R.string.pc_keyboard_selected) + ", " + layout.name + ", " + detail
                    : null);
            row.setBackgroundColor(selected ? SELECTED : 0x00000000);
            return row;
        }
    }

    private TextView label(int size, int color) {
        TextView view = new TextView(getContext());
        view.setTextColor(color);
        view.setTextSize(size);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
