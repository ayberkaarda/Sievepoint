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
import dev.sievepoint.schemas.Alert;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.RuleResult;
import dev.sievepoint.schemas.RuleStatus;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class CaseTest {

    private static final Instant NOON = Instant.parse("2026-04-01T12:00:00Z");

    @Autowired
    Api api;

    @Autowired
    KafkaTemplate<String, byte[]> kafka;

    @Autowired
    SchemaRegistryClient registry;

    private final String run = "CASE-" + UUID.randomUUID().toString().substring(0, 8);

    /** A payment that gets this score. */
    private String pay(int number, int score) {
        String id = "%s-%03d".formatted(run, number);
        return pay(number, score, id);
    }

    private String pay(int number, int score, String customer) {
        String id = "%s-%03d".formatted(run, number);
        Payment payment = new Payment(
                id,
                customer,
                "CRD-1",
                100,
                "EUR",
                NOON.plusSeconds(number),
                new Place("Berlin", "DE", 52.52, 13.405),
                "DEV-1",
                "MER-1");
        Ruleset ruleset =
                new Ruleset(1, Limits.DEFAULT, List.of(new Rule("amount", 1, score, new Condition.Amount(1))));
        Verdict.Decided verdict = (Verdict.Decided) new Decider(new HeapMemory()).decide(payment, ruleset);
        Decision decision = Wire.toWire(verdict.decision(), NOON, NOON);
        byte[] value = Schemas.<Decision>serializer(registry).serialize(Topics.DECISIONS, decision);
        kafka.send(Topics.DECISIONS, 0, id, value).join();
        return id;
    }

    private void arrived(String id) {
        await().until(() -> api.admin().get("/v1/decisions/" + id).status() == 200);
    }

    private Api.Response mark(Api.Client client, String id, String verdict, int version) {
        return client.post("/v1/cases/" + id + "/mark", Map.of("verdict", verdict, "version", version));
    }

    @Test
    void aCaseIsMarkedAndTheMarkIsTakenBack() {
        String id = pay(1, 45);
        arrived(id);
        Api.Client analyst = api.with("ANALYST");
        assertThat(api.with("READER")
                        .post("/v1/cases/" + id + "/mark", Map.of("verdict", "FRAUD", "version", 0))
                        .problem(403))
                .isEqualTo("forbidden");

        Api.Response marked = mark(analyst, id, "FRAUD", 0).expect(200);
        assertThat(marked.text("verdict")).isEqualTo("FRAUD");
        assertThat(marked.text("markedBy")).isEqualTo("a ANALYST");
        assertThat(mark(analyst, id, "LEGITIMATE", 0).problem(409)).isEqualTo("case_changed");
        assertThat(mark(analyst, id, "LEGITIMATE", 1).problem(409)).isEqualTo("already_marked");

        Api.Response undone =
                analyst.post("/v1/cases/" + id + "/undo", Map.of("version", 1)).expect(200);
        assertThat(undone.body().path("verdict").isNull()).isTrue();
        assertThat(analyst.post("/v1/cases/" + id + "/undo", Map.of("version", 2))
                        .problem(409))
                .isEqualTo("not_marked");
        mark(analyst, id, "LEGITIMATE", 2).expect(200);
        assertThat(analyst.get("/v1/cases/" + id).body().path("events").values())
                .extracting(event -> event.path("action").asString())
                .containsExactly("FRAUD", "UNDO", "LEGITIMATE");
    }

    @Test
    void onlyOneOfTwoAnalystsMarksACase() {
        String id = pay(2, 45);
        arrived(id);
        Api.Client analyst = api.with("ANALYST");
        List<Integer> answers = IntStream.range(0, 6)
                .mapToObj(number -> CompletableFuture.supplyAsync(
                        () -> mark(analyst, id, number % 2 == 0 ? "FRAUD" : "LEGITIMATE", 0)
                                .status()))
                .toList()
                .stream()
                .map(CompletableFuture::join)
                .sorted()
                .toList();
        assertThat(answers).containsExactly(200, 409, 409, 409, 409, 409);
    }

    @Test
    void theQueueHasWhatIsSuspiciousAndNotMarked() {
        String low = pay(100, 24);
        List<String> expected = new ArrayList<>();
        for (int number = 160; number > 100; number--) {
            expected.add(pay(number, 25));
        }
        arrived(low);
        arrived(expected.getLast());
        String marked = expected.remove(30);
        mark(api.admin(), marked, "FRAUD", 0).expect(200);

        assertThat(ids("OPEN")).containsExactlyElementsOf(expected);
        assertThat(ids("MARKED")).containsExactly(marked);
        assertThat(ids("ALL")).hasSize(60);
        assertThat(api.admin().get("/v1/cases/" + low).problem(404)).isEqualTo("not_found");
    }

    private List<String> ids(String state) {
        List<String> ids = new ArrayList<>();
        String after = "";
        do {
            JsonNode page = api.admin()
                    .get("/v1/cases?state=" + state + after)
                    .expect(200)
                    .body();
            page.path("items")
                    .forEach(item -> ids.add(item.path("transactionId").asString()));
            after = page.path("next").isNull()
                    ? ""
                    : "&after=" + page.path("next").asString();
        } while (!after.isEmpty());
        return ids.stream().filter(id -> id.startsWith(run)).toList();
    }

    private void alert(String id, String customer, int customers) {
        RuleResult result = new RuleResult(
                "shared-device",
                1,
                25,
                RuleStatus.MATCHED,
                Map.of("customers", Integer.toString(customers), "device", "DEV-1"));
        byte[] value =
                Schemas.<Alert>serializer(registry).serialize(Topics.ALERTS, new Alert(id, customer, NOON, 1L, result));
        kafka.send(Topics.ALERTS, id, value).join();
    }

    @Test
    void anAlertAboutSomebodyElseWithTheSameIdIsNotPartOfTheCase() {
        // One of them comes before the decision and one afterwards.
        String early = "%s-%03d".formatted(run, 600);
        alert(early, "CUS-OTHER", 4);
        await().until(() -> api.admin().get("/v1/cases/" + early).status() == 200);
        pay(600, 30, "CUS-MINE");
        String late = pay(601, 5, "CUS-MINE");
        arrived(early);
        arrived(late);
        alert(late, "CUS-OTHER", 6);
        alert(early, "CUS-OTHER", 6);
        alert(early, "CUS-MINE", 7);

        await().until(() -> api.admin()
                        .get("/v1/cases/" + early)
                        .expect(200)
                        .body()
                        .path("alerts")
                        .size()
                == 1);
        assertThat(api.admin()
                        .get("/v1/cases/" + early)
                        .body()
                        .at("/alerts/0/facts/customers")
                        .asString())
                .isEqualTo("7");
        assertThat(ids("OPEN")).contains(early).doesNotContain(late);
        assertThat(api.admin().get("/v1/cases/" + late).problem(404)).isEqualTo("not_found");
    }

    @Test
    void anAlertOpensACaseEvenIfItComesBeforeTheDecision() {
        String id = "%s-%03d".formatted(run, 500);
        alert(id, id, 5);
        alert(id, id, 5);
        await().until(() -> api.admin().get("/v1/cases/" + id).status() == 200);
        assertThat(ids("OPEN")).doesNotContain(id);

        pay(500, 5);
        arrived(id);

        assertThat(ids("OPEN")).contains(id);
        JsonNode one = api.admin().get("/v1/cases/" + id).expect(200).body();
        assertThat(one.path("alerts").values())
                .singleElement()
                .satisfies(alert ->
                        assertThat(alert.at("/facts/customers").asString()).isEqualTo("5"));
        JsonNode item = api.admin().get("/v1/cases").body().path("items").values().stream()
                .filter(line -> line.path("transactionId").asString().equals(id))
                .findFirst()
                .orElseThrow();
        assertThat(item.path("matched").toString()).isEqualTo("[\"amount\",\"shared-device\"]");
    }
}
