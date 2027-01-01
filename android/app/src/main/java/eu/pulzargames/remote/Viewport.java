package eu.pulzargames.remote;

/**
 * Primary display in normalized coordinates. A square normalized crop preserves the
 * desktop's aspect ratio. Preview pixels and outgoing contacts use inverse transforms.
 */
final class Viewport {
    float x, y, extent = 1;
    float left, top, width, height;

    void reset() {
        x = y = 0;
        extent = 1;
    }

    void fit(float l, float t, float r, float b, float aspect) {
        float w = Math.max(1, r - l);
        float h = Math.max(1, b - t);
        width = Math.min(w, h * aspect);
        height = width / aspect;
        left = l + (w - width) / 2;
        top = t + (h - height) / 2;
    }

    boolean contains(float u, float v) {
        return u >= left && v >= top && u <= left + width && v <= top + height;
    }

    float desktopX(float u) { return x + extent * clamp((u - left) / width, 1); }
    float desktopY(float v) { return y + extent * clamp((v - top) / height, 1); }
    float phoneX(float dx) { return left + (dx - x) * width / extent; }
    float phoneY(float dy) { return top + (dy - y) * height / extent; }

    void zoomPan(float oldU, float oldV, float newU, float newV, float factor) {
        if (width <= 0 || height <= 0 || factor <= 0 || !Float.isFinite(factor)) return;
        // A two-finger drag can cross into the letterbox. Only clamp the final
        // crop, otherwise the accumulated overshoot is applied on every move.
        float focusX = x + extent * (oldU - left) / width;
        float focusY = y + extent * (oldV - top) / height;
        extent = Math.max(1f / 16, Math.min(1, extent / factor));
        x = clamp(focusX - (newU - left) * extent / width, 1 - extent);
        y = clamp(focusY - (newV - top) * extent / height, 1 - extent);
    }

    private static float clamp(float a, float max) { return Math.min(max, Math.max(0, a)); }
}
