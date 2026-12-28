package dev.sievepoint.domain;

import java.time.Instant;

/**
 * What the history keeps of a payment.
 *
 * @param print stands for the card, the device and the merchant, which nobody asks for again
 * @param counts whether rules see it. A payment that came too late is only kept to recognise it if it comes again
 * @param known the time up to which the customer had paid when it came. For a payment that counts this is its own time.
 *     It is forgotten a day after that
 */
public record PastPayment(
        String id, Instant at, long amountCents, Place place, long print, boolean counts, Instant known) {

    static PastPayment of(Payment payment) {
        return new PastPayment(
                payment.id(), payment.at(), payment.amountCents(), payment.place(), print(payment), true, payment.at());
    }

    static PastPayment tooLate(Payment payment, Instant newest) {
        return new PastPayment(
                payment.id(), payment.at(), payment.amountCents(), payment.place(), print(payment), false, newest);
    }

    boolean isTheSameAs(Payment payment) {
        return amountCents == payment.amountCents() && place.equals(payment.place()) && print == print(payment);
    }

    /** FNV-1a with 64 bits. It has to find mistakes, not attacks. */
    private static long print(Payment payment) {
        String text = payment.card() + '\0' + payment.device() + '\0' + payment.merchant();
        long hash = 0xcbf29ce484222325L;
        for (int place = 0; place < text.length(); place++) {
            hash = (hash ^ text.charAt(place)) * 0x100000001b3L;
        }
        return hash;
    }
}
