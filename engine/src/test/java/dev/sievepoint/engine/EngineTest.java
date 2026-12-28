package dev.sievepoint.engine;

import static dev.sievepoint.engine.Transactions.payment;
import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Transaction;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.avro.AvroSchema;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.rest.exceptions.RestClientException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The whole program against a real broker and a real schema registry. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EngineTest {

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry properties) {
        properties.add("sievepoint.kafka", Infrastructure::kafka);
        properties.add("sievepoint.registry", Infrastructure::registry);
        properties.add("sievepoint.state-directory", () -> "build/state/" + UUID.randomUUID());
    }

    @Test
    void decidesAboutEachPaymentOnceInTheOrderOfTheCustomer() throws Exception {
        List<Payment> payments = IntStream.range(0, 200)
                .mapToObj(number -> payment("TXN-%03d".formatted(number), "CUS-" + number % 20, 1 + number))
                .toList();
        try (SchemaRegistryClient registry = Schemas.client(Infrastructure.registry());
                KafkaProducer<String, byte[]> producer = new KafkaProducer<>(
                        Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.kafka()),
                        new StringSerializer(),
                        new ByteArraySerializer());
                KafkaConsumer<String, Decision> consumer = consumer(registry)) {
            consumer.subscribe(List.of(Topics.DECISIONS));
            var _ = producer.send(new ProducerRecord<>(Topics.TRANSACTIONS, "CUS-0", new byte[] {1, 2, 3}));
            for (Payment payment : payments) {
                byte[] value =
                        Schemas.<Transaction>serializer(registry).serialize(Topics.TRANSACTIONS, Wire.toWire(payment));
                var _ = producer.send(new ProducerRecord<>(Topics.TRANSACTIONS, payment.customer(), value));
            }
            producer.flush();

            List<Decision> decisions = new ArrayList<>();
            await().atMost(Duration.ofMinutes(1)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(message -> decisions.add(message.value()));
                return decisions.size() >= payments.size();
            });
            consumer.poll(Duration.ofSeconds(1)).forEach(message -> decisions.add(message.value()));

            assertThat(decisions).hasSize(payments.size());
            assertThat(ids(decisions, "CUS-7")).isSorted().hasSize(10);
            assertThat(decisions.stream()
                            .collect(toMap(decision -> decision.getTransaction().getId(), Decision::getRevision)))
                    .hasSize(payments.size())
                    .allSatisfy((id, revision) -> assertThat(revision).isEqualTo(1));
        }
    }

    private static List<String> ids(List<Decision> decisions, String customer) {
        return decisions.stream()
                .map(Decision::getTransaction)
                .filter(transaction -> transaction.getCustomerId().equals(customer))
                .map(Transaction::getId)
                .toList();
    }

    private static KafkaConsumer<String, Decision> consumer(SchemaRegistryClient registry) {
        return new KafkaConsumer<>(
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        Infrastructure.kafka(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        UUID.randomUUID().toString(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                        "read_committed"),
                new StringDeserializer(),
                Schemas.deserializer(registry));
    }

    @Test
    void theRegistryRefusesASchemaThatOldProgramsCannotRead() throws Exception {
        try (SchemaRegistryClient registry = Schemas.client(Infrastructure.registry())) {
            String broken = Transaction.getClassSchema().toString().replace("\"amountCents\"", "\"amount\"");
            assertThatThrownBy(() -> registry.register(Topics.TRANSACTIONS + "-value", new AvroSchema(broken)))
                    .isInstanceOfSatisfying(
                            RestClientException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(409));
        }
    }
}
