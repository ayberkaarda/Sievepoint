package dev.sievepoint.domain;

import java.time.Instant;

/** Payments for tests, which only say what matters to them. */
final class Payments {

    static final Place BERLIN = new Place("Berlin", "DE", 52.5200, 13.4050);
    static final Place LISBON = new Place("Lisbon", "PT", 38.7223, -9.1393);
    static final Instant NOON = Instant.parse("2026-03-01T12:00:00Z");

    private Payments() {}

    static Payment of(long cents) {
        return new Payment("TXN-1", "CUS-1", "CRD-1", cents, "EUR", NOON, BERLIN, "DEV-1", "MER-1");
    }
}
