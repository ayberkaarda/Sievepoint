package dev.sievepoint.generator;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Settings from the environment, as containers have them. */
record Settings(Map<String, String> environment) {

    String kafka() {
        return environment.getOrDefault("SIEVEPOINT_KAFKA", "localhost:9092");
    }

    String registry() {
        return environment.getOrDefault("SIEVEPOINT_REGISTRY", "http://localhost:8085");
    }

    long seed() {
        return Long.parseLong(environment.getOrDefault("SEED", "20261228"));
    }

    int customers() {
        return Integer.parseInt(environment.getOrDefault("CUSTOMERS", "20000"));
    }

    double paymentsPerDay() {
        return Double.parseDouble(environment.getOrDefault("PAYMENTS_PER_DAY", "3"));
    }

    double fraudShare() {
        return Double.parseDouble(environment.getOrDefault("FRAUD_SHARE", "0.002"));
    }

    /** How much of the past is made at once, before the generator goes on in real time. */
    Duration history() {
        return Duration.parse(environment.getOrDefault("HISTORY", "PT24H"));
    }

    /** Payments per second of each step of a measurement. */
    List<Integer> rates() {
        return Arrays.stream(environment.getOrDefault("RATES", "500").split(","))
                .map(Integer::valueOf)
                .toList();
    }

    /** How long each step takes. */
    Duration duration() {
        return Duration.parse(environment.getOrDefault("DURATION", "PT30S"));
    }

    boolean live() {
        return Boolean.parseBoolean(environment.getOrDefault("LIVE", "true"));
    }
}
