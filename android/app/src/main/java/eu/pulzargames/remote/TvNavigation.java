package eu.pulzargames.remote;

import android.view.*;

/** Only this surface targets the TV. No synthesized motion passes through the PC's Link. */
final class TvNavigation implements View.OnTouchListener {
    private final MainActivity a;
    private final TvClient client;
    private final AirMouse aim;
    private final int slop;
    private final View hold;
    private float startX, startY, x, y, scroll;
    private boolean moved, multi, aiming;
    private final Runnable begin;

    TvNavigation(MainActivity activity, TvClient client, View pad, View hold) {
        this.a = activity;
        this.client = client;
        this.hold = hold;
        slop = ViewConfiguration.get(a).getScaledTouchSlop();
        aim = new AirMouse(hold, () -> client.pointerReady && hold.hasWindowFocus(), client::move);
        begin = () -> {
            if (!hold.isPressed() || !hold.hasWindowFocus() || !client.pointerReady) return;
            aiming = true;
            aim.point = a.prefs.getBoolean("point", true);
            aim.gain = a.prefs.getInt("gyro", 100) / 100f;
            aim.loadDirections(a.prefs);
            if (!aim.start()) a.toast("No motion sensor. Use the touchpad.");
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
                        scroll += (y - e.getY()) * a.controls.pad.scrollGain;
                        if (Math.abs(scroll) >= a.dp(14)) {
                            client.scroll((scroll > 0) == a.controls.pad.naturalScroll ? 1 : -1);
                            scroll = 0;
                        }
                        y = e.getY();
                    }
                } else if (!moved && Math.hypot(dx, dy) < slop) {
                    if (up) v.performClick();
                } else {
                    moved = true;
                    if (client.pointerReady) {
                        float gain = a.controls.pad.pointerGain;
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
