package dev.sievepoint.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.sievepoint.domain.Decider;
import dev.sievepoint.domain.HeapMemory;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Place;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.domain.Verdict;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Transaction;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** The process for replays, with topics of its own because other tests invent decisions without a payment. */
@IntegrationTest
@ActiveProfiles("replay")
@TestPropertySource(
        properties = {
            "sievepoint.replay.transactions=replayed-transactions",
            "sievepoint.replay.decisions=replayed-decisions",
            "sievepoint.replay.engine=replayed-engine",
            "sievepoint.replay.ask=50ms"
        })
class ReplayTest {

    private static final Instant NOON = Instant.parse("2026-03-01T12:00:00Z");

    @Autowired
    Api api;

    @Autowired
    KafkaTemplate<String, byte[]> kafka;

    @Autowired
    SchemaRegistryClient registry;

    @Autowired
    JdbcClient database;

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @BeforeAll
    static void topics() throws Exception {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", Infrastructure.kafka()))) {
            admin.createTopics(List.of(
                            new NewTopic("replayed-transactions", 2, (short) 1)
                                    .configs(Map.of("message.timestamp.type", "LogAppendTime")),
                            new NewTopic("replayed-decisions", 2, (short) 1)))
                    .all()
                    .get();
        }
    }

    private static void commit(Map<TopicPartition, OffsetAndMetadata> done) {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", Infrastructure.kafka()))) {
            admin.alterConsumerGroupOffsets("replayed-engine", done).all().get();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode finished(Map<String, ?> request) {
        String id = api.admin().post("/v1/replays", request).expect(202).text("id");
        String path = "/v1/replays/" + id;
        await().until(() ->
                List.of("DONE", "FAILED").contains(api.admin().get(path).text("state")));
        return api.admin().get(path).body();
    }

    @Test
    void decidesAgainFromTheTopics() {
        Decider engine = new Decider(new HeapMemory());
        Map<TopicPartition, OffsetAndMetadata> done = new HashMap<>();
        for (int number = 0; number < 300; number++) {
            Payment payment = new Payment(
                    "TXN-" + number,
                    "CUS-" + number % 20,
                    "CRD-1",
                    number * 10_00 + 1,
                    "EUR",
                    NOON.plusSeconds(100L * number),
                    new Place("Berlin", "DE", 52.52, 13.405),
                    "DEV-" + number % 40,
                    "MER-1");
            byte[] sent =
                    Schemas.<Transaction>serializer(registry).serialize(Topics.TRANSACTIONS, Wire.toWire(payment));
            var stored = kafka.send("replayed-transactions", payment.customer(), sent)
                    .join()
                    .getRecordMetadata();
            done.put(
                    new TopicPartition("replayed-transactions", stored.partition()),
                    new OffsetAndMetadata(stored.offset() + 1));
            Verdict.Decided verdict = (Verdict.Decided) engine.decide(payment, Ruleset.initial());
            Decision decision =
                    Wire.toWire(verdict.decision(), Instant.ofEpochMilli(stored.timestamp()), Instant.now());
            byte[] made = Schemas.<Decision>serializer(registry).serialize(Topics.DECISIONS, decision);
            kafka.send("replayed-decisions", payment.customer(), made).join();
        }

        // The engine has not come to these yet.
        kafka.send("replayed-transactions", "CUS-0", new byte[] {1}).join();
        commit(done);

        JsonNode report = finished(Map.of()).path("report");
        assertThat(report.path("payments").asInt()).isEqualTo(300);
        assertThat(report.path("identical").asInt()).isEqualTo(300);
        assertThat(report.path("complete").asBoolean()).isTrue();
        assertThat(report.path("replayDigest").asString())
                .hasSize(64)
                .isEqualTo(report.path("digest").asString());

        JsonNode compared = finished(Map.of("ruleId", "amount", "version", 1));
        assertThat(compared.at("/report/comparison/both/payments").asInt()).isEqualTo(200);
        assertThat(compared.at("/report/comparison/onlyLive/payments").asInt()).isZero();
        assertThat(listeners.getListenerContainers()).noneMatch(container -> container.isRunning());
    }

    @Test
    void whatNobodyWorksOnAnyMoreIsTakenOver() {
        long id = database.sql("""
                        insert into replay (created_by, state, attempt, started_at, seen_at)
                        values ('somebody', 'RUNNING', 3, now(), now() - interval '2 minutes') returning id
                        """).query(Long.class).single();
        await().until(() -> api.admin().get("/v1/replays/" + id).text("state").equals("FAILED"));
        assertThat(api.admin().get("/v1/replays/" + id).text("error")).contains("died");
    }

    @Test
    void questionsWithoutSenseAreRefused() {
        assertThat(api.admin().post("/v1/replays", Map.of("ruleId", "amount")).problem(400))
                .isEqualTo("invalid_replay");
        assertThat(api.admin()
                        .post("/v1/replays", Map.of("from", NOON.plusSeconds(1), "until", NOON))
                        .problem(400))
                .isEqualTo("invalid_replay");
        assertThat(api.admin()
                        .post("/v1/replays", Map.of("from", NOON, "until", NOON.plusNanos(1)))
                        .problem(400))
                .isEqualTo("invalid_replay");
        assertThat(api.admin()
                        .post("/v1/replays", Map.of("from", "+300000-01-01T00:00:00Z"))
                        .problem(400))
                .isEqualTo("invalid_replay");
        assertThat(api.with("READER").post("/v1/replays", Map.of()).problem(403))
                .isEqualTo("forbidden");
        assertThat(api.admin().get("/v1/replays/999999").problem(404)).isEqualTo("not_found");
    }
}
