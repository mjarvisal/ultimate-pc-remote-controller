package eu.pulzargames.remote;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Mapping configuration is immutable for the duration of a gesture. */
final class GyroProfile {
    static final int MAX_ROUTES = 12, MAX_CUSTOM = 24, MAX_NAME = 32;
    enum Activation { ALWAYS, HOLD, LT, RT, LB, RB }
    enum Axis { YAW, PITCH, ROLL }
    enum Signal { ANGLE, RATE }
    enum Target { LX, LY, RX, RY, LT, RT, MOUSE_X, MOUSE_Y }
    enum Polarity { BOTH, POSITIVE, NEGATIVE }
    enum Mix { ADD, SUBTRACT }

    static final class Route {
        final Axis axis;
        final Signal signal;
        final Target target;
        final Polarity polarity;
        final Mix mix;
        final int sensitivity, deadzone;

        Route(Axis axis, Signal signal, Target target, Polarity polarity, Mix mix,
              int sensitivity, int deadzone) {
            if (sensitivity < 1 || sensitivity > 400 || deadzone < 0 || deadzone > 40)
                throw new IllegalArgumentException("Invalid sensitivity or deadzone");
            this.axis = Objects.requireNonNull(axis);
            this.signal = Objects.requireNonNull(signal);
            this.target = Objects.requireNonNull(target);
            this.polarity = Objects.requireNonNull(polarity);
            this.mix = Objects.requireNonNull(mix);
            this.sensitivity = sensitivity;
            this.deadzone = deadzone;
        }
    }

    final String id, name;
    final Activation activation;
    final List<Route> routes;
    final boolean preset;

    GyroProfile(String id, String name, Activation activation, List<Route> routes, boolean preset) {
        this.id = Objects.requireNonNull(id);
        this.name = Objects.requireNonNull(name).trim();
        if (this.name.isEmpty() || this.name.length() > MAX_NAME || routes.size() > MAX_ROUTES)
            throw new IllegalArgumentException("Invalid gyro profile");
        this.activation = Objects.requireNonNull(activation);
        for (Route route : routes) Objects.requireNonNull(route);
        this.routes = Collections.unmodifiableList(new ArrayList<>(routes));
        this.preset = preset;
    }
}
