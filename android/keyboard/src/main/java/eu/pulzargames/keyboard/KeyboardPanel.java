package eu.pulzargames.keyboard;

import android.content.Context;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Wrap-content IME surface. Reserve space below the keys for system-owned controls. */
final class KeyboardPanel extends LinearLayout implements ViewTreeObserver.OnPreDrawListener {
    private final int edge, bottom;
    private final Rect bounds = new Rect();
    private final KeyboardPreferences preferences;

    KeyboardPanel(Context context, int edge, int bottom) {
        super(context);
        preferences = KeyboardPreferences.of(context);
        this.edge = edge;
        this.bottom = bottom;
        setOrientation(VERTICAL);
        setMotionEventSplittingEnabled(true);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setPadding(edge, edge, edge, bottom);
    }

    TextView newKey() {
        TextView key = new TextView(getContext()) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                boolean handled = super.dispatchTouchEvent(event);
                // Split touch delivers a separate DOWN to each key in a chord.
                // Repeats and generated clicks never go through this path.
                if (handled && isEnabled() && event.getActionMasked() == MotionEvent.ACTION_DOWN
                        && preferences.vibrateOnKeypress()) {
                    KeyboardPanel.this.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_PRESS);
                }
                return handled;
            }
        };
        // The panel gives the single press pulse. Suppress Android's extra
        // long-click pulse on keys with auto-repeat or a secondary action.
        key.setHapticFeedbackEnabled(false);
        return key;
    }

    @SuppressWarnings("deprecation") // Android 10 predates typed insets.
    private static Insets controls(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // The IME switcher/hide strip can be a caption bar taller than
            // the gesture handle. Use the union, excluding our own IME height.
            return insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.tappableElement() | WindowInsets.Type.mandatorySystemGestures());
        }
        return Insets.max(insets.getSystemWindowInsets(),
                Insets.max(insets.getTappableElementInsets(), insets.getMandatorySystemGestureInsets()));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(this);
        requestApplyInsets();
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(this);
        super.onDetachedFromWindow();
    }

    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        fitWindow(insets);
        return insets;
    }

    @Override public boolean onPreDraw() {
        // A parent may consume the insets or resize after dispatch. Wait until
        // layout is complete so a padding change can request a new measure pass.
        // Skip the stale frame once if we had to change the keyboard height.
        return !fitWindow(null);
    }

    private boolean fitWindow(WindowInsets dispatched) {
        if (getHeight() > 0 && getRootView() instanceof ViewGroup root && root != this) {
            WindowInsets window = root.getRootWindowInsets();
            if (window != null) {
                Insets area = controls(window);
                getDrawingRect(bounds);
                root.offsetDescendantRectToMyCoords(this, bounds);
                // A parent may already clear some or all of a bar.
                return reserve(area.left - bounds.left, area.right - (root.getWidth() - bounds.right),
                        area.bottom - (root.getHeight() - bounds.bottom));
            }
        }
        // Use the dispatched insets until we have actual window geometry.
        if (dispatched == null) return false;
        Insets area = controls(dispatched);
        return reserve(area.left, area.right, area.bottom);
    }

    private boolean reserve(int left, int right, int below) {
        int l = edge + Math.max(0, left);
        int r = edge + Math.max(0, right);
        int b = bottom + Math.max(0, below);
        if (getPaddingLeft() == l && getPaddingRight() == r && getPaddingBottom() == b) return false;
        setPadding(l, edge, r, b);
        return true;
    }
}
