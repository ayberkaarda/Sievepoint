package dev.sievepoint.engine;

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
    private static final String INTAKE = "intake";
    private static final String TRANSACTIONS = "transactions";

    private EngineTopology() {}

    static Topology create(SchemaRegistryClient registry, Clock clock) {
        Topology topology = new Topology()
                .addSource(TRANSACTIONS, new ByteArrayDeserializer(), new ByteArrayDeserializer(), Topics.TRANSACTIONS)
                .addProcessor(INTAKE, () -> new Intake(new TransactionReader(registry)), TRANSACTIONS)
                .addProcessor(DECIDE, () -> new Decide(registry, clock), INTAKE)
                .addSink(DECISIONS, Topics.DECISIONS, new StringSerializer(), Schemas.serializer(registry), DECIDE)
                .addSink(
                        DEAD_LETTERS,
                        Topics.DEAD_LETTERS,
                        new ByteArraySerializer(),
                        new ByteArraySerializer(),
                        INTAKE,
                        DECIDE);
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
                LiveRuleset.Keep::new);
    }
}
