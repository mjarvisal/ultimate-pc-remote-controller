package eu.pulzargames.remote;

import android.graphics.Rect;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** One thumb can aim and reposition at the same time. Only a short, still press clicks. */
final class AirButton implements View.OnTouchListener {
    static final String LABEL = "Air mouse. Tap to left-click, hold to aim, drag to move button";
    private static final String X = "airButtonX", Y = "airButtonY";
    private final MainActivity activity;
    private final Controls root;
    private final View button;
    private final AirButtonLayout bounds;
    private final int slop;
    private int pointer = -1;
    private float grabX, grabY, downX, downY;
    private boolean dragged, resized, online, listening;

    AirButton(MainActivity activity, Controls root) {
        this.activity = activity;
        this.root = root;
        button = root.air;
        bounds = new AirButtonLayout(activity.dp(2));
        slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        button.setOnTouchListener(this);
        button.setOnClickListener(v -> {
            if (root.buttonMotion.configured() || root.virtualPad.engaged()) return;
            if (!activity.link.connected()) root.pad.offlineHint();
            else root.pad.clickButton(1);
        });
    }

    void layout(int left, int top, int right, int bottom, int homeX, int homeY) {
        int size = button.getMeasuredWidth();
        if (root.virtualPad.motion.configured()) {
            // The overlay reserves its own centre position. A physical pad
            // uses the saved thumb position for HOLD and ZERO.
            button.layout(homeX,homeY,homeX+size,homeY+size);
            return;
        }
        Rect travel = bounds.travel;
        if (pointer != -1 && (travel.left != left || travel.top != top ||
                travel.right != right-size+1 || travel.bottom != bottom-size+1)) {
            // Keep aiming through folds and IME changes. The old grab offset
            // is no longer valid, so wait for a fresh touch to move or click.
            resized = true;
            dragged = false;
            activity.air.dismissTap();
        }
        bounds.reset(left,top,right,bottom,size,homeX,homeY);
        bounds.exclude(root.menu);
        bounds.exclude(root.keyboard);
        bounds.exclude(root.pen);
        root.pad.reservePreview(bounds);
        root.virtualPad.reserveControls(bounds);
        if (dragged) {
            bounds.place(button,button.getLeft(),button.getTop());
        } else if (activity.prefs.contains(X)) {
            float x = activity.prefs.getFloat(X,0), y = activity.prefs.getFloat(Y,1);
            bounds.place(button,travel.left + Math.round((root.leftHanded ? 1-x : x)*(travel.width()-1)),
                    travel.top + Math.round(y*(travel.height()-1)));
        } else bounds.place(button,homeX,homeY);
    }

    void resetPosition() {
        activity.prefs.edit().remove(X).remove(Y).apply();
        root.requestLayout();
        activity.toast("Air mouse position reset");
    }

    private void savePosition() {
        Rect travel = bounds.travel;
        float x = (button.getLeft()-travel.left) / (float)Math.max(1,travel.width()-1);
        float y = (button.getTop()-travel.top) / (float)Math.max(1,travel.height()-1);
        activity.prefs.edit().putFloat(X,root.leftHanded ? 1-x : x).putFloat(Y,y).apply();
    }

    void cancel() {
        pointer = -1;
        activity.air.stop();
        button.setPressed(false);
        if (dragged) root.requestLayout();
        dragged = resized = false;
    }

    @Override public boolean onTouch(View v, MotionEvent e) {
        int action = e.getActionMasked();
        GamepadMotion motion = root.buttonMotion;
        if (motion.configured()) {
            if (action == MotionEvent.ACTION_DOWN) {
                v.setPressed(true);
                motion.button(true);
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                motion.button(false);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            if (root.virtualPad.engaged()) return true;
            pointer = e.getPointerId(0);
            grabX = e.getX();
            grabY = e.getY();
            downX = v.getLeft() + grabX;
            downY = v.getTop() + grabY;
            online = activity.link.connected();
            listening = online && activity.air.startPress(e.getEventTime());
            v.setPressed(true);
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            return true;
        }
        if (pointer == -1) return true;
        int i = e.findPointerIndex(pointer);
        if (action == MotionEvent.ACTION_CANCEL || i < 0 ||
                (Build.VERSION.SDK_INT >= 33 && (e.getFlags() & MotionEvent.FLAG_CANCELED) != 0)) {
            cancel();
            return true;
        }
        boolean up = action == MotionEvent.ACTION_UP ||
                (action == MotionEvent.ACTION_POINTER_UP && e.getActionIndex() == i);
        if (resized) {
            if (up) cancel();
            return true;
        }
        if (action != MotionEvent.ACTION_MOVE && !up) return true;
        // Child-local coordinates change after each move. Add the current
        // origin before subtracting the original grab offset.
        float x = v.getLeft()+e.getX(i), y = v.getTop()+e.getY(i);
        if (!dragged && Math.hypot(x-downX,y-downY) > slop) {
            dragged = true;
            activity.air.dismissTap();
        }
        if (dragged) bounds.place(v,Math.round(x-grabX),Math.round(y-grabY));
        if (up) {
            boolean tap = !dragged && online && activity.air.canTap(e.getEventTime());
            if (dragged) savePosition();
            else if (!online) root.pad.offlineHint();
            else if (!tap && !listening) activity.toast("Gyroscope unavailable");
            cancel();
            if (tap && activity.link.connected()) v.performClick();
        }
        return true;
    }
}
