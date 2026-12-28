package dev.sievepoint.engine;

import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Clock;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.Topology;

/** The way of a payment through the engine. */
final class EngineTopology {

    static final String DECIDE = "decide";
    static final String DEAD_LETTERS = "dead-letters";
    private static final String INTAKE = "intake";
    private static final String TRANSACTIONS = "transactions";
    private static final String DECISIONS = "decisions";

    private EngineTopology() {}

    static Topology create(SchemaRegistryClient registry, Ruleset ruleset, Clock clock) {
        return new Topology()
                .addSource(TRANSACTIONS, new ByteArrayDeserializer(), new ByteArrayDeserializer(), Topics.TRANSACTIONS)
                .addProcessor(INTAKE, () -> new Intake(new TransactionReader(registry)), TRANSACTIONS)
                .addProcessor(DECIDE, () -> new Decide(ruleset, clock), INTAKE)
                .addSink(DECISIONS, Topics.DECISIONS, new StringSerializer(), Schemas.serializer(registry), DECIDE)
                .addSink(
                        DEAD_LETTERS,
                        Topics.DEAD_LETTERS,
                        new ByteArraySerializer(),
                        new ByteArraySerializer(),
                        INTAKE);
    }
}
