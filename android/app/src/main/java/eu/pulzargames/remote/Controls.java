package eu.pulzargames.remote;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.Button;
import android.widget.LinearLayout;
import static android.view.View.MeasureSpec.*;

/** Five ordinary controls, with a floating pen button only while drawing. */
final class Controls extends ViewGroup {
    final RemotePad pad;
    final VirtualPad virtualPad;
    final Icon menu, keyboard, air, pen, tv;
    final LinearLayout tvQuick;
    final AirButton airButton;
    GamepadMotion buttonMotion;
    private final float d;
    boolean leftHanded;

    Controls(MainActivity context, Link link) {
        super(context);
        d = getResources().getDisplayMetrics().density;
        setBackgroundColor(0xFF0C1117);
        setMotionEventSplittingEnabled(true);
        addView(pad = new RemotePad(context, link));
        addView(virtualPad = new VirtualPad(context, link));
        virtualPad.setVisibility(GONE);
        buttonMotion = virtualPad.motion;
        // A second finger can reach HOLD/ZERO even while the overlay owns another pointer.
        addView(air = new Icon(context, Kind.AIR, AirButton.LABEL));
        airButton = new AirButton(context, this);
        addView(menu = new Icon(context, Kind.MENU, "Connection and options"));
        addView(keyboard = new Icon(context, Kind.KEYS, "Show or hide keyboard"));
        addView(pen = new Icon(context, Kind.PEN, "Local pen and drawing options"));
        pen.setVisibility(GONE);
        pen.setOnClickListener(v -> pad.openInkMenu());
        pad.drawingButton = pen;
        addView(tv = new Icon(context, Kind.TV, "TV Remote"));
        addView(tvQuick = new LinearLayout(context));
        tvQuick.setVisibility(INVISIBLE);
    }

    void overlay(boolean requested) {
        int visibility = requested && pad.mode == RemotePad.Mode.PAD ? VISIBLE : GONE;
        if (visibility != virtualPad.getVisibility()) {
            virtualPad.reset();
            virtualPad.setVisibility(visibility);
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            int i = e.getActionIndex();
            // TV controls may overlay the gamepad. Keep an existing PC gesture
            // intact when a second finger only targets the independent TV.
            float tx = e.getX(i), ty = e.getY(i);
            if (inside(tv,tx,ty) || inside(tvQuick,tx,ty)) return super.dispatchTouchEvent(e);
            // The other finger can already click on the pad while aiming.
            if (action == MotionEvent.ACTION_POINTER_DOWN && air.isPressed())
                airButton.dismissTap();
            if (virtualPad.hit(e.getX(i)-virtualPad.getLeft(), e.getY(i)-virtualPad.getTop())) {
                // Older fingers keep their Android targets. Cancel them before
                // the first gamepad report and wait for a fresh touch to resume.
                if (!virtualPad.motion.configured()) ((MainActivity)getContext()).stopAir();
                pad.cancelContacts();
            }
        }
        return super.dispatchTouchEvent(e);
    }

    private static boolean inside(View view, float x, float y) {
        return view.getVisibility() == VISIBLE && x >= view.getLeft() && x < view.getRight()
                && y >= view.getTop() && y < view.getBottom();
    }

    private Rect local(View v) {
        return new Rect(v.getLeft()-getPaddingLeft(),v.getTop()-getPaddingTop(),
                v.getRight()-getPaddingLeft(),v.getBottom()-getPaddingTop());
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = getSize(ws), h = getSize(hs);
        setMeasuredDimension(w, h);
        int availableW = Math.max(1, w - getPaddingLeft() - getPaddingRight());
        int availableH = Math.max(1, h - getPaddingTop() - getPaddingBottom());
        pad.measure(makeMeasureSpec(availableW, EXACTLY), makeMeasureSpec(availableH, EXACTLY));
        int size = Math.max(1, Math.min(Math.round(54*d), Math.min(availableW / 5, (int)(availableH * .27f))));
        int square = makeMeasureSpec(size, EXACTLY);
        menu.measure(square, square);
        pen.measure(square, square);
        tv.measure(square, square);
        int quickWidth = Math.max(1, Math.min(Math.round(296*d), availableW - Math.round(availableW*.06f+16*d)));
        tvQuick.measure(makeMeasureSpec(quickWidth, EXACTLY), square);
        keyboard.measure(makeMeasureSpec(Math.round(size * 1.65f), EXACTLY), square);
        virtualPad.measure(makeMeasureSpec(availableW, EXACTLY), makeMeasureSpec(availableH, EXACTLY));
        int gap = Math.round(d*5);
        int room = (availableW - keyboard.getMeasuredWidth())/2 - Math.round(availableW*.03f+8*d) - gap;
        if (virtualPad.getVisibility() == VISIBLE) room = availableW - 2*(size + Math.round(availableW*.03f+8*d) + gap);
        int high = availableH - size - 2*Math.round(availableH*.03f+6*d) - gap;
        int diameter = Math.max(1,Math.min(2*size,Math.min(room,high)));
        int spec = makeMeasureSpec(diameter,EXACTLY);
        air.measure(spec,spec);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int x = getPaddingLeft(), y = getPaddingTop();
        int w = pad.getMeasuredWidth(), h = pad.getMeasuredHeight();
        pad.layout(x, y, x + w, y + h);
        int size = menu.getMeasuredWidth(), kw = keyboard.getMeasuredWidth();
        int insetX = Math.round(w * .03f + 8*d), insetY = Math.round(h * .03f + 6*d);
        // Use natural letterboxing for the controls before floating over
        // a full-bleed absolute preview. Never shrink or stretch the picture.
        int gap = Math.round(d*3), side = pad.horizontalGutter(), band = pad.verticalGutter();
        int diameter = air.getMeasuredWidth();
        if (side >= diameter + 2*gap) insetX = Math.min(insetX, side - diameter - gap);
        if (band >= diameter + 2*gap) insetY = Math.min(insetY, band - diameter - gap);
        int right = x+w-insetX, bottom = y+h-insetY;
        menu.layout(right-size, y+insetY, right, y+insetY+size);
        pen.layout(x+insetX, y+insetY, x+insetX+size, y+insetY+size);
        int tvLeft = x + insetX + (pen.getVisibility()==VISIBLE ? size + gap : 0);
        tv.layout(tvLeft, y+insetY, tvLeft+size, y+insetY+size);
        int qw = tvQuick.getMeasuredWidth();
        int qx = tv.getRight() + gap, qy = y+insetY;
        if (qx + qw + gap > menu.getLeft() || (virtualPad.getVisibility()==VISIBLE && w < h*1.25f)) {
            qx = x + (w - qw)/2;
            qy = tv.getBottom()+gap;
        }
        tvQuick.layout(qx,qy,qx+qw,qy+size);
        int kx = x + (w - kw) / 2;
        if (band < insetY + size && side >= kw + 2*gap)
            kx = leftHanded ? x+w-side+(side-kw)/2 : x+(side-kw)/2;
        keyboard.layout(kx, bottom-size, kx+kw, bottom);
        int ax = leftHanded ? x+insetX : right-diameter, ay = bottom-diameter;
        if (virtualPad.getVisibility() == VISIBLE) {
            ax = x + (w-diameter)/2;
            ay = w >= h*1.25f ? bottom-size-Math.round(d*5)-diameter : y+insetY;
            // Keep the gamepad geometry stable. Reflowing it on every thumb
            // movement would reset held sticks and shrink the controls.
            virtualPad.layout(x,y,x+w,y+h);
            Rect home = new Rect(ax-x,ay-y,ax-x+diameter,ay-y+diameter);
            virtualPad.reserve(local(keyboard),local(menu),local(tv),home);
        }
        airButton.layout(x+insetX,y+insetY,right,bottom,ax,ay);
    }

    enum Kind { MENU, KEYS, AIR, PEN, TV }

    final class Icon extends View {
        private final Kind kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(Context context, Kind kind, String label) {
            super(context);
            this.kind = kind;
            setContentDescription(label);
            setClickable(true);
            setFocusable(true);
        }

        @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
        @Override protected void drawableStateChanged() { super.drawableStateChanged(); invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float s = getHeight() / 54f;
            float w = getWidth() / s;
            c.scale(s, s);
            c.translate(w/2, 27);
            p.setStyle(Paint.Style.FILL);
            p.setColor(isPressed() ? 0xFF34544F : 0xFF1C2833);
            float r = kind == Kind.KEYS ? 17 : 24;
            c.drawRoundRect(-w/2 + 3, -24, w/2 - 3, 24, r, r, p);
            p.setColor(isSelected() || isPressed() || isFocused() ? 0xFF93E7D6 : 0xFFF7FAFC);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(1.8f);
            p.setStyle(Paint.Style.STROKE);
            if (kind == Kind.AIR && buttonMotion.configured()) {
                p.setColor(0xFF93E7D6);
                c.drawCircle(0,-4,8,p);
                c.drawCircle(0,-4,1.3f,p);
                for (int i=0;i<4;i++) {
                    c.drawLine(0,-16,0,-10,p);
                    c.rotate(90,0,-4);
                }
                p.setStyle(Paint.Style.FILL);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTypeface(Typeface.DEFAULT_BOLD);
                p.setTextSize(6.6f);
                c.drawText(buttonMotion.holdMode() ? "HOLD" : "ZERO",0,16,p);
            } else if (kind == Kind.TV) {
                c.drawRoundRect(-13, -10, 13, 6, 3, 3, p);
                c.drawLine(-6, 10, 6, 10, p);
                c.drawLine(0, 6, 0, 10, p);
            } else if (kind == Kind.MENU) {
                for (int i = -6; i <= 6; i += 6) c.drawLine(-10, i, 10, i, p);
            } else if (kind == Kind.KEYS) {
                c.drawRoundRect(-14, -9, 14, 9, 3, 3, p);
                for (int x = -9; x <= 9; x += 6) c.drawPoint(x, -4, p);
                for (int x = -6; x <= 6; x += 6) c.drawPoint(x, 0, p);
                c.drawLine(-6, 4, 6, 4, p);
            } else if (kind == Kind.PEN) {
                Path nib = new Path();
                nib.moveTo(-10, 7); nib.lineTo(-8, 1); nib.lineTo(5, -12);
                nib.lineTo(10, -7); nib.lineTo(-3, 6); nib.close();
                c.drawPath(nib, p);
                c.drawLine(1, -8, 6, -3, p);
                if (pad.ink.lifetime == InkLayer.Lifetime.OFF) {
                    c.drawLine(-10, -10, 10, 10, p);
                } else {
                    p.setStrokeWidth(5);
                    p.setColor(0x99FFFFFF);
                    c.drawLine(-9, 12, 9, 12, p);
                    p.setStrokeWidth(3.5f);
                    p.setColor(pad.ink.color);
                    c.drawLine(-9, 12, 9, 12, p);
                }
            } else {
                // A pointer with two outward motion arcs.
                Path cursor = new Path();
                cursor.moveTo(-9,-7); cursor.lineTo(7,0); cursor.lineTo(1,2);
                cursor.lineTo(5,9); cursor.lineTo(1,11); cursor.lineTo(-3,4);
                cursor.lineTo(-7,8); cursor.close();
                c.drawPath(cursor, p);
                c.drawArc(-6,-9,8,5,-80,62,false,p);
                c.drawArc(-10,-13,12,9,-80,62,false,p);
            }
        }
    }
}
