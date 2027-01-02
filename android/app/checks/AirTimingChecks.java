package eu.pulzargames.remote;

public class AirTimingChecks {
    public static void main(String[] args) {
        AirTiming defaults = new AirTiming(AirTiming.DEFAULT_AIM, AirTiming.DEFAULT_MOVE);
        if (defaults.aim != 150 || defaults.move != 1000) throw new AssertionError();
        for (int aim = 0; aim <= 1500; aim += 25) {
            for (int move = 0; move <= 3000; move += 25) {
                AirTiming t = new AirTiming(aim, move);
                if (t.aim != aim || t.move != Math.max(aim, move)
                        || t.canClick(aim) || (aim > 0 && !t.canClick(aim - 1))
                        || !t.canMove(t.move) || t.canMove(t.move - 1)) throw new AssertionError();
            }
        }
        AirTiming invalid = new AirTiming(-100, 9000);
        if (invalid.aim != 0 || invalid.move != 3000) throw new AssertionError();
        System.out.println("Air mouse timing boundaries passed");
    }
}
