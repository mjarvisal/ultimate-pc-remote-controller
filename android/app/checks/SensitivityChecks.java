package eu.pulzargames.remote;

public final class SensitivityChecks {
    private static void require(boolean valid, String why) {
        if (!valid) throw new AssertionError(why);
    }

    public static void main(String[] args) {
        require(Sensitivity.DEFAULT == 100, "Reset must restore 100%");
        for (int n = 0; n <= 1000; n++) {
            int accepted = Sensitivity.parse(Integer.toString(n));
            require(accepted == (n >= 25 && n <= 300 ? n : -1), "Incorrect bounds for " + n);
        }
        for (String invalid : new String[]{"", " ", "+55", "-100", "3.5", "10.0", "42%", "1e2",
                "9 0", "2147483648", "0001", "3/4", "not a number"}) {
            require(Sensitivity.parse(invalid) == -1, "Invalid entry accepted " + invalid);
        }
        require(Sensitivity.parse("  123 ") == 123 && Sensitivity.parse("١٣٧") == 137, "Numeric input");
        for (int n = 25; n <= 300; n++) {
            float gain = n / 100f;
            require(Math.abs(Sensitivity.unitsPerDp(1, gain, 3f) - 1.75f * gain) < .0001f, "Pointer gain");
            require(Math.abs(Sensitivity.unitsPerDp(2, 3f, gain) * 42 - 120 * gain) < .0001f, "Scroll gain");
        }
        System.out.println("PASS: 276 sensitivity values, independent pointer and scroll scaling, invalid input and reset");
    }
}
