package eu.pulzargames.remote;

/** Both deadlines are relative to the same finger-down event. */
final class AirTiming {
    static final String AIM = "airAimMs", MOVE = "airMoveMs";
    static final int DEFAULT_AIM = 150, DEFAULT_MOVE = 1000;
    static final int STEP = 25, MAX_AIM = 1500, MAX_MOVE = 3000;
    final int aim, move;

    AirTiming(int aim, int move) {
        this.aim = Math.max(0, Math.min(MAX_AIM, aim));
        this.move = Math.max(this.aim, Math.min(MAX_MOVE, move));
    }

    boolean canClick(long elapsed) { return elapsed < aim; }
    boolean canMove(long elapsed) { return elapsed >= move; }
}
