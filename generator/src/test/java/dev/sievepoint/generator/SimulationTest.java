package dev.sievepoint.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class SimulationTest {

    private static final Instant START = Instant.parse("2026-03-01T00:00:00Z");

    private static List<Arrival> days(long seed, int days, boolean disorder) {
        Simulation simulation = new Simulation(new Scenario(seed, 500, 3, 0.02, disorder, START));
        List<Arrival> arrivals = new ArrayList<>();
        Instant end = START.plus(Duration.ofDays(days));
        for (Arrival next = simulation.next(); next.at().isBefore(end); next = simulation.next()) {
            arrivals.add(next);
        }
        return arrivals;
    }

    @Test
    void theSameSeedGivesTheSameRecords() {
        assertThat(days(7, 3, true)).isEqualTo(days(7, 3, true)).isNotEqualTo(days(8, 3, true));
    }

    /** Keeps the series from changing by accident: published measurements were made with it. */
    @Test
    void theSeriesStaysTheSameOnEveryComputer() {
        assertThat(days(7, 3, true).toString().hashCode()).isEqualTo(PINNED);
    }

    private static final int PINNED = -1570975931;

    @Test
    void hasEveryPatternAndMostlyHonestPayments() {
        List<Arrival> arrivals = days(7, 10, false);
        Set<Pattern> patterns = arrivals.stream()
                .flatMap(arrival -> arrival.labelled().fraud().stream())
                .collect(Collectors.toSet());
        long fraud = arrivals.stream()
                .filter(arrival -> arrival.labelled().fraud().isPresent())
                .count();

        assertThat(patterns).isEqualTo(EnumSet.allOf(Pattern.class));
        assertThat(arrivals).hasSizeBetween(13_000, 17_000);
        assertThat((double) fraud / arrivals.size()).isBetween(0.01, 0.06);
    }

    @Test
    void recordsArriveInOrderAndAfterTheyHappened() {
        assertThat(days(7, 5, true))
                .isSortedAccordingTo(Comparator.comparing(Arrival::at))
                .allMatch(arrival ->
                        !arrival.at().isBefore(arrival.labelled().payment().at()));
    }

    @Test
    void someRecordsComeLateTwiceOrBroken() {
        List<Arrival> arrivals = days(7, 10, true);
        long payments = arrivals.stream()
                .map(arrival -> arrival.labelled().payment().id())
                .distinct()
                .count();

        assertThat(payments).isLessThan(arrivals.size());
        assertThat(arrivals)
                .anyMatch(Arrival::broken)
                .anyMatch(arrival ->
                        arrival.at().isAfter(arrival.labelled().payment().at().plus(Duration.ofMinutes(5))));
    }
}
