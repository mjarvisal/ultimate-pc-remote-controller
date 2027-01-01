package eu.pulzargames.remote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import eu.pulzargames.remote.VirtualPadState.Control;
import eu.pulzargames.remote.VirtualPadState.Key;

/** A transparent overlay. Only a pointer starting on a control can claim it. */
final class VirtualPad extends View {
    private static final int MINT = 0xff93e7d6, LIGHT = 0xfff1f6fa, DEEP = 0xff101920;
    private static final int SHELL = 0xdd1c2833, LINE = 0xff708391, WELL = 0xc5101921;
    private static final int[] SECTORS = {64, 512, 128, 256};
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect keys = new Rect(), settings = new Rect(), ink = new Rect(), gyro = new Rect();
    private final VirtualPadState pad;
    final GamepadMotion motion;
    private final float density;

    VirtualPad(Context context, Link link) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        motion = new GamepadMotion(this,link);
        pad = new VirtualPadState(motion.mixer());
        brush.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        brush.setTextAlign(Paint.Align.CENTER);
        brush.setStrokeCap(Paint.Cap.ROUND);
        setContentDescription("Virtual gamepad with two sticks, D-pad, face buttons, shoulders and triggers");
    }

    private static boolean replace(Rect previous, Rect next) {
        if (next == null || next.isEmpty()) {
            if (previous.isEmpty()) return false;
            previous.setEmpty();
        } else {
            if (previous.equals(next)) return false;
            previous.set(next);
        }
        return true;
    }

    /** The four bounds must already be in this View's local coordinates. */
    void reserve(Rect keyboard, Rect menu, Rect pen, Rect air) {
        boolean changed = replace(keys,keyboard) | replace(settings,menu) | replace(ink,pen) | replace(gyro,air);
        if (changed) arrange();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { arrange(); }

    private void arrange() {
        int w = getWidth(), h = getHeight();
        float gap = 5*density;
        float top = Math.max(settings.bottom, ink.bottom) + gap;
        float bottom = h*.97f - 6*density;
        float keyboardTop = keys.isEmpty() ? bottom : keys.top - gap;
        float side = keys.isEmpty() ? w/2f : Math.min(keys.left,w-keys.right)-gap;
        boolean wide = w >= h * 1.25f;
        if (!gyro.isEmpty()) {
            if (wide) side = Math.min(side,Math.min(gyro.left,w-gyro.right)-gap);
            else top = Math.max(top,gyro.bottom+gap);
        }
        pad.layout(w,h,density,top,bottom,keyboardTop,side,wide);
        invalidate();
    }

    private boolean reserved(int x, int y) {
        return keys.contains(x,y) || settings.contains(x,y) || ink.contains(x,y) || gyro.contains(x,y);
    }

    boolean hit(float x, float y) {
        return isEnabled() && getVisibility()==VISIBLE && !reserved((int)x,(int)y) && pad.at(x,y)!=null;
    }

    void reserveControls(AirButtonLayout layout) {
        if (getVisibility() != VISIBLE) return;
        for (Control c : pad.controls) if (c.w > 0 && c.h > 0)
            layout.exclude(getLeft() + (int)Math.floor(c.x-c.w), getTop() + (int)Math.floor(c.y-c.h),
                    getLeft() + (int)Math.ceil(c.x+c.w), getTop() + (int)Math.ceil(c.y+c.h));
    }

    boolean engaged() { return pad.engaged(); }

    void reset() {
        pad.reset();
        invalidate();
    }

    @Override public void setEnabled(boolean enabled) {
        if (!enabled && pad != null) { motion.stop(); reset(); }
        super.setEnabled(enabled);
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed,visibility);
        if (visibility != VISIBLE && pad != null) { motion.stop(); reset(); }
    }

    @Override protected void onDetachedFromWindow() {
        motion.stop();
        reset();
        super.onDetachedFromWindow();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked(), index = event.getActionIndex();
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
            reset();
            return true;
        }
        if (!isEnabled() || getVisibility() != VISIBLE) return false;
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            if (action == MotionEvent.ACTION_DOWN && engaged()) reset();
            float x = event.getX(index), y = event.getY(index);
            if (!hit(x,y) || !pad.press(event.getPointerId(index),x,y))
                return action != MotionEvent.ACTION_DOWN;
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            pad.release(event.getPointerId(index));
        } else if (action == MotionEvent.ACTION_MOVE) {
            for (int i=0; i<event.getPointerCount(); i++)
                pad.move(event.getPointerId(i),event.getX(i),event.getY(i));
        } else return true;
        pad.publish();
        postInvalidateOnAnimation();
        return true;
    }

    private Paint fill(int color) {
        brush.setColor(color);
        brush.setStyle(Paint.Style.FILL);
        return brush;
    }

    private Paint line(int color, float width) {
        brush.setColor(color);
        brush.setStyle(Paint.Style.STROKE);
        brush.setStrokeWidth(Math.max(1,width));
        return brush;
    }

    private void caption(Canvas canvas, String label, int color, float size) {
        brush.setTextSize(size);
        canvas.drawText(label,0,-.5f*(brush.ascent()+brush.descent()),fill(color));
    }

    @Override protected void onDraw(Canvas canvas) {
        if (pad.unit <= 0) return;
        for (Control c : pad.controls) {
            canvas.save();
            canvas.translate(c.x,c.y);
            switch (c.key) {
                case LEFT, RIGHT -> stick(canvas,c);
                case HAT -> hat(canvas,c);
                case A, B, X, Y -> face(canvas,c);
                default -> shoulder(canvas,c);
            }
            canvas.restore();
        }
    }

    private void stick(Canvas canvas, Control c) {
        float r = c.w;
        canvas.drawCircle(0,0,r*.98f,fill(WELL));
        canvas.drawCircle(0,0,r*.96f,line(c.held() ? MINT : LINE,r*.024f));
        for (int i=0; i<4; i++) {
            canvas.drawLine(0,-.79f*r,0,-.88f*r,line(LINE,r*.038f));
            canvas.rotate(90);
        }
        // Keep the thumb inside the well even on an over-travel drag.
        boolean left = c.key == Key.LEFT;
        float vx = motion.mixer().value(left ? GyroProfile.Target.LX : GyroProfile.Target.RX);
        float vy = motion.mixer().value(left ? GyroProfile.Target.LY : GyroProfile.Target.RY);
        float scale = .47f*r / Math.max(1f,(float)Math.hypot(vx,vy));
        float tx = vx*scale, ty = -vy*scale;
        canvas.drawLine(0,0,tx,ty,line(0x8879cec2,.76f*r));
        canvas.translate(tx,ty);
        canvas.drawCircle(0,r*.04f,r*.48f,fill(0x60000000));
        canvas.drawCircle(0,0,r*.46f,fill(c.held() ? 0xff29514e : 0xff293844));
        canvas.drawCircle(0,0,r*.46f,line(c.held() ? MINT : 0xff9caeb7,r*.03f));
        canvas.drawCircle(0,0,r*.31f,line(0x606f8795,r*.018f));
        canvas.drawCircle(0,0,r*.05f,fill(c.held() ? MINT : LIGHT));
    }

    private void hat(Canvas canvas, Control c) {
        float r = c.w;
        canvas.drawCircle(0,0,.98f*r,fill(WELL));
        canvas.drawCircle(0,0,.97f*r,line(LINE,r*.02f));
        for (int i=0; i<2; i++) {
            canvas.drawRoundRect(-.31f*r,-.9f*r,.31f*r,.9f*r,.11f*r,.11f*r,fill(0xff293844));
            canvas.rotate(90);
        }
        canvas.rotate(-180);
        int mask = c.direction();
        for (int bit : SECTORS) {
            boolean active = (mask & bit) != 0;
            if (active) canvas.drawRoundRect(-.31f*r,-.9f*r,.31f*r,-.29f*r,.11f*r,.11f*r,fill(MINT));
            line(active ? DEEP : LIGHT,.062f*r);
            canvas.drawLine(-.115f*r,-.57f*r,0,-.70f*r,brush);
            canvas.drawLine(.115f*r,-.57f*r,0,-.70f*r,brush);
            canvas.rotate(90);
        }
        canvas.drawCircle(0,0,.15f*r,fill(DEEP));
    }

    private void face(Canvas canvas, Control c) {
        int tint = switch (c.key) {
            case A -> 0xff83e699;
            case B -> 0xffff827d;
            case X -> 0xff79beff;
            default -> 0xffffd76c;
        };
        float r = c.w;
        canvas.drawCircle(0,0,r*.97f,fill(c.held() ? tint : SHELL));
        canvas.drawCircle(0,0,r*.92f,line(c.held() ? LIGHT : tint,r*.065f));
        caption(canvas,c.key.name(),c.held() ? DEEP : tint,r*.96f);
    }

    private void shoulder(Canvas canvas, Control c) {
        float w = c.w*.94f, h = c.h*.90f, r = h*.63f;
        int ink = c.held() ? DEEP : LIGHT;
        canvas.drawRoundRect(-w,-h,w,h,r,r,fill(c.held() ? MINT : SHELL));
        canvas.drawRoundRect(-w,-h,w,h,r,r,line(c.held() ? LIGHT : LINE,h*.058f));
        if (c.key == Key.MENU) {
            for (int i=-1; i<=1; i++)
                canvas.drawLine(-.42f*h,i*.32f*h,.42f*h,i*.32f*h,line(ink,.104f*h));
        } else if (c.key == Key.VIEW) {
            line(ink,h*.09f);
            canvas.drawRoundRect(-.48f*h,-.41f*h,.18f*h,.11f*h,.055f*h,.055f*h,brush);
            canvas.drawRoundRect(-.17f*h,-.11f*h,.49f*h,.41f*h,.055f*h,.055f*h,
                    fill(c.held() ? MINT : DEEP));
            canvas.drawRoundRect(-.17f*h,-.11f*h,.49f*h,.41f*h,.055f*h,.055f*h,line(ink,h*.09f));
        } else {
            boolean trigger = c.key == Key.LT || c.key == Key.RT;
            if (trigger) {
                canvas.drawLine(-.59f*w,.64f*h,.59f*w,.64f*h,line(0x8889a6b0,h*.095f));
                float travel = motion.mixer().value(c.key == Key.LT ? GyroProfile.Target.LT : GyroProfile.Target.RT);
                if (travel > 0) canvas.drawLine(-.59f*w,.64f*h,(travel*1.18f-.59f)*w,.64f*h,
                        line(c.held() ? DEEP : MINT,h*.105f));
                canvas.translate(0,-.1f*h);
            }
            caption(canvas,c.key.name(),ink,h*.76f);
        }
    }
}
