package dev.sievepoint.generator;

import java.time.Instant;

/**
 * What the generator plays. The same scenario gives the same records, byte for byte.
 *
 * @param paymentsPerDay how many honest payments a customer makes on average
 * @param fraudShare the share of days on which a customer is hit by one of the patterns
 * @param disorder whether records come late, twice or broken, as they do in real systems
 */
public record Scenario(
        long seed, int customers, double paymentsPerDay, double fraudShare, boolean disorder, Instant start) {

    public Scenario {
        if (customers < 1 || !(paymentsPerDay > 0) || !(fraudShare >= 0 && fraudShare <= 1)) {
            throw new IllegalArgumentException("customers and payments must be positive, the share between 0 and 1");
        }
    }

    Scenario startingAt(Instant other) {
        return new Scenario(seed, customers, paymentsPerDay, fraudShare, disorder, other);
    }
}
