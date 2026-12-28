package dev.sievepoint.domain;

import static dev.sievepoint.domain.Payments.NOON;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DeviceWatchTest {

    private static final Ruleset RULES = new Ruleset(
            1,
            Limits.DEFAULT,
            List.of(
                    new Rule("amount", 1, 10, new Condition.Amount(1)),
                    new Rule("shared", 1, 10, new Condition.SharedDevice(3, Duration.ofHours(1)))));

    private final Heap memory = new Heap();
    private final DeviceWatch watch = new DeviceWatch(memory);

    private List<RuleResult> see(String customer, Duration afterNoon) {
        Instant at = NOON.plus(afterNoon);
        return watch.see(new Sighting("DEV-1", at, customer + at, customer), RULES.rules());
    }

    @Test
    void theThirdCustomerWithinTheWindowMatches() {
        assertThat(see("A", Duration.ZERO)).isEmpty();
        assertThat(see("A", Duration.ofMinutes(1))).isEmpty();
        assertThat(see("B", Duration.ofMinutes(2))).isEmpty();
        assertThat(see("C", Duration.ofMinutes(60))).singleElement().satisfies(result -> {
            assertThat(result.ruleId()).isEqualTo("shared");
            assertThat(result.facts())
                    .containsEntry("customers", "3")
                    .containsEntry("payments", "3")
                    .containsEntry("others", "A B");
        });
    }

    @Test
    void whoPaidBeforeTheWindowDoesNotCount() {
        see("A", Duration.ZERO);
        see("B", Duration.ofMinutes(1));
        assertThat(see("C", Duration.ofMinutes(61))).isEmpty();
    }

    @Test
    void whatNoWindowCanReachIsForgotten() {
        see("A", Duration.ZERO);
        see("B", Duration.ofHours(24).plusMinutes(6));
        assertThat(memory.sightings).extracting(Sighting::customer).containsExactly("B");

        // It came more than a day late. It must not stay forever.
        assertThat(see("C", Duration.ZERO)).isEmpty();
        assertThat(memory.sightings).extracting(Sighting::customer).containsExactly("B");
    }

    private static final class Heap implements DeviceMemory {

        private final List<Sighting> sightings = new ArrayList<>();

        @Override
        public Optional<Sighting> newest(String device) {
            return sightings.stream().max(Comparator.comparing(Sighting::at));
        }

        @Override
        public List<Sighting> between(String device, Instant after, Instant until) {
            return sightings.stream()
                    .filter(sighting ->
                            sighting.at().isAfter(after) && !sighting.at().isAfter(until))
                    .toList();
        }

        @Override
        public void remember(Sighting sighting) {
            sightings.add(sighting);
        }

        @Override
        public void forget(String device, Instant before) {
            sightings.removeIf(sighting -> sighting.at().isBefore(before));
        }
    }
}
