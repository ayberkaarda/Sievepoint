package dev.sievepoint.domain;

import dev.sievepoint.domain.RuleResult.Status;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Finds devices that pay for many customers. This needs the payments of other customers, which are on other partitions,
 * so it happens after the decision and cannot change it. What it finds is for people.
 */
public final class DeviceWatch {

    private static final int MOST_NAMES = 5;

    private final DeviceMemory memory;

    public DeviceWatch(DeviceMemory memory) {
        this.memory = memory;
    }

    /** Remembers who paid with the device, and returns the rules that match. */
    public List<RuleResult> see(Sighting sighting, Ruleset ruleset) {
        Instant newest = memory.newest(sighting.device())
                .map(Sighting::at)
                .filter(sighting.at()::isBefore)
                .orElse(sighting.at());
        Instant oldest = newest.minus(Grace.KEPT);
        if (!sighting.at().isBefore(oldest)) {
            memory.remember(sighting);
            memory.forget(sighting.device(), oldest);
        }
        return ruleset.rules().stream()
                .flatMap(rule -> rule.condition() instanceof Condition.SharedDevice shared
                        ? ask(rule, shared, sighting).stream()
                        : Optional.<RuleResult>empty().stream())
                .toList();
    }

    private Optional<RuleResult> ask(Rule rule, Condition.SharedDevice shared, Sighting sighting) {
        List<Sighting> seen = memory.between(sighting.device(), sighting.at().minus(shared.window()), sighting.at());
        List<String> customers =
                seen.stream().map(Sighting::customer).distinct().sorted().toList();
        if (customers.size() < shared.customers()) {
            return Optional.empty();
        }
        return Optional.of(new RuleResult(
                rule.id(),
                rule.version(),
                rule.points(),
                Status.MATCHED,
                Map.of(
                        "device", sighting.device(),
                        "customers", Integer.toString(customers.size()),
                        "payments", Integer.toString(seen.size()),
                        "others",
                                customers.stream()
                                        .filter(customer -> !customer.equals(sighting.customer()))
                                        .limit(MOST_NAMES)
                                        .collect(Collectors.joining(" ")))));
    }
}
