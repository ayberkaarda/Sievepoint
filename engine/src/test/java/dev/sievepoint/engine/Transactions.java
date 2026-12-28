package dev.sievepoint.engine;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Place;
import java.time.Instant;

/** Payments for tests. */
final class Transactions {

    static final Instant NOON = Instant.parse("2026-03-01T12:00:00Z");

    private Transactions() {}

    static Payment payment(String id, String customer, long cents) {
        return new Payment(
                id, customer, "CRD-1", cents, "EUR", NOON, new Place("Berlin", "DE", 52.52, 13.405), "DEV-1", "MER-1");
    }
}
