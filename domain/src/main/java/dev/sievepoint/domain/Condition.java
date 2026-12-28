package dev.sievepoint.domain;

import java.time.Duration;

/**
 * When a rule matches. A rule is one of these records with numbers in it and never code: whoever may change rules
 * cannot make the engine run anything.
 */
public sealed interface Condition {

    /** Whether the payment alone is not enough for an answer. */
    default boolean needsHistory() {
        return true;
    }

    /** The amount is above a limit. */
    record Amount(long overCents) implements Condition {

        public Amount {
            within("overCents", overCents, 1, 1_000_000_00L);
        }

        @Override
        public boolean needsHistory() {
            return false;
        }
    }

    /**
     * The customer paid often or much within a short time.
     *
     * @param atLeast payments or cents, this payment included
     */
    record Velocity(Measure measure, long atLeast, Duration window) implements Condition {

        public enum Measure {
            COUNT,
            SUM_CENTS
        }

        public Velocity {
            within("atLeast", atLeast, 2, measure == Measure.COUNT ? 1_000 : 1_000_000_00L);
            within("window in seconds", window.toSeconds(), 1, Grace.LONGEST_WINDOW.toSeconds());
        }
    }

    /**
     * The customer cannot have come from the place of the last payment in this time.
     *
     * @param fromKm shorter ways do not count, because places are not exact
     */
    record Travel(int overKmh, int fromKm) implements Condition {

        public Travel {
            within("overKmh", overKmh, 50, 10_000);
            within("fromKm", fromKm, 0, 20_000);
        }
    }

    /**
     * The customer has paid before, but not with this device.
     *
     * @param newFor how long a device stays new after its first payment. Whoever steals a card uses it more than once
     */
    record NewDevice(Duration newFor) implements Condition {

        public NewDevice {
            within("newFor in seconds", newFor.toSeconds(), 0, Grace.LONGEST_WINDOW.toSeconds());
        }
    }

    /**
     * The amount is a multiple of what the customer usually pays: the mean of the 30 days before.
     *
     * @param minPayments with fewer payments in these days nothing is usual yet
     */
    record Spending(int atLeastPercent, int minPayments) implements Condition {

        public Spending {
            within("atLeastPercent", atLeastPercent, 101, 100_000);
            within("minPayments", minPayments, 1, 1_000);
        }
    }

    /**
     * The device paid for many customers within a short time. Asked after the decision, because the payments of other
     * customers are elsewhere. See {@link DeviceWatch}.
     */
    record SharedDevice(int customers, Duration window) implements Condition {

        public SharedDevice {
            within("customers", customers, 2, 1_000);
            within("window in seconds", window.toSeconds(), 1, Grace.LONGEST_WINDOW.toSeconds());
        }

        @Override
        public boolean needsHistory() {
            return false;
        }
    }

    private static void within(String name, long value, long lowest, long highest) {
        if (value < lowest || value > highest) {
            throw new IllegalArgumentException("%s must be between %d and %d".formatted(name, lowest, highest));
        }
    }
}
