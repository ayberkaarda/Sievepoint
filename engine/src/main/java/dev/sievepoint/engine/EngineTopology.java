package dev.sievepoint.engine;

import dev.sievepoint.schemas.DeviceSighting;
import dev.sievepoint.schemas.PaymentReader;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Clock;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.Topology;
import org.apache.kafka.streams.state.StoreBuilder;

/** The way of a payment through the engine. */
final class EngineTopology {

    static final String DECIDE = "decide";
    static final String DEAD_LETTERS = "dead-letters";
    static final String DECISIONS = "decisions";
    static final String SIGHTINGS = "sightings";
    private static final String INTAKE = "intake";
    private static final String TRANSACTIONS = "transactions";

    private EngineTopology() {}

    /** @param partitions how many the topic of payments has */
    static Topology create(SchemaRegistryClient registry, Clock clock, int partitions, Telemetry telemetry) {
        Topology topology = new Topology()
                .addSource(TRANSACTIONS, new ByteArrayDeserializer(), new ByteArrayDeserializer(), Topics.TRANSACTIONS)
                .addProcessor(
                        INTAKE, () -> new Intake(new PaymentReader(registry, partitions), telemetry), TRANSACTIONS)
                .addProcessor(DECIDE, () -> new Decide(registry, clock, telemetry), INTAKE)
                .addSink(DECISIONS, Topics.DECISIONS, new StringSerializer(), Schemas.serializer(registry), DECIDE)
                .addSink(
                        DEAD_LETTERS,
                        Topics.DEAD_LETTERS,
                        new ByteArraySerializer(),
                        new ByteArraySerializer(),
                        INTAKE,
                        DECIDE);
        // The device is another key than the customer, so these payments go through Kafka once more.
        topology.addSink(SIGHTINGS, Topics.SIGHTINGS, new StringSerializer(), Schemas.serializer(registry), DECIDE)
                .addSource(
                        "sightings-by-device",
                        new StringDeserializer(),
                        Schemas.<DeviceSighting>deserializer(registry),
                        Topics.SIGHTINGS)
                .addProcessor("watch-devices", () -> new WatchDevices(telemetry), "sightings-by-device")
                .addStateStore(WatchDevices.store(), "watch-devices")
                .addSink(
                        "alerts", Topics.ALERTS, new StringSerializer(), Schemas.serializer(registry), "watch-devices");
        for (StoreBuilder<?> store : StoredMemory.stores()) {
            topology.addStateStore(store, DECIDE);
        }
        return topology.addGlobalStore(
                LiveRuleset.store(),
                "rulesets",
                new StringDeserializer(),
                new ByteArrayDeserializer(),
                Topics.RULESETS,
                "keep-rulesets",
                () -> new LiveRuleset.Keep(registry, telemetry));
    }
}
