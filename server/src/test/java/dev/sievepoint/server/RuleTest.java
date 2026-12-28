package dev.sievepoint.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.LiveRules;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class RuleTest {

    @Autowired
    Api api;

    @Autowired
    JdbcClient service;

    @Autowired
    SchemaRegistryClient registry;

    /** A rule of its own for each test, because the live set is one for all. */
    private final String rule = "rule-" + UUID.randomUUID().toString().substring(0, 8);

    private long revision() {
        return api.admin()
                .get("/v1/ruleset")
                .expect(200)
                .body()
                .path("revision")
                .asLong();
    }

    private Api.Response create(long overCents) {
        return api.admin()
                .post(
                        "/v1/rules",
                        Map.of(
                                "id",
                                rule,
                                "kind",
                                "AMOUNT",
                                "description",
                                "Large payments",
                                "points",
                                20,
                                "parameters",
                                Map.of("overCents", Long.toString(overCents)),
                                "note",
                                "first try"));
    }

    private Api.Response addVersion(long overCents) {
        return api.admin()
                .post(
                        "/v1/rules/" + rule + "/versions",
                        Map.of(
                                "points",
                                25,
                                "parameters",
                                Map.of("overCents", Long.toString(overCents)),
                                "note",
                                "lower"));
    }

    private Api.Response activate(int version, long seen) {
        return api.admin().post("/v1/rules/%s/versions/%d/activate".formatted(rule, version), Map.of("revision", seen));
    }

    private Api.Response change(String what) {
        return api.admin().post("/v1/rules/" + rule + "/" + what, Map.of("revision", revision()));
    }

    private static List<String> statuses(Api.Response response) {
        return response.expect(200).body().path("versions").values().stream()
                .map(version -> version.path("status").asString())
                .toList();
    }

    @Test
    void anEmptyInstallationHasTheRulesOfTheEngine() {
        JsonNode first = api.admin()
                .get("/v1/rules/impossible-travel")
                .expect(200)
                .body()
                .at("/versions/0");
        assertThat(first.at("/parameters/overKmh").asString()).isEqualTo("900");
        assertThat(first.path("status").asString()).isEqualTo("LIVE");
    }

    @Test
    void aVersionGoesLiveAndBackAndOut() {
        create(500_00).expect(201);
        assertThat(statuses(api.admin().get("/v1/rules/" + rule))).containsExactly("DRAFT");
        assertThat(statuses(activate(1, revision()))).containsExactly("LIVE");
        JsonNode added = addVersion(400_00).expect(201).body();
        assertThat(added.path("version").asInt()).isEqualTo(2);
        assertThat(added.at("/rule/revision").asLong()).isEqualTo(revision());
        assertThat(statuses(activate(2, revision()))).containsExactly("LIVE", "RETIRED");
        assertThat(activate(2, revision()).problem(409)).isEqualTo("already_live");

        Api.Response back = change("roll-back");
        assertThat(statuses(back)).containsExactly("ROLLED_BACK", "LIVE");
        assertThat(back.body().path("liveVersion").asInt()).isEqualTo(1);
        assertThat(change("roll-back").problem(409)).isEqualTo("nothing_before");

        assertThat(statuses(change("retire"))).containsExactly("ROLLED_BACK", "RETIRED");
        assertThat(change("retire").problem(409)).isEqualTo("not_live");

        List<String> actions =
                api.admin().get("/v1/ruleset/revisions").expect(200).body().path("items").values().stream()
                        .filter(change -> change.path("ruleId").asString("").equals(rule))
                        .map(change -> change.path("action").asString() + " by "
                                + change.path("createdBy").asString())
                        .toList();
        assertThat(actions)
                .containsExactly(
                        "RETIRE by first key",
                        "ROLL_BACK by first key",
                        "ACTIVATE by first key",
                        "ACTIVATE by first key");
    }

    @Test
    void whoeverHasNotSeenTheLastChangeChangesNothing() {
        create(500_00).expect(201);
        long seen = revision();
        List<Integer> answers = IntStream.range(0, 8)
                .mapToObj(_ ->
                        CompletableFuture.supplyAsync(() -> activate(1, seen).status()))
                .toList()
                .stream()
                .map(CompletableFuture::join)
                .sorted()
                .toList();

        assertThat(answers).containsExactly(200, 409, 409, 409, 409, 409, 409, 409);
        assertThat(revision()).isEqualTo(seen + 1);
        assertThat(activate(1, seen).problem(409)).isEqualTo("rules_changed");
    }

    @Test
    void numbersOutOfRangeAreRefusedWithAReason() {
        assertThat(create(0).problem(400)).isEqualTo("invalid_rule");
        assertThat(create(0).text("detail")).isEqualTo("overCents must be between 1 and 100000000");
        create(1).expect(201);
        assertThat(create(1).problem(409)).isEqualTo("rule_exists");
        Map<String, Object> version = Map.of("points", 1, "note", "", "parameters", Map.of("overCents", "1", "x", "2"));
        assertThat(api.admin().post("/v1/rules/" + rule + "/versions", version).problem(400))
                .isEqualTo("invalid_rule");
        assertThat(api.admin()
                        .send(
                                HttpMethod.PUT,
                                "/v1/ruleset/limits",
                                Map.of("revision", revision(), "review", 70, "decline", 70))
                        .problem(400))
                .isEqualTo("invalid_rule");
        assertThat(api.admin().get("/v1/rules/no-such-rule").problem(404)).isEqualTo("not_found");
    }

    @Test
    void theEnginesGetEveryRevisionInOrder() {
        create(500_00).expect(201);
        activate(1, revision()).expect(200);
        long wanted = revision();
        await().until(() ->
                !api.admin().get("/v1/ruleset").body().path("publishedAt").isNull());

        Map<Long, Ruleset> published = new TreeMap<>();
        TopicPartition topic = new TopicPartition(Topics.RULESETS, 0);
        try (KafkaConsumer<String, LiveRules> consumer = new KafkaConsumer<>(
                Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.kafka()),
                new StringDeserializer(),
                Schemas.deserializer(registry))) {
            consumer.assign(List.of(topic));
            consumer.seekToBeginning(List.of(topic));
            long newest = 0;
            long end = consumer.endOffsets(List.of(topic)).get(topic);
            while (consumer.position(topic) < end) {
                for (var message : consumer.poll(Duration.ofMillis(200))) {
                    assertThat(message.key())
                            .isEqualTo(Long.toString(message.value().getRevision()));
                    assertThat(message.value().getRevision()).isGreaterThanOrEqualTo(newest);
                    newest = message.value().getRevision();
                    published.put(newest, Wire.fromWire(message.value()));
                }
            }
        }

        assertThat(published.keySet()).startsWith(1L).hasSize((int)
                (long) published.keySet().stream().reduce((_, last) -> last).orElseThrow());
        assertThat(published.get(1L)).isEqualTo(Ruleset.initial());
        assertThat(published.get(wanted).rules()).anyMatch(live -> live.id().equals(rule));
    }

    @Test
    void notEvenTheServiceCanChangeAVersionOrItsHistory() {
        for (String forbidden : List.of(
                "update rule_version set points = 1",
                "delete from rule_version",
                "update revision set created_by = 'nobody'",
                "delete from revision_rule",
                "update decision set outcome = 'APPROVE'")) {
            assertThatThrownBy(() -> service.sql(forbidden).update()).hasStackTraceContaining("permission denied");
        }
        // Engines used this revision without the rule, and a replay would use it with it.
        assertThatThrownBy(() -> service.sql("""
                        insert into revision_rule (revision, rule_id, version, mode)
                        select 1, rule_id, version, 'SHADOW' from rule_version where rule_id = 'amount' and version = 1
                        """).update()).hasStackTraceContaining("revision 1 is complete");
    }

    @Test
    void aVersionIsInShadowUntilItIsLive() {
        create(500_00).expect(201);
        addVersion(400_00).expect(201);
        activate(1, revision()).expect(200);

        Api.Response shadow = change("versions/2/shadow");
        assertThat(statuses(shadow)).containsExactly("SHADOW", "LIVE");
        assertThat(shadow.body().path("shadowVersion").asInt()).isEqualTo(2);
        assertThat(change("versions/2/shadow").problem(409)).isEqualTo("already_in_shadow");
        assertThat(change("versions/1/shadow").problem(409)).isEqualTo("already_live");
        assertThat(statuses(change("end-shadow"))).containsExactly("DRAFT", "LIVE");
        assertThat(change("end-shadow").problem(409)).isEqualTo("not_in_shadow");

        change("versions/2/shadow").expect(200);
        Api.Response live = activate(2, revision());
        assertThat(statuses(live)).containsExactly("LIVE", "RETIRED");
        assertThat(live.body().path("shadowVersion").isNull()).isTrue();
        assertThat(live.body().at("/versions/0/shadowPeriods").values())
                .hasSize(2)
                .allSatisfy(period -> assertThat(period.path("until").isNull()).isFalse());
        change("retire").expect(200);
    }
}
