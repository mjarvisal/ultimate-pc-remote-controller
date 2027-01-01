package eu.pulzargames.remote;

import android.graphics.Rect;
import android.view.View;
import java.util.ArrayList;

/** Legal top-left positions of the thumb button, in Controls coordinates. */
final class AirButtonLayout {
    private final ArrayList<Rect> free = new ArrayList<>();
    private final int gap;
    private int size, homeX, homeY;
    final Rect travel = new Rect();

    AirButtonLayout(int gap) { this.gap = gap; }

    void reset(int left, int top, int right, int bottom, int diameter, int x, int y) {
        size = diameter;
        homeX = x;
        homeY = y;
        // Rect excludes its right and bottom edges. Include the last legal pixel.
        travel.set(left,top,Math.max(left,right-size)+1,Math.max(top,bottom-size)+1);
        free.clear();
        free.add(new Rect(travel));
    }

    void exclude(View v) {
        if (v.getVisibility() == View.VISIBLE)
            exclude(v.getLeft(),v.getTop(),v.getRight(),v.getBottom());
    }

    void exclude(int left, int top, int right, int bottom) {
        // Expand each obstacle by the button footprint. Subdivide only on
        // layout, so dragging just projects the grab point onto free space.
        Rect blocked = new Rect(left-size-gap+1,top-size-gap+1,right+gap,bottom+gap);
        for (int i=free.size()-1; i>=0; i--) {
            Rect r = free.get(i);
            if (!Rect.intersects(r,blocked)) continue;
            free.remove(i);
            Rect cut = new Rect(r);
            cut.intersect(blocked);
            if (r.top < cut.top) free.add(new Rect(r.left,r.top,r.right,cut.top));
            if (r.bottom > cut.bottom) free.add(new Rect(r.left,cut.bottom,r.right,r.bottom));
            if (r.left < cut.left) free.add(new Rect(r.left,cut.top,cut.left,cut.bottom));
            if (r.right > cut.right) free.add(new Rect(cut.right,cut.top,r.right,cut.bottom));
        }
    }

    void place(View button, int x, int y) {
        int bestX = homeX, bestY = homeY;
        double best = Double.POSITIVE_INFINITY;
        for (Rect r : free) {
            int px = Math.max(r.left,Math.min(x,r.right-1));
            int py = Math.max(r.top,Math.min(y,r.bottom-1));
            double dx = px-x, dy = py-y, distance = dx*dx + dy*dy;
            if (distance < best) {
                best = distance;
                bestX = px;
                bestY = py;
                if (best == 0) break;
            }
        }
        button.layout(bestX,bestY,bestX+size,bestY+size);
    }
}
