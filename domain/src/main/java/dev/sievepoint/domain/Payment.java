package dev.sievepoint.domain;

import java.time.Duration;
import java.time.Instant;

/**
 * A payment that somebody wants to make.
 *
 * @param at event time: when the customer paid, not when we heard of it
 */
public record Payment(
        String id,
        String customer,
        String card,
        long amountCents,
        String currency,
        Instant at,
        Place place,
        String device,
        String merchant) {

    /** Amounts are compared with each other, so there is only one currency. */
    public static final String CURRENCY = "EUR";

    /** How far the clock of whoever sends a payment may be ahead of ours. */
    public static final Duration CLOCK_SKEW = Duration.ofMinutes(1);

    /** Whoever sends less has lost the time. It also leaves room for windows before the first payment. */
    private static final Instant EARLIEST = Instant.parse("2000-01-01T00:00:00Z");

    private static final int LONGEST_ID = 64;
    private static final long HIGHEST_AMOUNT = 100_000_000_00L;

    public Payment {
        Checks.text("id", id, LONGEST_ID);
        Checks.text("customer", customer, LONGEST_ID);
        Checks.text("card", card, LONGEST_ID);
        Checks.text("device", device, LONGEST_ID);
        Checks.text("merchant", merchant, LONGEST_ID);
        if (amountCents <= 0 || amountCents > HIGHEST_AMOUNT) {
            throw new InvalidPayment("amount must be between 1 and %d cents".formatted(HIGHEST_AMOUNT));
        }
        if (!CURRENCY.equals(currency)) {
            throw new InvalidPayment("currency must be " + CURRENCY);
        }
        if (at == null || at.isBefore(EARLIEST)) {
            throw new InvalidPayment("the time must be after 2000");
        }
        if (place == null) {
            throw new InvalidPayment("the place is missing");
        }
    }

    /**
     * A payment from the future would make every honest one after it look late, so it is refused.
     *
     * @param received the time of the broker and not of this computer, so a replay comes to the same answer
     */
    public void requirePast(Instant received) {
        if (at.isAfter(received.plus(CLOCK_SKEW))) {
            throw new InvalidPayment("the time is in the future");
        }
    }
}
