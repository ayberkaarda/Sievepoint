package dev.sievepoint.domain;

import static dev.sievepoint.domain.Payments.NOON;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;
import net.jqwik.api.constraints.IntRange;

/** What has to hold for every series of payments. */
class HistoryProperties {

    private static final List<Place> PLACES =
            List.of(Payments.BERLIN, Payments.LISBON, new Place("Prague", "CZ", 50.0755, 14.4378));

    /** The time since the payment before, the amount, the place and the device. */
    record Step(int seconds, int cents, int place, int device) {}

    @Provide
    Arbitrary<List<Step>> steps() {
        Arbitrary<Integer> seconds = Arbitraries.frequencyOf(
                Tuple.of(6, Arbitraries.integers().between(0, 300)),
                Tuple.of(3, Arbitraries.integers().between(0, 90_000)),
                Tuple.of(1, Arbitraries.integers().between(0, 40 * 86_400)));
        return Combinators.combine(
                        seconds,
                        Arbitraries.integers().between(1, 200_000),
                        Arbitraries.integers().between(0, PLACES.size() - 1),
                        Arbitraries.integers().between(0, 3))
                .as(Step::new)
                .list()
                .ofMinSize(1)
                .ofMaxSize(60);
    }

    private static List<Payment> payments(List<Step> steps) {
        List<Payment> payments = new ArrayList<>();
        Instant at = NOON;
        for (Step step : steps) {
            at = at.plusSeconds(step.seconds());
            payments.add(new Payment(
                    "TXN-%03d".formatted(payments.size()),
                    "CUS-1",
                    "CRD-1",
                    step.cents(),
                    "EUR",
                    at,
                    PLACES.get(step.place()),
                    "DEV-" + step.device(),
                    "MER-1"));
        }
        return payments;
    }

    private static List<Decision> decide(Memory memory, List<Payment> payments) {
        Decider decider = new Decider(memory);
        return payments.stream()
                .map(payment -> ((Verdict.Decided) decider.decide(payment, Ruleset.initial())).decision())
                .toList();
    }

    /** Forgetting must not change an answer, so a memory that never forgets has to agree. */
    @Property(tries = 300)
    void whatIsForgottenIsNeverMissed(@ForAll("steps") List<Step> steps) {
        List<Payment> payments = payments(steps);
        assertThat(decide(new HeapMemory(), payments)).isEqualTo(decide(new Elephant(), payments));
    }

    /**
     * Payments may overtake each other within the grace period. Afterwards the history is the same as if they had come
     * in order, so the next decision is too.
     */
    @Property(tries = 300)
    void afterTheGracePeriodTheOrderIsForgotten(
            @ForAll("steps") List<Step> steps, @ForAll long seed, @ForAll @IntRange(min = 0, max = 299) int spread) {
        List<Payment> inOrder = payments(steps);
        List<Payment> disorder = delayed(inOrder, new Random(seed), Duration.ofSeconds(spread));
        HeapMemory one = new HeapMemory();
        HeapMemory other = new HeapMemory();
        decide(one, inOrder);
        List<Decision> late = decide(other, disorder);

        assertThat(late).noneMatch(decision -> decision.lateness() == Lateness.TOO_LATE);
        Instant end = inOrder.getLast().at();
        for (Duration later : List.of(Duration.ofSeconds(1), Duration.ofMinutes(9), Duration.ofDays(2))) {
            Payment next = Payments.at(end.plus(later));
            assertThat(decide(one, List.of(next))).isEqualTo(decide(other, List.of(next)));
        }
    }

    private static List<Payment> delayed(List<Payment> payments, Random random, Duration longest) {
        record Arrival(Instant at, Payment payment) {}
        List<Payment> shuffled = new ArrayList<>(payments);
        Collections.shuffle(shuffled, random);
        return shuffled.stream()
                .map(payment -> new Arrival(payment.at().plusMillis(random.nextLong(longest.toMillis() + 1)), payment))
                .sorted(Comparator.comparing(Arrival::at))
                .map(Arrival::payment)
                .toList();
    }

    /** Never forgets a payment. */
    private static final class Elephant implements Memory {

        private final HeapMemory memory = new HeapMemory();

        @Override
        public Optional<Profile> profile(String customer) {
            return memory.profile(customer);
        }

        @Override
        public void save(String customer, Profile profile) {
            memory.save(customer, profile);
        }

        @Override
        public Optional<PastPayment> find(String customer, String id, Instant at) {
            return memory.find(customer, id, at);
        }

        @Override
        public List<PastPayment> between(String customer, Instant after, Instant until) {
            return memory.between(customer, after, until);
        }

        @Override
        public Optional<PastPayment> lastUntil(String customer, Instant until) {
            return memory.lastUntil(customer, until);
        }

        @Override
        public void remember(String customer, PastPayment payment) {
            memory.remember(customer, payment);
        }

        @Override
        public void forget(String customer, Instant before) {
            // It does not.
        }
    }
}
