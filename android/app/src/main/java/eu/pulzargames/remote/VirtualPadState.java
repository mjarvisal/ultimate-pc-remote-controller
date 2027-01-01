package eu.pulzargames.remote;

/**
 * All coordinates are local to the overlay. A control owns the pointer that
 * started on it, even outside its visible area. A second pointer can never
 * steal a stick or inadvertently release someone else's button.
 */
final class VirtualPadState {
    interface Output {
        void report(int buttons, float lx, float ly, float rx, float ry, float lt, float rt);
    }

    // Same Windows.Gaming.Input.GamepadButtons bits as HardwarePad.
    enum Key {
        LEFT, RIGHT, HAT, LT, RT,
        VIEW(2), MENU(1), A(4), B(8), X(16), Y(32),
        LB(1024), RB(2048), LS(4096), RS(8192);

        final int bit;
        Key() { this(0); }
        Key(int bit) { this.bit = bit; }
        boolean face() { return this == A || this == B || this == X || this == Y; }
    }

    static final class Control {
        final Key key;
        float x, y, w, h;  // center and half extents
        int owner = -1;
        float dx, dy, startY;
        boolean round;
        Control(Key key) { this.key = key; }
        boolean held() { return owner >= 0; }

        boolean contains(float px, float py) {
            float u = Math.abs(x - px), v = Math.abs(y - py);
            return w > 0 && h > 0 && (round ? u*u + v*v <= w*w : u <= w && v <= h);
        }

        void point(float px, float py) {
            if (key == Key.LEFT || key == Key.RIGHT) {
                // A radial dead zone and a circular gate keep diagonal speed
                // consistent. Full travel requires less than the base radius.
                float u = (px - x) / w, v = (y - py) / h;
                float r = (float)Math.hypot(u, v);
                if (r <= .1f) { dx = dy = 0; return; }
                float gain = Math.min(1, (r - .1f) / .62f);
                dx = Math.max(-1, Math.min(1, u / r * gain));
                dy = Math.max(-1, Math.min(1, v / r * gain));
            } else if (key == Key.HAT) {
                dx = (px - x) / w;
                dy = (y - py) / h;
            } else if (key == Key.LT || key == Key.RT) {
                // Full pull at initial contact. Slide down to feather the trigger.
                dy = Math.max(0, Math.min(1, 1 - (py - startY) / (h * 4)));
            }
        }

        int direction() {
            if (!held() || dx*dx + dy*dy < .04f) return 0;
            // Each of the eight D-pad sectors subtends 45 degrees.
            float tx = Math.abs(dy) * .41421356f, ty = Math.abs(dx) * .41421356f;
            return (dx < -tx ? 256 : dx > tx ? 512 : 0) |
                    (dy > ty ? 64 : dy < -ty ? 128 : 0);
        }

        void release() {
            owner = -1;
            dx = dy = startY = 0;
        }
    }

    final Control[] controls = new Control[Key.values().length];
    private final Output output;
    private int buttons;
    private float lx, ly, rx, ry, lt, rt;
    float unit;

    VirtualPadState(Output output) {
        this.output = output;
        for (Key key : Key.values()) controls[key.ordinal()] = new Control(key);
    }

    Control get(Key key) { return controls[key.ordinal()]; }

    /** The caller supplies the free span excluding reserved system buttons.
     * Wide screens leave an entire center column for the keyboard and gyro.
     * Stacked screens use the space between the top controls and keyboard. */
    void layout(float width, float height, float density, float top, float bottom,
                float keyboardTop, float freeSideWidth, boolean wide) {
        reset();
        float margin = width * .03f + 6 * density;
        float half = width / 2 - margin;
        float clear = freeSideWidth - margin;
        float space = bottom - top;
        float u;
        if (wide) {
            u = Math.min(72 * density, Math.min(clear / 5.2f, space / 5.25f));
        } else {
            u = Math.min(72 * density, Math.min(half / 3.45f, clear / 1.65f));
            u = Math.min(u, Math.min((keyboardTop - top) / 6.4f, space / 7.5f));
        }
        unit = 0;
        for (Control c : controls) c.w = c.h = 0;
        if (u <= 0 || !Float.isFinite(u) || width <= 0 || height <= 0) return;
        unit = u;
        float bottomOfStack = Math.min(keyboardTop, bottom - 1.1f*u);
        float start = wide ? bottom - 5.25f*u : bottomOfStack - 6.4f*u;

        for (int side : new int[]{1, -1}) {
            boolean left = side == 1;
            float edge = left ? margin : width - margin;
            float row = start + .48f*u;
            float cx = edge + side * (wide ? 1.39f : 1.41f)*u;
            float cy = start + 2.45f*u;
            float ix = edge + side * (wide ? 3.54f : 1.97f)*u;
            float iy = start + (wide ? 3.96f : 5.05f)*u;
            if (left) {
                circle(Key.LEFT, cx, cy, 1.24f);
                circle(Key.HAT, ix, iy, 1.17f);
            } else {
                circle(Key.RIGHT, ix, iy, 1.24f);
                circle(Key.A, cx, cy + .90f*u, .49f);
                circle(Key.B, cx + .90f*u, cy, .49f);
                circle(Key.X, cx - .90f*u, cy, .49f);
                circle(Key.Y, cx, cy - .90f*u, .49f);
            }

            pill(left ? Key.LT : Key.RT, edge + side * (wide ? .69f : .56f)*u, row,
                    wide ? .68f : .55f);
            pill(left ? Key.LB : Key.RB, edge + side * (wide ? 2.15f : 1.72f)*u, row,
                    wide ? .68f : .55f);
            pill(left ? Key.VIEW : Key.MENU, wide ? edge + side*4.64f*u : width/2 - side*.58f*u,
                    row, .52f);
            pill(left ? Key.LS : Key.RS, edge + side*(wide ? 3.50f : 1f)*u,
                    wide ? row : bottom - .5f*u, wide ? .56f : .63f);
        }
    }

    private void circle(Key key, float x, float y, float radius) {
        Control c = get(key);
        c.x = x; c.y = y; c.w = c.h = radius*unit; c.round = true;
    }

    private void pill(Key key, float x, float y, float halfWidth) {
        Control c = get(key);
        c.x = x; c.y = y; c.w = halfWidth*unit; c.h = .46f*unit; c.round = false;
    }

    Control at(float x, float y) {
        for (Control c : controls) if (c.contains(x,y)) return c;
        return null;
    }

    boolean engaged() {
        for (Control c : controls) if (c.held()) return true;
        return false;
    }

    boolean press(int id, float x, float y) {
        if (id < 0 || owned(id) != null) return false;
        Control c = at(x,y);
        if (c == null || c.held()) return false;
        c.owner = id;
        c.startY = y;
        c.point(x,y);
        return true;
    }

    private Control owned(int id) {
        if (id >= 0) for (Control c : controls) if (c.owner == id) return c;
        return null;
    }

    void move(int id, float x, float y) {
        Control c = owned(id);
        if (c == null || !Float.isFinite(x) || !Float.isFinite(y)) return;
        // A thumb can roll between face buttons without touching the pad.
        if (c.key.face() && !c.contains(x,y)) {
            Control next = at(x,y);
            if (next != null && next.key.face() && !next.held()) {
                c.release();
                next.owner = id;
                c = next;
            }
        }
        c.point(x,y);
    }

    void release(int id) {
        Control c = owned(id);
        if (c != null) c.release();
    }

    void reset() {
        for (Control c : controls) c.release();
        publish();
    }

    /** One atomic report for all participating fingers. Idle moves send nothing. */
    void publish() {
        Control l = get(Key.LEFT), r = get(Key.RIGHT);
        int mask = get(Key.HAT).direction();
        for (Control c : controls) if (c.held()) mask |= c.key.bit;
        float leftTrigger = get(Key.LT).dy, rightTrigger = get(Key.RT).dy;
        if (mask == buttons && l.dx == lx && l.dy == ly && r.dx == rx && r.dy == ry
                && leftTrigger == lt && rightTrigger == rt) return;
        buttons = mask;
        lx = l.dx; ly = l.dy; rx = r.dx; ry = r.dy;
        lt = leftTrigger; rt = rightTrigger;
        output.report(buttons,lx,ly,rx,ry,lt,rt);
    }
}
