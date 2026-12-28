package dev.sievepoint.engine;

import static dev.sievepoint.engine.Transactions.NOON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Place;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.RuleResult;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Transaction;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The history of a customer must be there again on another computer that has never seen it. */
class RecoveryTest {

    @TempDir
    Path firstDisk;

    @TempDir
    Path secondDisk;

    private final String customer = "CUS-" + UUID.randomUUID();
    private final Map<String, Decision> decisions = new HashMap<>();

    @Test
    void anotherInstanceKnowsTheHistory() throws Exception {
        try (SchemaRegistryClient registry = Schemas.client(Infrastructure.registry());
                KafkaProducer<String, byte[]> producer = new KafkaProducer<>(
                        Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.kafka()),
                        new StringSerializer(),
                        new ByteArraySerializer());
                KafkaConsumer<String, Decision> consumer = new KafkaConsumer<>(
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
                        Schemas.deserializer(registry))) {
            consumer.subscribe(List.of(Topics.DECISIONS));

            try (KafkaStreams first = start(registry, firstDisk)) {
                for (int number = 1; number <= 4; number++) {
                    send(registry, producer, number);
                }
                waitFor(consumer, 4);
                EngineConfiguration.leave(first);
            }
            try (KafkaStreams second = start(registry, secondDisk)) {
                send(registry, producer, 5);
                // The sender does not know that this one arrived.
                send(registry, producer, 4);
                send(registry, producer, 6);
                waitFor(consumer, 6);
                EngineConfiguration.leave(second);
            }
        }

        assertThat(velocity("TXN-4").getFacts()).containsEntry("payments", "4");
        assertThat(velocity("TXN-5").getFacts()).containsEntry("payments", "5");
        assertThat(velocity("TXN-6").getFacts()).containsEntry("payments", "6");
    }

    private RuleResult velocity(String id) {
        return decisions.get(id).getResults().stream()
                .filter(result -> result.getRuleId().equals("velocity"))
                .findFirst()
                .orElseThrow();
    }

    private static KafkaStreams start(SchemaRegistryClient registry, Path disk) {
        Properties settings = EngineConfiguration.settings(new EngineProperties(
                Infrastructure.kafka(), Infrastructure.registry(), disk.toString(), 1, 0, 1, Duration.ofMillis(50)));
        settings.put(StreamsConfig.APPLICATION_ID_CONFIG, "recovery");
        KafkaStreams streams = new KafkaStreams(
                EngineTopology.create(
                        registry,
                        Clock.systemUTC(),
                        Setup.PARTITIONS,
                        new Telemetry(new SimpleMeterRegistry(), Propagator.NOOP)),
                settings);
        streams.start();
        return streams;
    }

    private void send(SchemaRegistryClient registry, KafkaProducer<String, byte[]> producer, int number) {
        Payment payment = new Payment(
                "TXN-" + number,
                customer,
                "CRD-1",
                number,
                "EUR",
                NOON.plusSeconds(number),
                new Place("Berlin", "DE", 52.52, 13.405),
                "DEV-1",
                "MER-1");
        byte[] value = Schemas.<Transaction>serializer(registry).serialize(Topics.TRANSACTIONS, Wire.toWire(payment));
        var _ = producer.send(new ProducerRecord<>(Topics.TRANSACTIONS, customer, value));
        producer.flush();
    }

    private void waitFor(KafkaConsumer<String, Decision> consumer, int payments) {
        await().atMost(Duration.ofMinutes(1)).until(() -> {
            consumer.poll(Duration.ofMillis(200)).forEach(message -> {
                if (message.key().equals(customer)) {
                    assertThat(decisions.put(message.value().getTransaction().getId(), message.value()))
                            .isNull();
                }
            });
            return decisions.size() == payments;
        });
    }
}
