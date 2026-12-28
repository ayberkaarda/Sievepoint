package dev.sievepoint.domain;

/**
 * When a rule matches. A rule is one of these records with numbers in it and never code: whoever may change rules
 * cannot make the engine run anything.
 */
public sealed interface Condition {

    /** The amount is above a limit. */
    record Amount(long overCents) implements Condition {

        public Amount {
            within("overCents", overCents, 1, 1_000_000_00L);
        }
    }

    private static void within(String name, long value, long lowest, long highest) {
        if (value < lowest || value > highest) {
            throw new IllegalArgumentException("%s must be between %d and %d".formatted(name, lowest, highest));
        }
    }
}
