package eu.pulzargames.remote;

import android.graphics.*;
import android.os.Build;
import android.os.SystemClock;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.Toast;
import java.util.Arrays;

/** The pad owns gesture recognition. Buttons are separate views so a second finger can click while aiming. */
final class RemotePad extends View {
    enum Mode { PAD, TOUCH, DRAW }
    private boolean touchpadPreview;
    private int marginPercent = PreviewSettings.DEFAULT_MARGIN;
    Mode mode = Mode.PAD;
    boolean liveTyping = true;
    boolean naturalScroll = true, nativePadGestures, longPressDrag = true, localZoom = true;
    float pointerGain = 1, scrollGain = 1;
    int twoTap = 2, threeTap = 3;

    private final Link link;
    private final float d;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    final RectF border = new RectF();
    private final Viewport view = new Viewport();
    private final RectF frame = new RectF();
    final InkLayer ink = new InkLayer();
    View drawingButton;
    private final InkMenu menu;
    private final Runnable redrawInk = this::invalidate;
    private Bitmap desktop, overview;
    private float aspect;
    private static final long PREVIEW_TIMEOUT_MS = 1500;
    private long lastFrameAt;
    private final Runnable expireFrame = this::expire;
    private RemoteInput editor;
    private final int[] ids = new int[10];
    private final float[] xs = new float[10], ys = new float[10];
    private final int slop;
    private int fingers, writingStylus = -1;
    private boolean moved, dragging, suppress, pinch, pending;
    private float x0, y0, xLast, yLast, dx, dy, span;
    private long lastHint;

    RemotePad(MainActivity context, Link link) {
        super(context);
        this.menu = new InkMenu(context, this, ink);
        this.link = link;
        this.d = getResources().getDisplayMetrics().density;
        Arrays.fill(ids, -1);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setFocusableInTouchMode(true);
        setContentDescription("PC touchpad");
        setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
    }

    @Override public boolean onCheckIsTextEditor() { return true; }
    @Override public InputConnection onCreateInputConnection(EditorInfo info) {
        invalidateEditor();
        return editor = new RemoteInput(this, link, info, liveTyping);
    }
    void invalidateEditor() {
        if (editor != null) editor.closeConnection();
        editor = null;
    }

    // A click can move the PC caret into a different field. Retire this
    // composing span before a delayed autocorrection can erase text there.
    private void beforePointerPress() {
        if (editor == null || !editor.hasLiveDraft()) return;
        invalidateEditor();
        getContext().getSystemService(InputMethodManager.class).restartInput(this);
    }

    void clickButton(int button) {
        // A second finger must not lift a drag already held on the touchpad.
        if (!link.connected() || (button == 1 && dragging)) return;
        beforePointerPress();
        link.button(button, true);
        link.button(button, false);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        cancelContacts();
        menu.resize();
        float px = w * .03f, py = h * .03f;
        border.set(px, py, w - px, h - py);
        fit();
        if (usesPreview()) post(requestPreview);
    }

    private boolean usesPreview() { return mode != Mode.PAD || touchpadPreview; }

    void previewOptions(boolean showOnPad, int margin) {
        boolean toggle = touchpadPreview != showOnPad;
        touchpadPreview = showOnPad;
        if (marginPercent != margin) {
            marginPercent = margin;
            fit();
            requestLayout();
            invalidate();
        }
        if (mode == Mode.PAD && toggle) syncTouchpadPreview();
    }

    // Preview loss or display changes must not lift a held mouse button or
    // disrupt a precision touchpad gesture. Only the image depends on the PC display.
    void syncTouchpadPreview() {
        if (mode != Mode.PAD) return;
        removeCallbacks(requestPreview);
        removeCallbacks(expireFrame);
        desktop = overview = null;
        aspect = 0;
        view.reset();
        if (touchpadPreview && link.connected()) request();
        else link.stopPreview();
        invalidate();
    }

    void select(Mode next) {
        menu.dismiss();
        if (next != mode || !link.connected()) ink.clear();
        drawingButton.setVisibility(next == Mode.DRAW ? VISIBLE : GONE);
        setContentDescription(next == Mode.DRAW ? "Drawing and handwriting" :
                next == Mode.TOUCH ? "Windows touchscreen" : "PC touchpad");
        modeReset(next);
        requestLayout(); // The preview also reserves space around the movable pointer.
        ((MainActivity)getContext()).refreshOverlay();
    }

    void openInkMenu() { menu.show(); }

    void resetZoom() {
        if (mode != Mode.DRAW) return;
        cancelContacts();
        view.reset();
        removeCallbacks(requestPreview);
        request();
        invalidate();
    }

    // A monitor change invalidates only the screen-dependent state. Do not
    // release keys, reset the controller or interrupt ordinary touchpad input.
    void displayChanged() {
        if (mode == Mode.PAD) {
            if (touchpadPreview) syncTouchpadPreview();
            return;
        }
        // Keep completed local marks in normalized coordinates. A revision
        // can also mean the same display temporarily changed resolution.
        modeReset(mode);
    }

    private void modeReset(Mode next) {
        cancelContacts();
        removeCallbacks(requestPreview);
        removeCallbacks(expireFrame);
        removeCallbacks(redrawInk);
        view.reset();
        aspect = 0;
        desktop = overview = null;
        mode = next;
        if (link.connected()) {
            if (usesPreview()) requestPreview.run();
            else link.stopPreview();
        }
        invalidate();
    }

    private void fit() {
        // Insets have already removed cutouts, system bars and the keyboard.
        // Leave the relative pad and its touch coordinate system unchanged.
        float w = getWidth(), h = getHeight();
        float px = w * marginPercent / 100f, py = h * marginPercent / 100f;
        view.fit(px, py, w - px, h - py, aspect > 0 ? aspect : 1);
    }

    int horizontalGutter() { return mode != Mode.PAD && aspect > 0 ? (int)view.left : 0; }
    int verticalGutter() { return mode != Mode.PAD && aspect > 0 ? (int)view.top : 0; }

    void reservePreview(AirButtonLayout layout) {
        if (mode == Mode.PAD || aspect <= 0) return;
        layout.exclude(getLeft() + (int)view.left, getTop() + (int)view.top,
                getLeft() + (int)Math.ceil(view.left + view.width),
                getTop() + (int)Math.ceil(view.top + view.height));
    }

    private final Runnable requestPreview = this::request;
    private void request() {
        if (!usesPreview() || !link.connected()) return;
        // First fetch the full image to learn its aspect. The server crops at source thereafter.
        // ScreenPacket applies the selected adaptive long-edge cap to the
        // source crop, independent of the phone's portrait/landscape aspect.
        link.preview(view.x, view.y, view.extent, view.extent, 2048, 2048);
    }

    void showFrame(Bitmap bitmap, float x, float y, float w, float h) {
        if (!usesPreview() || !link.connected() || w <= 0 || h <= 0) return;
        if (x == 0 && y == 0 && w >= .99999f && h >= .99999f) {
            overview = bitmap;
            float next = (float) bitmap.getWidth() / bitmap.getHeight();
            if (aspect != next) {
                aspect = next;
                fit();
                requestLayout();
            }
        } else if (mode != Mode.DRAW || overview == null) return;
        desktop = bitmap;
        frame.set(x, y, x + w, y + h);
        lastFrameAt = SystemClock.uptimeMillis();
        removeCallbacks(expireFrame);
        postDelayed(expireFrame, PREVIEW_TIMEOUT_MS);
        invalidate();
    }

    private void expire() {
        // Screen sharing can be revoked while the encrypted control link remains healthy.
        // A held touchscreen contact must never survive the loss of visual feedback.
        if (mode != Mode.PAD) cancelContacts();
        desktop = null;
        removeCallbacks(redrawInk);
        invalidate();
    }

    private void layer(Canvas canvas, Bitmap img, float x, float y, float x2, float y2) {
        canvas.drawBitmap(img, null, new RectF(view.phoneX(x), view.phoneY(y),
                view.phoneX(x2), view.phoneY(y2)), p);
    }

    @Override protected void onDraw(Canvas canvas) {
        p.setColor(Color.WHITE);
        p.setStyle(Paint.Style.FILL);
        if (usesPreview() && desktop != null) {
            canvas.drawColor(Color.BLACK);
            canvas.save();
            canvas.clipRect(view.left, view.top, view.left + view.width, view.top + view.height);
            if (overview != desktop) layer(canvas, overview, 0, 0, 1, 1);
            layer(canvas, desktop, frame.left, frame.top, frame.right, frame.bottom);
            if (mode == Mode.DRAW) {
                removeCallbacks(redrawInk);
                long wake = ink.draw(canvas, view, SystemClock.uptimeMillis());
                if (wake == 0) postInvalidateOnAnimation();
                else if (wake != Long.MAX_VALUE) postDelayed(redrawInk, wake);
            }
            if (mode == Mode.TOUCH || (mode == Mode.DRAW && ink.lifetime == InkLayer.Lifetime.OFF)) {
                p.setColor(0x8093E7D6);
                for (int i = 0; i < ids.length; ++i) if (ids[i] >= 0)
                    canvas.drawCircle(view.phoneX(xs[i]), view.phoneY(ys[i]), 6*d, p);
            } else if (pending) {
                // A finger can still become a pinch. Show the initial point
                // immediately without committing it to either device yet.
                p.setColor(ink.color);
                canvas.drawCircle(x0, y0, d * ink.widthDp / 2f, p);
            }
            canvas.restore();
            // The touchpad outline would cross the picture at small margins.
            if (mode != Mode.PAD || marginPercent <= 3) return;
        } else if (mode != Mode.PAD) {
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(14 * d);
            canvas.drawText("Waiting for a fresh preview", getWidth()/2f, getHeight()/2f - 6*d, p);
            p.setColor(0xFFABBDC6);
            p.setTextSize(12 * d);
            canvas.drawText("Enable Share screen on the PC.", getWidth()/2f, getHeight()/2f + 16*d, p);
        }
        p.setColor(Color.WHITE);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.45f*d);
        float radius = Math.min(30*d, border.height()/4);
        canvas.drawRoundRect(border, radius, radius, p);
    }

    void offlineHint() {
        long now = SystemClock.uptimeMillis();
        if (now - lastHint > 2300) {
            Toast.makeText(getContext(), "Open the top-right menu to connect", Toast.LENGTH_SHORT).show();
            lastHint = now;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) { cancelContacts(); return true; }
        if (!link.connected()) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) offlineHint();
            return true;
        }
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            cancelContacts();
            suppress = false;
        }
        if (suppress) return true;
        if (mode == Mode.PAD && nativePadGestures) nativeTouch(e, true);
        else if (mode == Mode.PAD) relative(e);
        else if (desktop != null && SystemClock.uptimeMillis() - lastFrameAt <= PREVIEW_TIMEOUT_MS) absolute(e);
        else {
            cancelContacts();
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) request();
        }
        return true;
    }

    private final Runnable hold = this::beginDrag;
    private void beginDrag() {
        if (!link.connected() || mode != Mode.PAD || fingers != 1 || moved || suppress) return;
        beforePointerPress();
        dragging = true;
        link.button(1, true);
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    private static float center(MotionEvent e, boolean horizontal) {
        float sum = 0;
        for (int i = 0; i < e.getPointerCount(); i++)
            sum += horizontal ? e.getX(i) : e.getY(i);
        return sum / e.getPointerCount();
    }

    private void relative(MotionEvent e) {
        int action = e.getActionMasked();
        float x = center(e, true), y = center(e, false);
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            removeCallbacks(hold);
            fingers = e.getPointerCount();
            xLast = x0 = x;
            yLast = y0 = y;
            dx = dy = 0;
            if (fingers == 1 && longPressDrag) postDelayed(hold, ViewConfiguration.getLongPressTimeout());
            if (fingers == 2 && dragging) releaseDrag();
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (e.getPointerCount() != fingers) return; // last finger after a two- or three-finger tap
            if (!moved && !dragging && Math.hypot(x - x0, y - y0) <= slop * .5f) return;
            moved = true;
            removeCallbacks(hold);
            float scale = Sensitivity.unitsPerDp(fingers, pointerGain, scrollGain) / d;
            dx += (x - xLast) * scale;
            dy += (y - yLast) * scale;
            xLast = x;
            yLast = y;
            if (fingers == 1) {
                int mx = (int)dx, my = (int)dy;
                if (mx != 0 || my != 0) link.move(mx, my);
                dx -= mx;
                dy -= my;
            } else if (fingers == 2) {
                int wx = (int)(dx / 120) * 120, wy = (int)(dy / 120) * 120;
                if (wx != 0 || wy != 0) {
                    int sign = naturalScroll ? 1 : -1;
                    link.wheel(-wx * sign, wy * sign);
                }
                dx -= wx;
                dy -= wy;
            }
        } else if (action == MotionEvent.ACTION_UP) {
            removeCallbacks(hold);
            if (dragging) releaseDrag();
            else if (!moved && e.getEventTime() - e.getDownTime() < 500) {
                int button = fingers == 1 ? 1 : fingers == 2 ? twoTap : fingers == 3 ? threeTap : 0;
                if (button > 0) clickButton(button);
            }
            fingers = 0;
        }
    }

    private float span(MotionEvent e) {
        return Math.max(1f, (float)Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)));
    }

    private boolean scaling;

    private float pinchFactor(float x, float y, float next) {
        float spread = Math.abs(next - span);
        if (Math.hypot(x - xLast, y - yLast) > spread) {
            // Fingers travelling together pan at a fixed scale. Rebase the
            // span so small spacing errors cannot accumulate over a long drag.
            span = next;
            scaling = false;
            return 1f;
        }
        // Accumulate slow intentional pinches, then track them continuously.
        if (!scaling && spread <= slop) return 1f;
        scaling = true;
        float factor = next / span;
        span = next;
        return factor;
    }

    private void absolute(MotionEvent e) {
        int action = e.getActionMasked();
        if (mode == Mode.DRAW && writingStylus < 0 &&
                (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN)) {
            int i = e.getActionIndex();
            if (e.getToolType(i) == MotionEvent.TOOL_TYPE_STYLUS && view.contains(e.getX(i), e.getY(i))) {
                // A palm can land before the tip on some screens.
                releaseTouches();
                pending = pinch = false;
                writingStylus = e.getPointerId(i);
                contact(e, i, 0, false);
                return;
            }
        }
        // While a pen is down, ignore incidental palm contacts. A second
        // pointer must not turn a pen stroke into a gesture halfway through.
        if (writingStylus >= 0) {
            int i = e.findPointerIndex(writingStylus);
            if (i < 0) { cancelContacts(); return; }
            if (action == MotionEvent.ACTION_MOVE) contact(e, i, 1, false);
            else if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
                    && i == e.getActionIndex()) {
                contact(e, i, liftPhase(e), false);
                writingStylus = -1;
                suppress = true;
            }
            return;
        }
        if (mode != Mode.DRAW || !localZoom) {
            nativeTouch(e, false);
            return;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            x0 = e.getX(); y0 = e.getY();
            pending = view.contains(x0, y0) && e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER;
            if (pending) postInvalidateOnAnimation();
            else contact(e, 0, 0, false);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            // Reserve two fingers for local viewport navigation. A stylus draws immediately.
            releaseTouches();
            pending = false;
            pinch = true;
            scaling = false;
            xLast = center(e, true);
            yLast = center(e, false);
            span = span(e);
        } else if (pinch) {
            if (action == MotionEvent.ACTION_MOVE && e.getPointerCount() == 2) {
                float x = center(e, true), y = center(e, false);
                view.zoomPan(xLast, yLast, x, y, pinchFactor(x, y, span(e)));
                xLast = x; yLast = y;
                if (!getHandler().hasCallbacks(requestPreview)) postDelayed(requestPreview, 100);
                invalidate();
            } else if (action == MotionEvent.ACTION_POINTER_UP) {
                suppress = true;
                removeCallbacks(requestPreview);
                request();
            }
        } else {
            if (pending) {
                if (action == MotionEvent.ACTION_UP && liftPhase(e) == 3) { cancelContacts(); return; }
                if (action == MotionEvent.ACTION_MOVE && Math.hypot(e.getX() - x0, e.getY() - y0) < slop / 2f)
                    return;
                // Send the original position, even when the first move crossed the tap threshold.
                emit(e.getPointerId(0), 0, view.desktopX(x0), view.desktopY(y0), e.getPressure());
                pending = false;
            }
            nativeTouch(e, false);
        }
    }

    private static int liftPhase(MotionEvent e) {
        return Build.VERSION.SDK_INT >= 33 && (e.getFlags() & MotionEvent.FLAG_CANCELED) != 0 ? 3 : 2;
    }

    private void nativeTouch(MotionEvent e, boolean pad) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                contact(e, e.getActionIndex(), 0, pad); break;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) contact(e, i, 1, pad);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                contact(e, e.getActionIndex(), liftPhase(e), pad); break;
        }
    }

    private void contact(MotionEvent e, int i, int phase, boolean pad) {
        float x = e.getX(i), y = e.getY(i);
        if (!pad && phase == 0 && !view.contains(x, y)) return;
        // Restore batched pen vertices between display refreshes. Limit the
        // burst if a device delivers a long backlog in one MotionEvent.
        if (mode == Mode.DRAW && phase == 1 && e.getPointerCount() == 1) {
            int n = e.getHistorySize();
            for (int j = Math.max(0, n - 8); j < n; j++) {
                emit(e.getPointerId(i), 1, view.desktopX(e.getHistoricalX(i,j)),
                        view.desktopY(e.getHistoricalY(i,j)), e.getHistoricalPressure(i,j));
            }
        }
        float px = pad ? clamp((x - border.left) / border.width()) : view.desktopX(x);
        float py = pad ? clamp((y - border.top) / border.height()) : view.desktopY(y);
        emit(e.getPointerId(i), phase, px, py, e.getPressure(i));
    }

    private float clamp(float x) { return Math.max(0, Math.min(1, x)); }

    private void emit(int pointerId, int phase, float x, float y, float pressure) {
        for (int i = 0; i < (mode == Mode.PAD ? 5 : ids.length); i++) {
            if (ids[i] != (phase == 0 ? -1 : pointerId)) continue;
            if (phase == 0) beforePointerPress();
            ids[i] = phase >= 2 ? -1 : pointerId;
            xs[i] = x; ys[i] = y;
            if (mode == Mode.DRAW)
                ink.sample(i, phase, x, y, view, d, SystemClock.uptimeMillis());
            if (mode == Mode.PAD) link.pad(i, phase, x, y, clamp(pressure));
            else link.touch(i, phase, x, y, clamp(pressure));
            if (mode != Mode.PAD) postInvalidateOnAnimation();
            return;
        }
    }

    private void releaseTouches() {
        ink.cancelActive();
        writingStylus = -1;
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] != -1 && link.connected()) {
                if (mode == Mode.PAD) link.pad(i, 3, xs[i], ys[i], 0);
                else link.touch(i, 3, xs[i], ys[i], 0);
            }
            ids[i] = -1;
        }
        postInvalidateOnAnimation();
    }

    private void releaseDrag() {
        if (dragging && link.connected()) link.button(1, false);
        dragging = false;
    }

    void cancelContacts() {
        removeCallbacks(hold);
        releaseDrag();
        releaseTouches();
        fingers = 0;
        moved = pending = pinch = false;
        suppress = true;
    }
}
