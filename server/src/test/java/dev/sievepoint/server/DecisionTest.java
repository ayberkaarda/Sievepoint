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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class DecisionTest {

    private static final Instant NOON = Instant.parse("2026-03-01T12:00:00Z");

    @Autowired
    Api api;

    @Autowired
    KafkaTemplate<String, byte[]> kafka;

    @Autowired
    SchemaRegistryClient registry;

    @Autowired
    JdbcClient database;

    private final String customer = "CUS-" + UUID.randomUUID();
    private final Decider decider = new Decider(new HeapMemory());

    private Decision decide(int number, Place place) {
        Instant at = NOON.plusSeconds(number);
        Payment payment =
                new Payment(customer + "-" + number, customer, "CRD-1", 1_500_00, "EUR", at, place, "DEV-1", "MER-1");
        Verdict.Decided verdict = (Verdict.Decided) decider.decide(payment, Ruleset.initial());
        return Wire.toWire(verdict.decision(), at.plusMillis(5), at.plusMillis(9));
    }

    private void send(Decision decision) {
        byte[] value = Schemas.<Decision>serializer(registry).serialize(Topics.DECISIONS, decision);
        kafka.send(Topics.DECISIONS, customer, value).join();
    }

    @Test
    void aDecisionSaysWhyItWasMade() {
        send(decide(0, new Place("Berlin", "DE", 52.52, 13.405)));
        Decision second = decide(60, new Place("Lisbon", "PT", 38.7223, -9.1393));
        send(second);
        // Kafka delivers at least once, and what was stored first stays.
        send(Decision.newBuilder(second).setScore(0).build());
        send(decide(61, new Place("Lisbon", "PT", 38.7223, -9.1393)));
        await().until(() -> api.admin().get("/v1/decisions/" + customer + "-61").status() == 200);

        JsonNode decision =
                api.admin().get("/v1/decisions/" + customer + "-60").expect(200).body();
        assertThat(decision.path("score").asInt()).isEqualTo(50);
        assertThat(decision.path("outcome").asString()).isEqualTo("REVIEW");
        assertThat(decision.path("occurredAt").asString()).isEqualTo("2026-03-01T12:01:00Z");
        JsonNode travel = decision.path("results").values().stream()
                .filter(result -> result.path("ruleId").asString().equals("impossible-travel"))
                .findFirst()
                .orElseThrow();
        assertThat(travel.path("status").asString()).isEqualTo("MATCHED");
        assertThat(travel.at("/facts/fromCity").asString()).isEqualTo("Berlin");
        assertThat(api.admin().get("/v1/decisions/nothing").problem(404)).isEqualTo("not_found");
    }

    @Test
    void thePaymentsOfACustomerComeInPages() {
        Place berlin = new Place("Berlin", "DE", 52.52, 13.405);
        for (int number = 0; number < 120; number++) {
            send(decide(number, berlin));
        }
        await().until(() ->
                api.admin().get("/v1/decisions/" + customer + "-119").status() == 200);

        List<String> ids = new ArrayList<>();
        String after = "";
        int pages = 0;
        do {
            JsonNode page = api.admin()
                    .get("/v1/decisions?customer=" + customer + after)
                    .expect(200)
                    .body();
            page.path("items")
                    .forEach(item -> ids.add(item.path("transactionId").asString()));
            after = page.path("next").isNull()
                    ? ""
                    : "&after=" + page.path("next").asString();
            pages++;
        } while (!after.isEmpty());

        assertThat(pages).isEqualTo(3);
        assertThat(ids).hasSize(120).doesNotHaveDuplicates().startsWith(customer + "-119", customer + "-118");
        assertThat(api.admin().get("/v1/decisions?customer=x&after=nonsense").problem(400))
                .isEqualTo("invalid_cursor");
    }

    @Test
    void anotherPaymentWithTheSameIdIsKeptAsWell() {
        Decision first = decide(200, new Place("Berlin", "DE", 52.52, 13.405));
        Transaction payment = first.getTransaction();
        Decision other = Decision.newBuilder(first)
                .setTransaction(Transaction.newBuilder(payment)
                        .setCustomerId("CUS-OTHER")
                        .build())
                .build();
        send(first);
        send(other);
        send(first);
        await().until(() -> database.sql("select customer_id from reused_id where transaction_id = :id")
                .param("id", payment.getId())
                .query(String.class)
                .list()
                .equals(List.of("CUS-OTHER")));
        assertThat(api.admin().get("/v1/decisions/" + payment.getId()).text("customerId"))
                .isEqualTo(customer);
    }
}
