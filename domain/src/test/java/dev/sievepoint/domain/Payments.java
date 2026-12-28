package dev.sievepoint.domain;

import java.time.Duration;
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

    static Payment at(Instant at) {
        return new Payment("TXN-" + at, "CUS-1", "CRD-1", 10_00, "EUR", at, BERLIN, "DEV-1", "MER-1");
    }

    /** Some time after noon, or before it. */
    static Payment at(Duration afterNoon) {
        return at(NOON.plus(afterNoon));
    }

    static Payment in(Place place, Payment payment) {
        return new Payment(
                payment.id(),
                payment.customer(),
                payment.card(),
                payment.amountCents(),
                payment.currency(),
                payment.at(),
                place,
                payment.device(),
                payment.merchant());
    }

    static Payment with(String device, Payment payment) {
        return new Payment(
                payment.id(),
                payment.customer(),
                payment.card(),
                payment.amountCents(),
                payment.currency(),
                payment.at(),
                payment.place(),
                device,
                payment.merchant());
    }

    static Payment over(long cents, Payment payment) {
        return new Payment(
                payment.id(),
                payment.customer(),
                payment.card(),
                cents,
                payment.currency(),
                payment.at(),
                payment.place(),
                payment.device(),
                payment.merchant());
    }
}
