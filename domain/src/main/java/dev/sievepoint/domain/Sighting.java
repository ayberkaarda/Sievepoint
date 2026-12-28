package dev.sievepoint.domain;

import java.time.Instant;

/** A device paid for a customer. */
public record Sighting(String device, Instant at, String payment, String customer) {

    public static Sighting of(Payment payment) {
        return new Sighting(payment.device(), payment.at(), payment.id(), payment.customer());
    }
}
