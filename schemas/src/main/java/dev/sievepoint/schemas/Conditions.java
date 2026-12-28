package dev.sievepoint.schemas;

import dev.sievepoint.domain.Condition;
import dev.sievepoint.domain.Condition.Velocity.Measure;
import java.time.Duration;
import java.util.Map;

/** Conditions as a kind and some numbers, which is how they travel and how they are stored. */
public final class Conditions {

    /** The kinds of conditions. */
    public enum Kind {
        AMOUNT,
        VELOCITY,
        TRAVEL,
        NEW_DEVICE,
        SPENDING,
        SHARED_DEVICE
    }

    private Conditions() {}

    public static Kind kind(Condition condition) {
        return switch (condition) {
            case Condition.Amount _ -> Kind.AMOUNT;
            case Condition.Velocity _ -> Kind.VELOCITY;
            case Condition.Travel _ -> Kind.TRAVEL;
            case Condition.NewDevice _ -> Kind.NEW_DEVICE;
            case Condition.Spending _ -> Kind.SPENDING;
            case Condition.SharedDevice _ -> Kind.SHARED_DEVICE;
        };
    }

    public static Map<String, String> parameters(Condition condition) {
        return switch (condition) {
            case Condition.Amount amount -> Map.of("overCents", Long.toString(amount.overCents()));
            case Condition.Velocity velocity ->
                Map.of(
                        "measure", velocity.measure().name(),
                        "atLeast", Long.toString(velocity.atLeast()),
                        "windowSeconds", Long.toString(velocity.window().toSeconds()));
            case Condition.Travel travel ->
                Map.of(
                        "overKmh", Integer.toString(travel.overKmh()),
                        "fromKm", Integer.toString(travel.fromKm()));
            case Condition.NewDevice device ->
                Map.of("newForSeconds", Long.toString(device.newFor().toSeconds()));
            case Condition.Spending spending ->
                Map.of(
                        "atLeastPercent", Integer.toString(spending.atLeastPercent()),
                        "minPayments", Integer.toString(spending.minPayments()));
            case Condition.SharedDevice shared ->
                Map.of(
                        "customers", Integer.toString(shared.customers()),
                        "windowSeconds", Long.toString(shared.window().toSeconds()));
        };
    }

    /**
     * Puts a condition together again.
     *
     * @throws IllegalArgumentException if the kind is unknown, or a parameter is missing, unknown or out of range
     */
    public static Condition of(String kind, Map<String, String> parameters) {
        Parameters given = new Parameters(parameters);
        Condition condition = switch (Kind.valueOf(kind)) {
            case AMOUNT -> new Condition.Amount(given.number("overCents"));
            case VELOCITY ->
                new Condition.Velocity(
                        Measure.valueOf(given.text("measure")),
                        given.number("atLeast"),
                        Duration.ofSeconds(given.number("windowSeconds")));
            case TRAVEL -> new Condition.Travel(given.integer("overKmh"), given.integer("fromKm"));
            case NEW_DEVICE -> new Condition.NewDevice(Duration.ofSeconds(given.number("newForSeconds")));
            case SPENDING -> new Condition.Spending(given.integer("atLeastPercent"), given.integer("minPayments"));
            case SHARED_DEVICE ->
                new Condition.SharedDevice(
                        given.integer("customers"), Duration.ofSeconds(given.number("windowSeconds")));
        };
        if (!parameters.keySet().equals(parameters(condition).keySet())) {
            throw new IllegalArgumentException("%s has the parameters %s and no others"
                    .formatted(kind, parameters(condition).keySet()));
        }
        return condition;
    }

    private record Parameters(Map<String, String> values) {

        String text(String name) {
            String value = values.get(name);
            if (value == null) {
                throw new IllegalArgumentException(name + " is missing");
            }
            return value;
        }

        long number(String name) {
            return Long.parseLong(text(name));
        }

        int integer(String name) {
            return Integer.parseInt(text(name));
        }
    }
}
