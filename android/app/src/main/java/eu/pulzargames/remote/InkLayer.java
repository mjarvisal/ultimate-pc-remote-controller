package eu.pulzargames.remote;

import android.graphics.*;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * Local-only feedback, driven by Android input samples and uptime, never by
 * returned video. All points use the same normalized coordinates as Windows.
 * Owned by the UI thread. Only draw() touches the Android graphics APIs.
 */
final class InkLayer {
    enum Style { PEN, MARKER, DASHED }
    enum Lifetime { FADE, KEEP, OFF }

    // Snapshot these on DOWN, so changing the tool doesn't recolor or erase earlier work.
    Style style = Style.PEN;
    Lifetime lifetime = Lifetime.FADE;
    int color = 0xfffc5c71;
    int widthDp = 3;
    int delayMs = 600;
    int fadeMs = 1200;

    static final class Stroke {
        final Style style;
        final int color;
        final float width;
        // Pixels per unit in the viewport where the stroke began. This preserves
        // physical line width relative to the document when zooming or rotating.
        final float baseW, baseH;
        final int delayMs, fadeMs;
        private long end = -1;
        private float[] xy = new float[32];
        private int count, drawn;
        private Path path;
        private Paint pen;

        Stroke(InkLayer settings, Viewport view, float density) {
            style = settings.style;
            color = settings.color;
            width = settings.widthDp * density;
            baseW = view.width / view.extent;
            baseH = view.height / view.extent;
            delayMs = settings.delayMs;
            fadeMs = settings.lifetime == Lifetime.KEEP ? 0 : settings.fadeMs;
        }

        void point(float x, float y) {
            if (count > 0 && xy[count-2] == x && xy[count-1] == y) return;
            if (count == xy.length) xy = Arrays.copyOf(xy, count * 2);
            xy[count++] = x;
            xy[count++] = y;
        }

        int points() { return count / 2; }
        float x(int i) { return xy[i * 2]; }
        float y(int i) { return xy[i * 2 + 1]; }

        boolean permanent() { return end >= 0 && fadeMs == 0; }

        float opacity(long now) {
            if (end < 0 || fadeMs == 0 || now <= end + delayMs) return 1f;
            float t = (float)(now - end - delayMs) / fadeMs;
            return t >= 1 ? 0f : 1f - t * t * (3 - 2 * t);
        }

        long wakeIn(long now) {
            return end < 0 || fadeMs == 0 ? Long.MAX_VALUE : Math.max(0, end + delayMs - now);
        }

        void paint(Canvas canvas, float w, float h, long now) {
            if (pen == null) {
                pen = brush(style, color, width);
                path = new Path();
                path.moveTo(xy[0] * baseW, xy[1] * baseH);
                drawn = 2;
            }
            // Only append newly sampled vertices. Old paths stay in document space.
            while (drawn < count) {
                path.lineTo(xy[drawn] * baseW, xy[drawn+1] * baseH);
                drawn += 2;
            }
            pen.setAlpha(Math.round((style == Style.MARKER ? 100 : 255) * opacity(now)));
            canvas.save();
            canvas.scale(w / baseW, h / baseH);
            if (count == 2) canvas.drawPoint(xy[0] * baseW, xy[1] * baseH, pen);
            else canvas.drawPath(path, pen);
            canvas.restore();
        }
    }

    private final Stroke[] active = new Stroke[10];
    private final ArrayList<Stroke> strokes = new ArrayList<>();
    private Bitmap base;
    private int keptPoints, keptStrokes;

    boolean empty() { return base == null && strokes.isEmpty(); }
    int size() { return strokes.size(); }
    Stroke at(int index) { return strokes.get(index); }

    void sample(int slot, int phase, float x, float y, Viewport view, float density, long now) {
        if (phase == 0) {
            cancel(slot);
            if (lifetime == Lifetime.OFF) return;
            active[slot] = new Stroke(this, view, density);
            strokes.add(active[slot]);
        }
        if (phase == 3) { cancel(slot); return; }
        Stroke stroke = active[slot];
        if (stroke == null) return;
        stroke.point(x, y);
        if (phase == 2) {
            stroke.end = now;
            active[slot] = null;
            if (stroke.permanent()) {
                keptPoints += stroke.points();
                keptStrokes++;
            }
        }
    }

    private void cancel(int slot) {
        if (active[slot] != null) strokes.remove(active[slot]);
        active[slot] = null;
    }

    void cancelActive() {
        for (int i = 0; i < active.length; i++) cancel(i);
    }

    void clear() {
        Arrays.fill(active, null);
        strokes.clear();
        base = null;
        keptPoints = keptStrokes = 0;
    }

    long advance(long now) {
        long wake = Long.MAX_VALUE;
        for (int i = strokes.size() - 1; i >= 0; i--) {
            Stroke stroke = strokes.get(i);
            if (stroke.opacity(now) <= 0) strokes.remove(i);
            else wake = Math.min(wake, stroke.wakeIn(now));
        }
        return wake;
    }

    // Keep an extended handwriting session bounded. Rasterize the oldest finished
    // permanent marks into an ink-only background, retaining recent vectors for zoom.
    private void compact(float aspect, long now) {
        if (keptPoints < 32768 && keptStrokes < 512) return;
        if (base == null) {
            int w = Math.max(1, Math.round(2048f * Math.min(aspect, 1)));
            int h = Math.max(1, Math.round(2048f * Math.min(1 / aspect, 1)));
            base = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
        Canvas canvas = new Canvas(base);
        for (int i = 0; i < strokes.size() && (keptPoints > 16384 || keptStrokes > 256);) {
            Stroke stroke = strokes.get(i);
            if (!stroke.permanent()) { i++; continue; }
            stroke.paint(canvas, base.getWidth(), base.getHeight(), now);
            strokes.remove(i);
            keptPoints -= stroke.points();
            keptStrokes--;
        }
    }

    long draw(Canvas canvas, Viewport view, long now) {
        long wake = advance(now);
        compact(view.width / view.height, now);
        canvas.save();
        canvas.translate(view.phoneX(0), view.phoneY(0));
        float w = view.width / view.extent, h = view.height / view.extent;
        if (base != null) canvas.drawBitmap(base, null, new RectF(0, 0, w, h), null);
        for (int i = 0; i < strokes.size(); i++) strokes.get(i).paint(canvas, w, h, now);
        canvas.restore();
        return wake;
    }

    static Paint brush(Style style, int color, float width) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(width);
        p.setStrokeCap(style == Style.MARKER ? Paint.Cap.SQUARE : Paint.Cap.ROUND);
        if (style == Style.MARKER) p.setAlpha(100);
        if (style == Style.DASHED)
            p.setPathEffect(new DashPathEffect(new float[]{3.5f * width, 2.5f * width}, 0));
        return p;
    }
}
