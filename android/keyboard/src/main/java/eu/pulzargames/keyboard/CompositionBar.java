package eu.pulzargames.keyboard;

import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

/** A fixed number of views even for long lists of homophones. */
final class CompositionBar extends LinearLayout {
    private static final int LIGHT = 0xfff2f6fa, MINT = 0xff91e4d7, DARK = 0xff1a222d;
    private final KeyboardLayout layout;
    private final KeyboardPanel board;
    private final Composition input;
    private final Consumer<String> commit;
    private final int pageSize;
    private int start;
    private String lastPending;

    CompositionBar(KeyboardPanel board, KeyboardLayout layout, Composition input, Consumer<String> commit) {
        super(board.getContext());
        this.board = board;
        this.layout = layout;
        this.input = input;
        this.commit = commit;
        setOrientation(HORIZONTAL);
        setBackgroundColor(DARK);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        pageSize = Math.max(4, Math.min(16,(getResources().getConfiguration().screenWidthDp-142)/44));
        update();
    }

    void update() {
        if (input.pending().equals(lastPending)) return;
        lastPending = input.pending();
        start = 0;
        showPage();
    }

    private void cell(String label, String accessible, float weight, int font, boolean accent, Runnable click) {
        TextView view = click == null ? new TextView(getContext()) : board.newKey();
        view.setText(label);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setMaxLines(1);
        view.setAutoSizeTextTypeUniformWithConfiguration(9,font,1,TypedValue.COMPLEX_UNIT_DIP);
        view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        view.setTextColor(accent ? MINT : LIGHT);
        view.setContentDescription(accessible);
        if (click != null) {
            view.setFocusable(true);
            view.setOnClickListener(v -> {
                if (v.isAttachedToWindow()) click.run();
            });
            view.setBackgroundResource(android.R.drawable.list_selector_background);
        }
        addView(view,new LayoutParams(0,-1,weight));
    }

    private void showPage() {
        removeAllViews();
        if (lastPending.isEmpty()) {
            String hint = layout.chinese ? "Pinyin   ·   v = ü    ·    Space selects the first character"
                    : layout.hangul ? "Hangul   ·   Tap the syllable here to commit"
                    : "Kana   ·   AltGr for katakana    ·    Tap here to commit";
            cell(hint,hint,1,14,false,null);
            return;
        }
        String candidates = input.candidates();
        Runnable send = () -> { commit.accept(input.finish()); update(); };
        cell(lastPending + "  ✓","Commit " + lastPending,2,20,true,send);
        if (!layout.chinese) return;
        if (candidates.isEmpty()) {
            cell("Continue typing or edit Pinyin","No candidates",5,13,false,null);
            return;
        }
        int count = candidates.codePointCount(0,candidates.length());
        if (count > pageSize) cell(start == 0 ? "" : "‹","Previous choices",1,22,true,
                start == 0 ? null : () -> { start -= pageSize; showPage(); });
        int offset = candidates.offsetByCodePoints(0,start);
        for (int i=0; i<pageSize && offset<candidates.length(); i++) {
            int end = candidates.offsetByCodePoints(offset,1);
            String candidate = candidates.substring(offset,end);
            cell(candidate,candidate,1,22,start+i==0,() -> { commit.accept(input.choose(candidate)); update(); });
            offset = end;
        }
        boolean more = start + pageSize < count;
        if (count > pageSize) cell(more ? "›" : "","Next choices",1,22,true,
                more ? () -> { start += pageSize; showPage(); } : null);
    }
}
