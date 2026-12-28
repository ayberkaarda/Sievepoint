package dev.sievepoint.domain;

import java.time.Duration;
import java.time.Instant;

/** How long the history of a customer waits for payments that arrive late. */
public final class Grace {

    /** The longest window that a rule can have. */
    public static final Duration LONGEST_WINDOW = Duration.ofHours(24);

    /** How far a payment may be behind the newest one of the same customer. */
    public static final Duration PERIOD = Duration.ofMinutes(5);

    /** With this much of the past, every rule can be answered for every payment within the grace period. */
    public static final Duration KEPT = LONGEST_WINDOW.plus(PERIOD);

    private Grace() {}

    /**
     * Compares with the same customer only. What others do, and how partitions are divided, changes nothing.
     *
     * @param newest the latest time at which the customer paid so far
     */
    static Lateness of(Instant at, Instant newest) {
        if (!at.isBefore(newest)) {
            return Lateness.ON_TIME;
        }
        return at.isBefore(newest.minus(PERIOD)) ? Lateness.TOO_LATE : Lateness.LATE;
    }
}
