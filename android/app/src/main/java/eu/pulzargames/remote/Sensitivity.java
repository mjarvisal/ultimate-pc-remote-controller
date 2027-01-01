package eu.pulzargames.remote;

/** Percentages are absolute. The default motion is one wheel detent per 42 dp. */
final class Sensitivity {
    static final int MIN = 25, MAX = 300, DEFAULT = 100;

    static int parse(String value) {
        String s = value.trim();
        if (s.isEmpty() || s.length() > 3) return -1;
        int n = 0;
        for (int i = 0; i < s.length(); ++i) {
            int digit = Character.digit(s.charAt(i), 10);
            if (digit < 0) return -1;
            n = n * 10 + digit;
        }
        return n >= MIN && n <= MAX ? n : -1;
    }

    static float unitsPerDp(int fingers, float pointerGain, float scrollGain) {
        return fingers == 1 ? 1.75f * pointerGain : 120f / 42 * scrollGain;
    }
}
