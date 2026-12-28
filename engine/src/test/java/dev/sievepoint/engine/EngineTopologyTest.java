package dev.sievepoint.engine;

import static dev.sievepoint.engine.Transactions.NOON;
import static dev.sievepoint.engine.Transactions.payment;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import dev.sievepoint.domain.Condition;
import dev.sievepoint.domain.Decider;
import dev.sievepoint.domain.HeapMemory;
import dev.sievepoint.domain.Limits;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Place;
import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.domain.Verdict;
import dev.sievepoint.schemas.Alert;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.DeviceSighting;
import dev.sievepoint.schemas.Lateness;
import dev.sievepoint.schemas.LiveRule;
import dev.sievepoint.schemas.LiveRules;
import dev.sievepoint.schemas.Outcome;
import dev.sievepoint.schemas.RuleStatus;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Transaction;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.avro.AvroSchema;
import io.confluent.kafka.schemaregistry.client.MockSchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.propagation.Propagator;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import org.apache.avro.Schema;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TestOutputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.apache.kafka.streams.test.TestRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EngineTopologyTest {

    private static final Instant DECIDED = NOON.plusSeconds(5);
    private static final List<LiveRule> SHARED =
            Wire.toWire(List.of(new Rule("shared-device", 1, 25, new Condition.SharedDevice(4, Duration.ofHours(24)))));

    private final MockSchemaRegistryClient registry = new MockSchemaRegistryClient();
    private TopologyTestDriver driver;
    private TestInputTopic<String, byte[]> transactions;
    private TestInputTopic<String, byte[]> rulesets;
    private TestOutputTopic<String, Decision> decisions;
    private TestOutputTopic<byte[], byte[]> deadLetters;

    @BeforeEach
    void start() throws Exception {
        start(registry);
    }

    private void start(SchemaRegistryClient client) throws Exception {
        Schemas.register(registry);
        Properties settings = new Properties();
        settings.put(StreamsConfig.APPLICATION_ID_CONFIG, "test");
        settings.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "nowhere:9092");
        driver = new TopologyTestDriver(
                EngineTopology.create(
                        client,
                        Clock.fixed(DECIDED, ZoneOffset.UTC),
                        1,
                        new Telemetry(new SimpleMeterRegistry(), Propagator.NOOP)),
                settings);
        transactions = driver.createInputTopic(Topics.TRANSACTIONS, new StringSerializer(), new ByteArraySerializer());
        rulesets = driver.createInputTopic(Topics.RULESETS, new StringSerializer(), new ByteArraySerializer());
        publish(Ruleset.initial());
        decisions = driver.createOutputTopic(
                Topics.DECISIONS, new StringDeserializer(), Schemas.<Decision>deserializer(registry));
        deadLetters =
                driver.createOutputTopic(Topics.DEAD_LETTERS, new ByteArrayDeserializer(), new ByteArrayDeserializer());
    }

    @AfterEach
    void stop() {
        driver.close();
    }

    private void publish(Ruleset ruleset) {
        publish(Wire.toWire(ruleset));
    }

    private void publish(LiveRules rules) {
        rulesets.pipeInput(
                Long.toString(rules.getRevision()),
                Schemas.<LiveRules>serializer(registry).serialize(Topics.RULESETS, rules));
    }

    /** What the next payment of a new customer gets. */
    private Decision next(int number) {
        transactions.pipeInput("CUS-" + number, bytes(payment("TXN-" + number, "CUS-" + number, 50_00)), NOON);
        return decisions.readValue();
    }

    private byte[] bytes(Payment payment) {
        return Schemas.<Transaction>serializer(registry).serialize(Topics.TRANSACTIONS, Wire.toWire(payment));
    }

    private void expectDeadLetter(byte[] value, String reason) {
        TestRecord<byte[], byte[]> letter = deadLetters.readRecord();
        assertThat(letter.value()).isEqualTo(value);
        assertThat(new String(letter.headers().lastHeader(DeadLetters.REASON).value(), UTF_8))
                .isEqualTo(reason);
        assertThat(new String(letter.headers().lastHeader(DeadLetters.ORIGIN).value(), UTF_8))
                .isEqualTo("transactions-0@0");
        assertThat(decisions.isEmpty()).isTrue();
    }

    @Test
    void decidesAndSaysWhy() {
        transactions.pipeInput("CUS-1", bytes(payment("TXN-1", "CUS-1", 1_000_01)), NOON.plusSeconds(2));

        Decision decision = decisions.readValue();
        assertThat(decision.getTransaction().getId()).isEqualTo("TXN-1");
        assertThat(decision.getOutcome()).isEqualTo(Outcome.APPROVE);
        assertThat(decision.getScore()).isEqualTo(15);
        assertThat(decision.getReceivedAt()).isEqualTo(NOON.plusSeconds(2));
        assertThat(decision.getDecidedAt()).isEqualTo(DECIDED);
        assertThat(decision.getLateness()).isEqualTo(Lateness.ON_TIME);
        assertThat(decision.getResults()).hasSize(6).first().satisfies(result -> {
            assertThat(result.getRuleId()).isEqualTo("amount");
            assertThat(result.getStatus()).isEqualTo(RuleStatus.MATCHED);
            assertThat(result.getFacts()).containsEntry("amountCents", "100001");
        });
        assertThat(deadLetters.isEmpty()).isTrue();
    }

    @Test
    void brokenBytesAreKeptAsTheyAre() {
        byte[] broken = "not a payment".getBytes(UTF_8);
        transactions.pipeInput("CUS-1", broken, NOON);
        expectDeadLetter(broken, "MALFORMED");
    }

    @Test
    void valuesThatCannotBeTrueAreInvalid() {
        Transaction negative = Wire.toWire(payment("TXN-1", "CUS-1", 1));
        Transaction sent = Transaction.newBuilder(negative).setAmountCents(-1).build();
        byte[] value = Schemas.<Transaction>serializer(registry).serialize(Topics.TRANSACTIONS, sent);
        transactions.pipeInput("CUS-1", value, NOON);
        expectDeadLetter(value, "INVALID");
    }

    @Test
    void aPaymentFromTheFutureIsInvalid() {
        byte[] value = bytes(payment("TXN-1", "CUS-1", 1));
        transactions.pipeInput("CUS-1", value, NOON.minusSeconds(61));
        expectDeadLetter(value, "INVALID");
    }

    @Test
    void theKeyHasToBeTheCustomer() {
        byte[] value = bytes(payment("TXN-1", "CUS-1", 1));
        transactions.pipeInput("CUS-2", value, NOON);
        expectDeadLetter(value, "WRONG_KEY");
    }

    @Test
    void aBrokenRecordDoesNotStopTheNextOne() {
        transactions.pipeInput("CUS-1", new byte[0], NOON);
        transactions.pipeInput("CUS-1", bytes(payment("TXN-1", "CUS-1", 1)), NOON);
        assertThat(decisions.readValue().getTransaction().getId()).isEqualTo("TXN-1");
    }

    @Test
    void aRepeatedPaymentHasOneDecision() {
        byte[] value = bytes(payment("TXN-1", "CUS-1", 1));
        transactions.pipeInput("CUS-1", value, NOON);
        transactions.pipeInput("CUS-1", value, NOON.plusSeconds(9));

        assertThat(decisions.readValuesToList()).hasSize(1);
        assertThat(deadLetters.isEmpty()).isTrue();
    }

    @Test
    void theSameIdWithAnotherAmountIsPutAside() {
        transactions.pipeInput("CUS-1", bytes(payment("TXN-1", "CUS-1", 1)), NOON);
        byte[] other = bytes(payment("TXN-1", "CUS-1", 2));
        transactions.pipeInput("CUS-1", other, NOON);

        assertThat(decisions.readValuesToList()).hasSize(1);
        TestRecord<byte[], byte[]> letter = deadLetters.readRecord();
        assertThat(letter.value()).isEqualTo(other);
        assertThat(new String(letter.key(), UTF_8)).isEqualTo("CUS-1");
        assertThat(new String(letter.headers().lastHeader(DeadLetters.REASON).value(), UTF_8))
                .isEqualTo("CONFLICT");
    }

    /** The state on the disk has to answer like the simple one on the heap, whatever comes. */
    @Test
    void theStoreAnswersLikeTheHeap() {
        Random random = new Random(20261228);
        Decider expected = new Decider(new HeapMemory());
        List<Decision> decided = new ArrayList<>();
        Instant received = NOON;
        for (int number = 0; number < 3_000; number++) {
            received = received.plusSeconds(random.nextInt(100));
            // Some are late, some too late, and some have the time of another one.
            Instant at = received.minusSeconds(random.nextInt(20) == 0 ? random.nextInt(900) : random.nextInt(3));
            Payment payment = new Payment(
                    "TXN-" + number,
                    "CUS-" + random.nextInt(12),
                    "CRD-1",
                    1 + random.nextInt(200_000),
                    "EUR",
                    at,
                    random.nextInt(10) == 0
                            ? new Place("Lisbon", "PT", 38.7223, -9.1393)
                            : new Place("Berlin", "DE", 52.52, 13.405),
                    "DEV-" + random.nextInt(60),
                    "MER-1");
            transactions.pipeInput(payment.customer(), bytes(payment), received);
            Verdict.Decided verdict = (Verdict.Decided) expected.decide(payment, Ruleset.initial());
            decided.add(Wire.toWire(verdict.decision(), received, DECIDED));
        }

        assertThat(decisions.readValuesToList()).isEqualTo(decided);
        assertThat(decided).extracting(Decision::getLateness).contains(Lateness.LATE, Lateness.TOO_LATE);
        assertThat(decided).extracting(Decision::getOutcome).contains(Outcome.values());
    }

    @Test
    void newRulesCountFromTheNextPayment() {
        assertThat(next(1).getRevision()).isEqualTo(1);

        publish(new Ruleset(2, new Limits(10, 20), List.of(new Rule("amount", 2, 20, new Condition.Amount(1)))));

        Decision decision = next(2);
        assertThat(decision.getRevision()).isEqualTo(2);
        assertThat(decision.getOutcome()).isEqualTo(Outcome.DECLINE);
        assertThat(decision.getResults())
                .singleElement()
                .satisfies(result -> assertThat(result.getVersion()).isEqualTo(2));
    }

    @Test
    void anOldRevisionThatComesLateIsIgnored() {
        publish(new Ruleset(3, Limits.DEFAULT, List.of()));
        assertThat(next(1).getRevision()).isEqualTo(3);
        publish(new Ruleset(2, Limits.DEFAULT, List.of()));
        assertThat(next(2).getRevision()).isEqualTo(3);
    }

    @Test
    void rulesThatThisVersionDoesNotKnowDoNotStopIt() {
        next(1);
        publish(new LiveRules(2L, 40, 70, List.of(new LiveRule("moon", 1, 10, "FULL_MOON", Map.of())), List.of()));
        assertThat(next(2).getRevision()).isEqualTo(1);
        publish(new Ruleset(3, Limits.DEFAULT, List.of()));
        assertThat(next(3).getRevision()).isEqualTo(3);
    }

    @Test
    void aShadowIsWrittenNextToTheDecision() {
        publish(new Ruleset(
                2, Limits.DEFAULT, List.of(), List.of(new Rule("amount", 9, 70, new Condition.Amount(49_99)))));

        Decision decision = next(1);

        assertThat(decision.getOutcome()).isEqualTo(Outcome.APPROVE);
        assertThat(decision.getShadows()).singleElement().satisfies(shadow -> {
            assertThat(shadow.getResult().getVersion()).isEqualTo(9);
            assertThat(shadow.getScore()).isEqualTo(70);
            assertThat(shadow.getOutcome()).isEqualTo(Outcome.DECLINE);
        });
    }

    @Test
    void aDeviceWithManyCustomersRaisesAnAlertAfterTheDecision() {
        TestOutputTopic<String, Alert> alerts = driver.createOutputTopic(
                Topics.ALERTS, new StringDeserializer(), Schemas.<Alert>deserializer(registry));
        for (int number = 1; number <= 5; number++) {
            Decision decision = next(number);
            assertThat(decision.getResults())
                    .filteredOn(result -> result.getRuleId().equals("shared-device"))
                    .singleElement()
                    .satisfies(result -> assertThat(result.getFacts()).containsEntry("whyNot", "ASKED_LATER"));
        }

        assertThat(alerts.readKeyValuesToList())
                .extracting(
                        alert -> alert.key,
                        alert -> alert.value.getTransactionId(),
                        alert -> alert.value.getResult().getFacts().get("customers"))
                .containsExactly(tuple("CUS-4", "TXN-4", "4"), tuple("CUS-5", "TXN-5", "5"));
    }

    /** Whatever a processor remembered is gone. */
    private void restart() throws Exception {
        driver.close();
        start();
    }

    @Test
    void anInstanceThatStartsNowComesToTheSameRules() throws Exception {
        // This is what the topic holds after three changes, one of which arrived too late and one of which is unknown.
        LiveRules unknown =
                new LiveRules(9L, 40, 70, List.of(new LiveRule("moon", 1, 10, "FULL_MOON", Map.of())), List.of());
        restart();
        publish(new Ruleset(4, Limits.DEFAULT, List.of()));
        publish(new Ruleset(3, Limits.DEFAULT, List.of()));
        publish(unknown);
        assertThat(next(1).getRevision()).isEqualTo(4);
    }

    @Test
    void aSilentRegistryOnlyDelaysNewRules() throws Exception {
        driver.close();
        boolean[] silent = new boolean[1];
        int[] asked = new int[1];
        int[] unreachable = new int[] {-1};
        MockSchemaRegistryClient honest = registry;
        SchemaRegistryClient sometimes = (SchemaRegistryClient) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {SchemaRegistryClient.class}, (_, method, arguments) -> {
                    if (silent[0] && arguments != null && List.of(arguments).contains(unreachable[0])) {
                        asked[0]++;
                        throw new IOException("connection refused");
                    }
                    try {
                        return method.invoke(honest, arguments);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        start(sometimes);
        assertThat(next(1).getRevision()).isEqualTo(1);

        Schema newer = new Schema.Parser()
                .parse(LiveRules.getClassSchema().toString().replaceFirst("\"doc\":\"[^\"]*\"", "\"doc\":\"newer\""));
        LiveRules rules = Wire.toWire(new Ruleset(2, Limits.DEFAULT, List.of()));
        byte[] value = Schemas.<LiveRules>serializer(registry).serialize(Topics.RULESETS, rules);
        unreachable[0] = honest.register(Topics.RULESETS + "-value", new AvroSchema(newer));
        ByteBuffer.wrap(value).putInt(1, unreachable[0]);
        silent[0] = true;
        rulesets.pipeInput("2", value);
        assertThat(asked[0]).isPositive();
        assertThat(next(2).getRevision()).isEqualTo(1);

        // The server only repeats the newest one. If that is not for this engine, the one before counts at last.
        silent[0] = false;
        publish(new LiveRules(3L, 40, 70, List.of(new LiveRule("moon", 1, 10, "FULL_MOON", Map.of())), List.of()));
        assertThat(next(3).getRevision()).isEqualTo(2);
    }

    @Test
    void theDeviceIsAskedWithTheRulesOfTheDecision() {
        TestOutputTopic<String, Alert> alerts = driver.createOutputTopic(
                Topics.ALERTS, new StringDeserializer(), Schemas.<Alert>deserializer(registry));
        for (int number = 1; number <= 3; number++) {
            next(number);
        }
        publish(new Ruleset(2, Limits.DEFAULT, List.of()));
        // An engine decided about this one when the rule was still live. The next one was decided without it, and the
        // last one by an engine that knows more than this one.
        TestInputTopic<String, DeviceSighting> sightings = driver.createInputTopic(
                Topics.SIGHTINGS, new StringSerializer(), Schemas.<DeviceSighting>serializer(registry));
        sightings.pipeInput("DEV-1", new DeviceSighting("DEV-1", NOON, "TXN-X", "CUS-X", 1L, SHARED));
        sightings.pipeInput("DEV-1", new DeviceSighting("DEV-1", NOON, "TXN-Y", "CUS-Y", 2L, List.of()));
        List<LiveRule> unknown = List.of(new LiveRule("moon", 1, 10, "FULL_MOON", Map.of()));
        sightings.pipeInput("DEV-1", new DeviceSighting("DEV-1", NOON, "TXN-Z", "CUS-Z", 7L, unknown));
        assertThat(alerts.readValuesToList())
                .singleElement()
                .satisfies(alert -> assertThat(alert.getTransactionId()).isEqualTo("TXN-X"));
    }

    @Test
    void customersWithTheSameIdAreDifferentOnTheirDevice() {
        TestOutputTopic<String, Alert> alerts = driver.createOutputTopic(
                Topics.ALERTS, new StringDeserializer(), Schemas.<Alert>deserializer(registry));
        for (int number = 1; number <= 4; number++) {
            transactions.pipeInput("CUS-" + number, bytes(payment("TXN-1", "CUS-" + number, 50_00)), NOON);
        }
        assertThat(alerts.readValuesToList())
                .singleElement()
                .satisfies(alert -> assertThat(alert.getCustomerId()).isEqualTo("CUS-4"));
    }

    @Test
    void devicesThatNobodyUsesAnyMoreAreForgotten() {
        TestInputTopic<String, DeviceSighting> sightings = driver.createInputTopic(
                Topics.SIGHTINGS, new StringSerializer(), Schemas.<DeviceSighting>serializer(registry));
        // More than one part of the sweep.
        for (int minute = 0; minute < 30 * 60; minute++) {
            Instant at = NOON.plus(Duration.ofMinutes(minute));
            sightings.pipeInput(
                    "DEV-" + minute,
                    new DeviceSighting("DEV-" + minute, at, "TXN-" + minute, "CUS-1", 1L, List.of()),
                    Instant.now());
        }
        // They came just now. Another partition can be behind and still bring what belongs to them.
        driver.advanceWallClockTime(WatchDevices.SWEEP);
        assertThat(devices()).isEqualTo(30 * 60);
        driver.advanceWallClockTime(Duration.ofDays(2));
        assertThat(devices()).isEqualTo(24 * 60 + 6);
    }

    private int devices() {
        int count = 0;
        try (var left = driver.getKeyValueStore("devices").all()) {
            for (; left.hasNext(); left.next()) {
                count++;
            }
        }
        return count;
    }
}
