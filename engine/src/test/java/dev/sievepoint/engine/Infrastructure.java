package dev.sievepoint.engine;

import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.LiveRules;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Duration;
import java.util.Map;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;

/** A real broker and a real schema registry for all tests of the build. */
final class Infrastructure {

    private static final Network NETWORK = Network.newNetwork();

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:4.4.0")
            .withNetwork(NETWORK)
            .withListener("kafka:19092")
            // The same setting as in production: a client that asks for a topic does not create it.
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
            .withEnv("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0");

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    private static final GenericContainer<?> REGISTRY = new GenericContainer<>("confluentinc/cp-schema-registry:8.4.1")
            .withNetwork(NETWORK)
            .withEnv("SCHEMA_REGISTRY_HOST_NAME", "registry")
            .withEnv("SCHEMA_REGISTRY_KAFKASTORE_BOOTSTRAP_SERVERS", "PLAINTEXT://kafka:19092")
            .withExposedPorts(8081)
            .waitingFor(Wait.forHttp("/subjects").withStartupTimeout(Duration.ofMinutes(2)));

    static {
        KAFKA.start();
        REGISTRY.start();
        try {
            Setup.run(kafka(), registry(), (short) 1);
            // Harmless to run again, as every deployment does.
            Setup.run(kafka(), registry(), (short) 1);
            publish(Ruleset.initial());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Infrastructure() {}

    /** What the server does. */
    static void publish(Ruleset ruleset) {
        try (SchemaRegistryClient registry = Schemas.client(registry());
                KafkaProducer<String, byte[]> producer = new KafkaProducer<>(
                        Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka()),
                        new StringSerializer(),
                        new ByteArraySerializer())) {
            byte[] value = Schemas.<LiveRules>serializer(registry).serialize(Topics.RULESETS, Wire.toWire(ruleset));
            var _ = producer.send(new ProducerRecord<>(Topics.RULESETS, Long.toString(ruleset.revision()), value))
                    .get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String kafka() {
        return KAFKA.getBootstrapServers();
    }

    static String registry() {
        return "http://%s:%d".formatted(REGISTRY.getHost(), REGISTRY.getMappedPort(8081));
    }
}
