package dev.sievepoint.generator;

import static org.assertj.core.api.Assertions.assertThat;

import dev.sievepoint.domain.Payment;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.kafka.common.utils.Utils;
import org.junit.jupiter.api.Test;

class PastTest {

    private static final int PARTITIONS = 4;
    private static final Instant START = Instant.parse("2026-03-01T00:00:00Z");
    private static final Instant NOW = START.plus(Duration.ofDays(3));
    private static final Scenario SCENARIO = new Scenario(7, 200, 3, 0.02, true, START);
    /** What a run that begins now would play. */
    private static final Scenario WANTED = SCENARIO.startingAt(NOW.minus(Duration.ofDays(1)));

    private static List<Arrival> series(Scenario scenario, Instant end) {
        Simulation simulation = new Simulation(scenario);
        List<Arrival> arrivals = new ArrayList<>();
        for (Arrival next = simulation.next(); next.at().isBefore(end); next = simulation.next()) {
            arrivals.add(next);
        }
        return arrivals;
    }

    private static Past after(List<Arrival> arrivals) {
        long[] sent = new long[PARTITIONS];
        Map<Integer, Optional<Payment>> last = new HashMap<>();
        for (Arrival arrival : arrivals) {
            Payment payment = arrival.labelled().payment();
            int partition = Utils.toPositive(Utils.murmur2(Utils.utf8(payment.customer()))) % PARTITIONS;
            sent[partition]++;
            last.put(partition, arrival.broken() ? Optional.empty() : Optional.of(payment));
        }
        return new Past(List.of(sent[0], sent[1], sent[2], sent[3]), last);
    }

    private static List<Arrival> rest(Past past) {
        Past.Skip skip = past.new Skip();
        return series(SCENARIO, NOW).stream()
                .filter(arrival -> !skip.isThere(arrival))
                .toList();
    }

    @Test
    void goesOnBehindTheLastRecord() {
        List<Arrival> all = series(SCENARIO, NOW);
        Past past = after(all.subList(0, 1000));

        assertThat(past.continues(WANTED, NOW)).contains(SCENARIO);
        assertThat(rest(past)).isEqualTo(all.subList(1000, all.size()));
    }

    @Test
    void sendsNothingAgainIfNothingIsMissing() {
        Past past = after(series(SCENARIO, NOW));

        assertThat(past.continues(WANTED, NOW)).contains(SCENARIO);
        assertThat(rest(past)).isEmpty();
    }

    /** A sender that is killed has not sent the same amount to each partition. */
    @Test
    void eachPartitionGoesOnWhereItIs() {
        List<Arrival> all = series(SCENARIO, NOW);
        Past short0 = after(all.subList(0, 500));
        Past long0 = after(all.subList(0, 900));
        Past past = new Past(
                List.of(
                        short0.sent().get(0),
                        long0.sent().get(1),
                        long0.sent().get(2),
                        long0.sent().get(3)),
                Map.of(
                        0, short0.last().get(0),
                        1, long0.last().get(1),
                        2, long0.last().get(2),
                        3, long0.last().get(3)));

        assertThat(past.continues(WANTED, NOW)).contains(SCENARIO);
        assertThat(rest(past))
                .hasSize(all.size()
                        - 900
                        + (int) (long0.sent().get(0) - short0.sent().get(0)));
    }

    @Test
    void doesNotGoOnWithTheSeriesOfOtherSettings() {
        Past past = after(series(SCENARIO, NOW));

        assertThat(past.continues(new Scenario(8, 200, 3, 0.02, true, NOW), NOW))
                .isEmpty();
        assertThat(past.continues(new Scenario(7, 100, 3, 0.02, true, NOW), NOW))
                .isEmpty();
        assertThat(past.continues(new Scenario(7, 200, 3, 0.01, true, NOW), NOW))
                .isEmpty();
    }

    @Test
    void doesNotGoOnIfSomebodyElseSentPayments() {
        Past past = after(series(SCENARIO, NOW));
        List<Long> more = new ArrayList<>(past.sent());
        more.set(2, more.get(2) + 1);

        assertThat(new Past(more, past.last()).continues(WANTED, NOW)).isEmpty();
    }

    @Test
    void anEmptyTopicHasNoSeries() {
        Past past = new Past(List.of(0L, 0L, 0L, 0L), Map.of());

        assertThat(past.isEmpty()).isTrue();
        assertThat(past.continues(WANTED, NOW)).isEmpty();
    }

    @Test
    void theNumberOfAPaymentSaysWhenTheRunBegan() {
        String id = series(SCENARIO, NOW).getFirst().labelled().payment().id();

        assertThat(Customers.start(id)).contains(START);
        assertThat(Customers.start("TXN-MINE")).isEmpty();
        assertThat(Customers.start("TXN-ZZZZZZZZZZZZZZZZZ-000001")).isEmpty();
    }
}
