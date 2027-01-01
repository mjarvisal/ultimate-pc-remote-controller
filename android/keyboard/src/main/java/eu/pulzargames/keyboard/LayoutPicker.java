package eu.pulzargames.keyboard;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.BidiFormatter;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** A full-height picker shared by the standalone and bundled keyboard settings. */
final class LayoutPicker extends LinearLayout {
    private static final int PANEL = 0xff10151b, LIGHT = 0xffeef3f9, MINT = 0xff91e4d7, MUTED = 0xffb5c3d2;
    // Fold accents for searches like "francais", retaining Indic vowels and other script marks.
    private static final Pattern MARKS = Pattern.compile("[\\u0300-\\u036f]+");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}\\p{M}]+");
    private final Activity host;
    private final EditText search;
    private final ListView list;
    private final String selectedId;
    private final List<Entry> all = new ArrayList<>(), shown = new ArrayList<>();
    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return shown.size(); }
        public Entry getItem(int position) { return shown.get(position); }
        public long getItemId(int position) { return position; }

        public View getView(int position, View recycled, ViewGroup parent) {
            Row row = recycled instanceof Row old ? old : new Row();
            row.bind(getItem(position));
            return row;
        }
    };

    LayoutPicker(Activity host, Bundle state) {
        super(host);
        this.host = host;
        selectedId = KeyboardPreferences.of(host).alternative().id;
        setBackgroundColor(PANEL);
        setFocusableInTouchMode(true);
        setOrientation(VERTICAL);
        int edge = Math.max(dp(16), (getResources().getDisplayMetrics().widthPixels - dp(576)) / 2);
        LinearLayout page = new LinearLayout(host);
        page.setOrientation(VERTICAL);
        page.setPadding(edge, 0, edge, 0);
        addView(page, new LayoutParams(-1, -1));

        LinearLayout heading = new LinearLayout(host);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label(20, LIGHT);
        title.setText(R.string.pc_keyboard_alternate);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setAccessibilityHeading(true);
        heading.addView(title, new LayoutParams(0, -2, 1));
        Button cancel = new Button(host, null, android.R.attr.borderlessButtonStyle);
        cancel.setAllCaps(false);
        cancel.setText(R.string.pc_keyboard_cancel);
        cancel.setTextColor(MINT);
        cancel.setMinHeight(dp(48));
        cancel.setOnClickListener(v -> host.finish());
        heading.addView(cancel);
        page.addView(heading);

        LinearLayout bar = new LinearLayout(host);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xff1a242e);
        search = new EditText(host);
        search.setHint(R.string.pc_keyboard_search);
        search.setHintTextColor(MUTED);
        search.setTextColor(LIGHT);
        search.setTextSize(15);
        search.setBackground(null);
        search.setPadding(dp(12), dp(8), dp(4), dp(8));
        search.setSingleLine(true);
        search.setMinHeight(dp(48));
        search.setSaveEnabled(false);
        search.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        bar.addView(search, new LayoutParams(0, -2, 1));
        Button clear = new Button(host, null, android.R.attr.borderlessButtonStyle);
        clear.setText("×");
        clear.setTextSize(22);
        clear.setTextColor(MINT);
        clear.setContentDescription(host.getString(R.string.pc_keyboard_clear));
        clear.setVisibility(GONE);
        clear.setOnClickListener(v -> search.getText().clear());
        bar.addView(clear, new LayoutParams(dp(48), dp(48)));
        page.addView(bar);

        int current = 0;
        for (KeyboardLayout layout : KeyboardLayout.alternatives()) all.add(new Entry(layout));
        for (int i = 0; i < all.size(); i++)
            if (all.get(i).layout.id.equals(selectedId)) current = i;

        TextView empty = label(16, MUTED);
        empty.setText(R.string.pc_keyboard_empty);
        empty.setGravity(Gravity.CENTER);
        empty.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(empty, new LayoutParams(-1, 0, 1));
        list = new ListView(host);
        list.setEmptyView(empty);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            KeyboardPreferences.of(host).choose(shown.get(position).layout);
            host.finish();
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL && search.hasFocus()) {
                    host.getSystemService(InputMethodManager.class)
                            .hideSoftInputFromWindow(search.getWindowToken(), 0);
                }
            }
            @Override public void onScroll(AbsListView v, int first, int visible, int total) {}
        });
        page.addView(list, new LayoutParams(-1, 0, 1));

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                clear.setVisibility(s.length() == 0 ? GONE : VISIBLE);
                filter(s.toString());
            }
        });
        requestFocus();
        if (state == null) {
            filter("");
            list.setSelection(Math.max(0, current - 1));
        } else {
            search.setText(state.getString("query", ""));
            search.setSelection(search.length());
            list.setSelectionFromTop(state.getInt("first"), state.getInt("offset"));
        }
    }

    void save(Bundle state) {
        state.putString("query", search.getText().toString());
        state.putInt("first", list.getFirstVisiblePosition());
        if (list.getChildCount() != 0) state.putInt("offset", list.getChildAt(0).getTop());
    }

    private static String normalize(String text) {
        String decomposed = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        return SEPARATORS.matcher(MARKS.matcher(decomposed).replaceAll("")).replaceAll(" ").trim();
    }

    private void filter(String query) {
        String[] terms = normalize(query).split(" ");
        shown.clear();
        entries: for (Entry entry : all) {
            for (String term : terms) if (!entry.index.contains(term)) continue entries;
            shown.add(entry);
        }
        adapter.notifyDataSetChanged();
        list.setSelection(0);
    }

    private static final class Entry {
        final KeyboardLayout layout;
        final String detail, index;
        Entry(KeyboardLayout layout) {
            this.layout = layout;
            String name = layout.nativeName();
            detail = name.isEmpty() || name.equalsIgnoreCase(layout.name) ? layout.tag
                    : BidiFormatter.getInstance(false).unicodeWrap(name) + "  ·  " + layout.tag;
            Locale locale = Locale.forLanguageTag(layout.tag);
            index = normalize(layout.name + " " + name + " " + layout.tag + " " + layout.badge
                    + " " + layout.tag.replace("-", "") + " " + locale.getDisplayName()
                    + " " + locale.getDisplayName(Locale.ENGLISH));
        }
    }

    private final class Row extends LinearLayout {
        final TextView badge = label(14, MINT), name = label(17, LIGHT);
        final TextView detail = label(14, MUTED), hint = label(13, MUTED), check = label(21, MINT);

        Row() {
            super(host);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(0, dp(11), dp(6), dp(11));
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setGravity(Gravity.CENTER);
            addView(badge, new LayoutParams(dp(56), -2));
            LinearLayout lines = new LinearLayout(host);
            lines.setOrientation(VERTICAL);
            lines.setPadding(dp(6), 0, dp(4), 0);
            lines.addView(name);
            lines.addView(detail);
            lines.addView(hint);
            addView(lines, new LayoutParams(0, -2, 1));
            check.setText("✓");
            check.setContentDescription(host.getString(R.string.pc_keyboard_selected));
            addView(check);
        }

        void bind(Entry entry) {
            KeyboardLayout layout = entry.layout;
            boolean selected = layout.id.equals(selectedId);
            badge.setText(layout.badge);
            name.setText(layout.name);
            detail.setText(entry.detail);
            hint.setText(layout.hint);
            hint.setVisibility(layout.hint.isEmpty() ? GONE : VISIBLE);
            check.setVisibility(selected ? VISIBLE : INVISIBLE);
            setBackgroundColor(selected ? 0xff173539 : 0x00000000);
            setActivated(selected);
        }
    }

    private TextView label(int size, int color) {
        TextView view = new TextView(host);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
