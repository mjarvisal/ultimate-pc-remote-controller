package eu.pulzargames.remote;

public final class InkChecks {
    private static void test(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    private static void near(float a, float b, String why) { test(Math.abs(a - b) < 0.0001f, why); }

    private static void timing() {
        InkLayer ink = new InkLayer();
        Viewport v = new Viewport();
        v.fit(0, 0, 800, 600, 4f / 3);
        ink.delayMs = 800;
        ink.fadeMs = 2000;
        ink.sample(0, 0, .1f, .2f, v, 2, 0);
        InkLayer.Stroke stroke = ink.at(0);
        test(ink.advance(60000) == Long.MAX_VALUE && stroke.opacity(60000) == 1, "Expired before lift");
        ink.sample(0, 2, .1f, .2f, v, 2, 60000);
        test(stroke.points() == 1, "Single dot");
        test(ink.advance(60100) == 700, "Fade woke early");
        test(stroke.opacity(60800) == 1 && ink.advance(60800) == 0, "Delay transition");
        near(stroke.opacity(61800), .5f, "Fade midpoint");
        float previous = 1;
        for (long t = 60800; t <= 62800; t++) {
            float alpha = stroke.opacity(t);
            test(0 <= alpha && alpha <= previous, "Non-monotonic fade");
            previous = alpha;
        }
        test(ink.advance(62800) == Long.MAX_VALUE && ink.empty(), "Expired stroke retained");

        ink.delayMs = 0;
        ink.sample(0, 0, 1, 0, v, 2, 62800);
        ink.sample(0, 2, 1, 0, v, 2, 62801);
        test(ink.advance(62801) == 0 && ink.at(0).opacity(62801) == 1, "Zero delay");
        ink.lifetime = InkLayer.Lifetime.KEEP;
        ink.sample(1, 0, 0, 0, v, 2, 62802);
        ink.sample(1, 2, 1, 1, v, 2, 62803);
        ink.lifetime = InkLayer.Lifetime.OFF;
        ink.sample(0, 0, 1, 1, v, 2, 62804);
        test(ink.size() == 2, "Off created a stroke");
        test(ink.advance(Long.MAX_VALUE) == Long.MAX_VALUE && ink.size() == 1
                && ink.at(0).permanent() && ink.at(0).opacity(Long.MAX_VALUE) == 1, "Keep lost ink");
        ink.clear();
        test(ink.empty(), "Clear retained permanent stroke");
    }

    private static void contacts() {
        Viewport v = new Viewport();
        v.fit(12, 12, 1900, 1200, 16f / 9);
        v.zoomPan(600, 600, 540, 500, 4);
        InkLayer ink = new InkLayer();
        ink.style = InkLayer.Style.DASHED;
        ink.widthDp = 7;
        ink.color = 0xffffa53e;
        for (int i = 0; i < 10; i++) ink.sample(i, 0, .25f, .2f, v, 2, i);
        InkLayer.Stroke s = ink.at(0);
        ink.color = 0xff000000;
        ink.style = InkLayer.Style.MARKER;
        ink.widthDp = 1;
        test(s.color == 0xffffa53e && s.style == InkLayer.Style.DASHED && s.width == 14, "Style snapshot");
        near(s.baseW, v.width * 4, "Stroke scale");
        near(s.baseH, v.height * 4, "Stroke scale");
        for (int j = 0; j < 1000; j++)
            ink.sample(0, 1, v.desktopX(20 + j), v.desktopY(160 + j / 2f), v, 2, j + 10);
        ink.sample(0, 2, 1, 1, v, 2, 1020);
        test(s.points() == 1002 && s.x(1001) == 1 && s.y(1001) == 1, "Batched points or final position");
        ink.sample(1, 3, 0, 0, v, 2, 1030);
        test(ink.size() == 9, "Contact cancellation affected other strokes");
        ink.cancelActive();
        test(ink.size() == 1 && ink.at(0) == s, "Active cancellation affected completed stroke");
        v.reset();
        v.fit(8, 48, 1050, 2370, 16f / 9);
        v.zoomPan(350, 1180, 350, 1180, 1.25f);
        for (int j = 1; j <= 1000; ++j) {
            float x = s.x(j), y = s.y(j);
            // The ink layer translates to the transformed origin and scales the path.
            double rx = v.phoneX(0) + s.baseW * x * (v.width / v.extent / s.baseW);
            double ry = v.phoneY(0) + s.baseH * y * (v.height / v.extent / s.baseH);
            test(Math.abs(rx - v.phoneX(x)) < .001 && Math.abs(ry - v.phoneY(y)) < .001,
                    "Ink moved relative to the Windows point after pan, rotation or zoom");
        }
        ink.sample(2, 0, .5f, .7f, v, 2, 1100);
        ink.clear();
        ink.sample(2, 1, .6f, .8f, v, 2, 1120);
        ink.sample(2, 2, .6f, .8f, v, 2, 1125);
        test(ink.empty(), "Cleared stroke resumed without a fresh down");
    }

    public static void main(String[] args) {
        timing();
        contacts();
        System.out.println("PASS: local pen, 2,001 fade samples, ten contacts, cancellation, clear and 1,000 zoomed positions");
    }
}
