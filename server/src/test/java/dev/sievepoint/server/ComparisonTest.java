package dev.sievepoint.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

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
import dev.sievepoint.schemas.FraudLabel;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class ComparisonTest {

    private static final Instant NOON = Instant.parse("2026-03-01T12:00:00Z");

    @Autowired
    Api api;

    @Autowired
    KafkaTemplate<String, byte[]> kafka;

    @Autowired
    SchemaRegistryClient registry;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String rule = "rule-" + run;

    private void post(String path, Map<String, ?> body) {
        assertThat(api.admin().post(path, body).status()).isBetween(200, 201);
    }

    private long revision() {
        return api.admin().get("/v1/ruleset").body().path("revision").asLong();
    }

    private static Map<String, Object> version(long overCents) {
        return Map.of("points", 45, "note", "", "parameters", Map.of("overCents", Long.toString(overCents)));
    }

    /** One payment of a new customer, decided as the engine would. */
    private void pay(Ruleset ruleset, String name, long cents, boolean fraud) {
        String id = "%s-%s".formatted(run, name);
        Payment payment = new Payment(
                id, id, "CRD-1", cents, "EUR", NOON, new Place("Berlin", "DE", 52.52, 13.405), "DEV-1", "MER-1");
        Verdict.Decided verdict = (Verdict.Decided) new Decider(new HeapMemory()).decide(payment, ruleset);
        Decision decision = Wire.toWire(verdict.decision(), NOON, NOON);
        if (fraud) {
            kafka.send(
                            Topics.LABELS,
                            id,
                            Schemas.<FraudLabel>serializer(registry)
                                    .serialize(Topics.LABELS, new FraudLabel(id, "ACCOUNT_TAKEOVER")))
                    .join();
        }
        byte[] value = Schemas.<Decision>serializer(registry).serialize(Topics.DECISIONS, decision);
        kafka.send(Topics.DECISIONS, 0, id, value).join();
        // At least once is also twice.
        kafka.send(Topics.DECISIONS, 0, id, value).join();
    }

    @Test
    void saysWhatWouldHaveBeenDifferent() {
        post(
                "/v1/rules",
                Map.of(
                        "id",
                        rule,
                        "kind",
                        "AMOUNT",
                        "description",
                        "",
                        "points",
                        45,
                        "note",
                        "",
                        "parameters",
                        Map.of("overCents", "100")));
        post("/v1/rules/" + rule + "/versions", version(200));
        assertThat(api.admin()
                        .get("/v1/rules/" + rule + "/versions/2/comparison")
                        .problem(404))
                .isEqualTo("not_found");
        post("/v1/rules/" + rule + "/versions/1/activate", Map.of("revision", revision()));
        post("/v1/rules/" + rule + "/versions/2/shadow", Map.of("revision", revision()));

        Ruleset ruleset = new Ruleset(
                revision(),
                Limits.DEFAULT,
                List.of(new Rule(rule, 1, 45, new Condition.Amount(100))),
                List.of(new Rule(rule, 2, 45, new Condition.Amount(200))));
        pay(ruleset, "nothing", 50, false);
        pay(ruleset, "missed", 60, true);
        pay(ruleset, "one", 150, false);
        pay(ruleset, "two", 160, true);
        pay(ruleset, "both", 250, true);
        String path = "/v1/rules/" + rule + "/versions/2/comparison";
        await().until(() -> {
            JsonNode body = api.admin().get(path).expect(200).body();
            return body.path("payments").asInt() == 5
                    && body.at("/neither/fraud").asInt() == 1
                    && body.at("/both/fraud").asInt() == 1;
        });

        JsonNode comparison = api.admin().get(path).expect(200).body();
        assertThat(comparison.path("live").asInt()).isEqualTo(1);
        assertThat(comparison.path("both").toString()).isEqualTo("{\"payments\":1,\"fraud\":1}");
        assertThat(comparison.path("onlyLive").toString()).isEqualTo("{\"payments\":2,\"fraud\":1}");
        assertThat(comparison.path("onlyCandidate").toString()).isEqualTo("{\"payments\":0,\"fraud\":0}");
        assertThat(comparison.path("neither").toString()).isEqualTo("{\"payments\":2,\"fraud\":1}");
        assertThat(comparison.path("transitions").toString())
                .isEqualTo("[{\"from\":\"REVIEW\",\"to\":\"APPROVE\",\"onlyLive\":2,\"onlyCandidate\":0,\"both\":0}]");
        assertThat(comparison.path("examples").values())
                .hasSize(2)
                .allSatisfy(example -> assertThat(example.path("score").asInt()).isZero())
                .anySatisfy(example -> {
                    assertThat(example.path("fraud").asString("")).isEqualTo("ACCOUNT_TAKEOVER");
                    assertThat(example.at("/facts/amountCents").asString()).isEqualTo("160");
                });

        // A link from an old payment names the version that was live then.
        post("/v1/rules/" + rule + "/versions", version(300));
        post("/v1/rules/" + rule + "/versions/3/activate", Map.of("revision", revision()));
        assertThat(api.admin().get(path).expect(200).body().path("live").asInt())
                .isEqualTo(3);
        assertThat(api.admin()
                        .get(path + "?live=1")
                        .expect(200)
                        .body()
                        .path("payments")
                        .asInt())
                .isEqualTo(5);
        assertThat(api.admin().get(path + "?live=0").problem(404)).isEqualTo("not_found");

        post("/v1/rules/" + rule + "/retire", Map.of("revision", revision()));
    }
}
