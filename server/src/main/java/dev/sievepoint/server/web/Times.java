package dev.sievepoint.server.web;

import java.time.Instant;

/** Times that clients send. */
public final class Times {

    private static final Instant FIRST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("9999-12-31T00:00:00Z");

    private Times() {}

    /** Whether it is a time that people mean. Java knows years that the database cannot store. */
    public static boolean isPossible(Instant at) {
        return !at.isBefore(FIRST) && at.isBefore(END);
    }
}
