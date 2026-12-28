package dev.sievepoint.domain;

import java.time.Instant;

/**
 * What the history keeps of a payment.
 *
 * @param counts whether rules see it. A payment that came too late is only kept to recognise it if it comes again
 */
public record PastPayment(String id, Instant at, long amountCents, Place place, boolean counts) {

    static PastPayment of(Payment payment, boolean counts) {
        return new PastPayment(payment.id(), payment.at(), payment.amountCents(), payment.place(), counts);
    }

    boolean isTheSameAs(Payment payment) {
        return amountCents == payment.amountCents() && place.equals(payment.place());
    }
}
