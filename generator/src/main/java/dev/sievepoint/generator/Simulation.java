package dev.sievepoint.generator;

import dev.sievepoint.domain.Payment;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Iterator;
import java.util.PriorityQueue;
import java.util.SplittableRandom;

/** An endless series of records in the order in which they arrive. */
public final class Simulation implements Iterator<Arrival> {

    private static final int MOST_COMMON_DELAY_MILLIS = 3_000;
    private static final Duration WITHIN_GRACE = Duration.ofMinutes(4);
    private static final Duration VERY_LATE = Duration.ofHours(3);

    private final Customers customers;
    private final Scenario scenario;
    private final SplittableRandom random;
    private final PriorityQueue<Arrival> waiting = new PriorityQueue<>(Comparator.comparing(Arrival::at)
            .thenComparing(arrival -> arrival.labelled().payment().id()));
    private Instant complete;
    private int day;
    private long number;

    public Simulation(Scenario scenario) {
        this.scenario = scenario;
        customers = new Customers(scenario);
        random = new SplittableRandom(~scenario.seed());
        complete = scenario.start();
    }

    @Override
    public boolean hasNext() {
        return true;
    }

    /** Nothing arrives before it happened, so what arrives before the end of the last day that was made is final. */
    @Override
    public Arrival next() {
        while (waiting.isEmpty() || !waiting.peek().at().isBefore(complete)) {
            for (Customers.Draft draft : customers.day(day)) {
                send(new Labelled(customers.number(draft, ++number), draft.fraud()));
            }
            day++;
            complete = scenario.start().plus(Customers.DAY.multipliedBy(day));
        }
        return waiting.remove();
    }

    private void send(Labelled labelled) {
        Payment payment = labelled.payment();
        if (!scenario.disorder()) {
            waiting.add(new Arrival(payment.at(), labelled, false));
            return;
        }
        double fate = random.nextDouble();
        long delay = random.nextLong(MOST_COMMON_DELAY_MILLIS);
        if (fate < 0.01) {
            delay = random.nextLong(WITHIN_GRACE.toMillis());
        } else if (fate < 0.011) {
            delay = random.nextLong(WITHIN_GRACE.toMillis(), VERY_LATE.toMillis());
        }
        Instant at = payment.at().plusMillis(delay);
        if (fate > 0.9995) {
            // Whoever sent it sees no answer and sends it again.
            waiting.add(new Arrival(at, labelled, true));
            waiting.add(new Arrival(at.plusSeconds(1), labelled, false));
            return;
        }
        waiting.add(new Arrival(at, labelled, false));
        if (fate > 0.995) {
            waiting.add(new Arrival(at.plusMillis(1 + random.nextLong(60_000)), labelled, false));
        }
    }
}
