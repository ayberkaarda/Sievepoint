package dev.sievepoint.server.replay;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.sievepoint.domain.Condition;
import dev.sievepoint.domain.Decider;
import dev.sievepoint.domain.HeapMemory;
import dev.sievepoint.domain.Limits;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Place;
import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.domain.Verdict;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.PaymentReader;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.ShadowResult;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Transaction;
import dev.sievepoint.schemas.Wire;
import dev.sievepoint.server.replay.PartitionReplay.Made;
import dev.sievepoint.server.replay.PartitionReplay.OutOfStep;
import dev.sievepoint.server.replay.PartitionReplay.Question;
import io.confluent.kafka.schemaregistry.client.MockSchemaRegistryClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.record.TimestampType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PartitionReplayTest {

    private static final Instant NOON = Instant.parse("2026-03-01T12:00:00Z");
    private static final Rule LIVE = new Rule("amount", 1, 45, new Condition.Amount(1_000_00));
    private static final Rule CANDIDATE = new Rule("amount", 2, 45, new Condition.Amount(1_500_00));

    private final MockSchemaRegistryClient registry = new MockSchemaRegistryClient();
    private final List<ConsumerRecord<byte[], byte[]>> transactions = new ArrayList<>();
    private final List<Decision> decisions = new ArrayList<>();
    /** How many decisions there were before the replay asked how far the engine is. */
    private int settled = 500;

    private final Map<Long, Ruleset> rules = Map.of(
            1L,
            Ruleset.initial(),
            2L,
            new Ruleset(
                    2,
                    new Limits(30, 60),
                    List.of(LIVE),
                    List.of(new Rule("travel", 1, 5, new Condition.Travel(900, 1)))));

    /** 500 payments as an engine gets them, with late, repeated and broken ones and a change of the rules. */
    @BeforeEach
    void play() throws Exception {
        Schemas.register(registry);
        Random random = new Random(7);
        Decider engine = new Decider(new HeapMemory());
        for (int number = 0; number < 500; number++) {
            Instant received = NOON.plusSeconds(60L * number);
            Payment payment = new Payment(
                    "TXN-" + number,
                    "CUS-" + random.nextInt(6),
                    "CRD-1",
                    1 + random.nextInt(2_000_00),
                    "EUR",
                    received.minusSeconds(random.nextInt(900)),
                    random.nextInt(9) == 0
                            ? new Place("Lisbon", "PT", 38.7223, -9.1393)
                            : new Place("Berlin", "DE", 52.52, 13.405),
                    "DEV-" + random.nextInt(5),
                    "MER-1");
            byte[] value =
                    Schemas.<Transaction>serializer(registry).serialize(Topics.TRANSACTIONS, Wire.toWire(payment));
            arrive(payment.customer(), value, received);
            Ruleset live = rules.get(number < 300 ? 1L : 2L);
            decisions.add(Wire.toWire(
                    ((Verdict.Decided) engine.decide(payment, live)).decision(), received, received.plusMillis(7)));
            if (number % 50 == 0) {
                arrive(payment.customer(), value, received);
                arrive(payment.customer(), new byte[] {1, 2}, received);
            }
        }
    }

    private void arrive(String key, byte[] value, Instant received) {
        transactions.add(new ConsumerRecord<>(
                "transactions",
                0,
                transactions.size(),
                received.toEpochMilli(),
                TimestampType.LOG_APPEND_TIME,
                key.length(),
                value.length,
                key.getBytes(UTF_8),
                value,
                new RecordHeaders(),
                Optional.empty()));
    }

    private ReplayReport replay(Question question, boolean complete) {
        PartitionReplay replay = new PartitionReplay(
                question, rules::get, Set.of("TXN-3", "TXN-4")::contains, new PaymentReader(registry, 1));
        List<Made> made = new ArrayList<>();
        for (Decision decision : decisions) {
            made.add(new Made(decision, made.size() < settled));
        }
        replay.run(transactions.iterator(), made.iterator(), complete, () -> {});
        return PartitionReplay.report(List.of(replay), complete, question.candidate() != null);
    }

    @Test
    void theSameRulesGiveTheSameDecisions() {
        ReplayReport report = replay(new Question(null, null, null), true);

        assertThat(report.payments()).isEqualTo(500);
        assertThat(report.identical()).isEqualTo(500);
        assertThat(report.replayDigest()).isEqualTo(report.digest());
        assertThat(report.comparison()).isNull();
    }

    @Test
    void oneOtherValueIsNoticed() {
        Decision decision = decisions.get(123);
        decisions.set(
                123,
                Decision.newBuilder(decision).setScore(decision.getScore() + 1).build());

        ReplayReport report = replay(new Question(null, null, null), true);

        assertThat(report.identical()).isEqualTo(499);
        assertThat(report.different()).containsExactly("TXN-123");
        assertThat(report.replayDigest()).isNotEqualTo(report.digest());
    }

    @Test
    void aCandidateIsComparedWithWhatWasLive() {
        ReplayReport report = replay(new Question(CANDIDATE, null, null), true);

        assertThat(report.identical()).isEqualTo(500);
        ReplayReport.Comparison comparison = report.comparison();
        long live = decisions.stream()
                .filter(decision -> decision.getTransaction().getAmountCents() > 1_000_00)
                .count();
        long candidate = decisions.stream()
                .filter(decision -> decision.getTransaction().getAmountCents() > 1_500_00)
                .count();
        assertThat(comparison.both().payments()).isEqualTo(candidate);
        assertThat(comparison.onlyLive().payments()).isEqualTo(live - candidate).isPositive();
        assertThat(comparison.onlyCandidate().payments()).isZero();
        assertThat(comparison.neither().payments()).isEqualTo(500 - live);
        assertThat(comparison.both().fraud()
                        + comparison.onlyLive().fraud()
                        + comparison.neither().fraud())
                .isEqualTo(2);
        assertThat(comparison.outcomes()).containsKey("REVIEW>APPROVE");
    }

    @Test
    void aCandidateThatWasLiveChangesNothing() {
        ReplayReport.Comparison comparison = replay(new Question(LIVE, NOON.plusSeconds(60 * 320), null), true)
                .comparison();
        assertThat(comparison.outcomes()).isEmpty();
        assertThat(comparison.onlyLive().payments()).isZero();
        assertThat(comparison.both().payments()).isPositive();
    }

    @Test
    void onlyTheAskedTimeIsCounted() {
        Instant from = NOON.plusSeconds(3_600);
        Instant until = NOON.plusSeconds(7_200);
        long expected = decisions.stream()
                .map(decision -> decision.getTransaction().getOccurredAt())
                .filter(at -> !at.isBefore(from) && at.isBefore(until))
                .count();
        ReplayReport report = replay(new Question(null, from, until), true);
        assertThat(report.payments()).isEqualTo(expected).isPositive();
        assertThat(report.identical()).isEqualTo(expected);
    }

    @Test
    void topicsThatDoNotFitAreRefused() {
        Decision last = decisions.removeLast();
        assertThatThrownBy(() -> replay(new Question(null, null, null), true))
                .isInstanceOf(OutOfStep.class)
                .hasMessageContaining("TXN-499");
        decisions.add(last);
        decisions.remove(100);
        assertThatThrownBy(() -> replay(new Question(null, null, null), true)).isInstanceOf(OutOfStep.class);
    }

    @Test
    void aSecondDecisionAtTheEndIsNotOverlooked() {
        decisions.add(decisions.getLast());
        for (int before : new int[] {500, 501}) {
            settled = before;
            assertThatThrownBy(() -> replay(new Question(null, null, null), true))
                    .isInstanceOf(OutOfStep.class)
                    .hasMessageContaining("one more decision about TXN-499");
        }
    }

    @Test
    void aDecisionAboutANewerPaymentIsForTheNextReplay() {
        Decision last = decisions.getLast();
        Transaction newer =
                Transaction.newBuilder(last.getTransaction()).setId("TXN-500").build();
        decisions.add(Decision.newBuilder(last).setTransaction(newer).build());
        assertThat(replay(new Question(null, null, null), true).identical()).isEqualTo(500);

        settled = 501;
        assertThatThrownBy(() -> replay(new Question(null, null, null), true)).isInstanceOf(OutOfStep.class);
    }

    @Test
    void aMissingBeginningIsSaidAndNotAnError() {
        decisions.subList(0, 100).clear();
        assertThat(replay(new Question(null, null, null), false).payments()).isEqualTo(400);

        // Now the payments begin later than the decisions, and the histories are shorter.
        transactions.subList(0, 200).clear();
        ReplayReport report = replay(new Question(null, null, null), false);
        assertThat(report.complete()).isFalse();
        assertThat(report.payments()).isBetween(300L, 310L);
        assertThat(report.identical()).isLessThan(report.payments());
    }

    @Test
    void whatACandidateSaidBelongsToTheDecision() {
        Decision decision = decisions.get(400);
        ShadowResult shadow = decision.getShadows().getFirst();
        decisions.set(
                400,
                Decision.newBuilder(decision)
                        .setShadows(List.of(ShadowResult.newBuilder(shadow)
                                .setScore(shadow.getScore() + 1)
                                .build()))
                        .build());

        for (Rule candidate : new Rule[] {null, CANDIDATE}) {
            ReplayReport report = replay(new Question(candidate, null, null), true);
            assertThat(report.different()).containsExactly("TXN-400");
            assertThat(report.replayDigest()).isNotEqualTo(report.digest());
        }
    }

    @Test
    void theAskedVersionAnswersAndNotTheOneThatWasInShadow() {
        Rule other = new Rule("travel", 2, 5, new Condition.Travel(50, 1));
        ReplayReport.Comparison strict =
                replay(new Question(other, null, null), true).comparison();
        Rule never = new Rule("travel", 3, 5, new Condition.Travel(2_000, 5_000));
        ReplayReport.Comparison lax =
                replay(new Question(never, null, null), true).comparison();
        assertThat(strict.onlyCandidate().payments()).isPositive();
        assertThat(lax.onlyCandidate().payments()).isZero();
    }
}
