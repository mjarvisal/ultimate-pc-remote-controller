package eu.pulzargames.remote;

import android.content.SharedPreferences;
import android.view.*;
import android.widget.Toast;

/** Only this surface targets the TV. No synthesized motion passes through the PC's Link. */
final class TvNavigation implements View.OnTouchListener {
    private final float scrollGain, pointerGain;
    private final boolean naturalScroll;
    private final TvClient client;
    private final AirMouse aim;
    private final int slop;
    private final View hold;
    private float startX, startY, x, y, scroll;
    private boolean moved, multi, aiming;
    private final Runnable begin;

    TvNavigation(SharedPreferences prefs, TvClient client, View pad, View hold) {
        scrollGain = prefs.getInt("scrollSpeed", 100) / 100f;
        pointerGain = prefs.getInt("speed", 100) / 100f;
        naturalScroll = prefs.getBoolean("scroll", true);
        this.client = client;
        this.hold = hold;
        slop = ViewConfiguration.get(pad.getContext()).getScaledTouchSlop();
        aim = new AirMouse(hold, () -> client.pointerReady && hold.hasWindowFocus(), client::move);
        begin = () -> {
            if (!hold.isPressed() || !hold.hasWindowFocus() || !client.pointerReady) return;
            aiming = true;
            aim.point = prefs.getBoolean("point", true);
            aim.gain = prefs.getInt("gyro", 100) / 100f;
            aim.loadDirections(prefs);
            if (!aim.start()) Toast.makeText(hold.getContext(), "No motion sensor. Use the touchpad.", Toast.LENGTH_SHORT).show();
        };
        hold.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    v.setPressed(true);
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    hold.postDelayed(begin, 500);
                }
                case MotionEvent.ACTION_UP -> {
                    boolean click = v.isPressed() && !aiming;
                    stop();
                    if (click) v.performClick();
                }
                case MotionEvent.ACTION_CANCEL -> stop();
            }
            return true;
        });
        pad.setOnTouchListener(this);
    }

    void stop() {
        hold.removeCallbacks(begin);
        hold.setPressed(false);
        aim.stop();
        aiming = false;
    }

    @Override public boolean onTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                v.getParent().requestDisallowInterceptTouchEvent(true);
                startX = x = e.getX();
                startY = y = e.getY();
                moved = multi = false;
                scroll = 0;
            }
            case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                multi = true;
                y = e.getY();
            }
            case MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                float dx = e.getX() - startX, dy = e.getY() - startY;
                boolean up = e.getActionMasked() == MotionEvent.ACTION_UP;
                if (multi) {
                    if (e.getPointerCount() == 2 && client.pointerReady) {
                        scroll += (y - e.getY()) * scrollGain;
                        if (Math.abs(scroll) >= Math.round(14 * v.getResources().getDisplayMetrics().density)) {
                            client.scroll((scroll > 0) == naturalScroll ? 1 : -1);
                            scroll = 0;
                        }
                        y = e.getY();
                    }
                } else if (!moved && Math.hypot(dx, dy) < slop) {
                    if (up) v.performClick();
                } else {
                    moved = true;
                    if (client.pointerReady) {
                        float gain = pointerGain;
                        int mx = Math.round((e.getX()-x)*gain);
                        int my = Math.round((e.getY()-y)*gain);
                        if (mx != 0 || my != 0) {
                            client.move(mx, my);
                            x += mx / gain;
                            y += my / gain;
                        }
                    } else if (up) {
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        client.key(Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? "RIGHT" : "LEFT") :
                                (dy > 0 ? "DOWN" : "UP"));
                    }
                }
            }
        }
        return true;
    }
}
