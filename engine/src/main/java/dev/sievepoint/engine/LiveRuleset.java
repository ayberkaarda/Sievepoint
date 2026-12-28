package dev.sievepoint.engine;

import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.LiveRules;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.util.Arrays;
import org.apache.kafka.common.serialization.Deserializer;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.state.StoreBuilder;
import org.apache.kafka.streams.state.Stores;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The rules that are live now. Every instance has the whole topic, and it is read before the first payment is decided.
 */
final class LiveRuleset {

    private static final String STORE = "rulesets";
    private static final Logger log = LoggerFactory.getLogger(LiveRuleset.class);

    private final KeyValueStore<String, byte[]> store;
    private final Deserializer<LiveRules> deserializer;
    private byte[] bytes;
    private Ruleset ruleset;

    LiveRuleset(ProcessorContext<?, ?> context, SchemaRegistryClient registry) {
        store = context.getStateStore(STORE);
        deserializer = Schemas.deserializer(registry);
    }

    static StoreBuilder<KeyValueStore<String, byte[]>> store() {
        return Stores.keyValueStoreBuilder(Stores.inMemoryKeyValueStore(STORE), Serdes.String(), Serdes.ByteArray())
                // The topic is the copy.
                .withLoggingDisabled();
    }

    /** Called once for each payment, so a payment never sees two sets. */
    Ruleset get() {
        byte[] newest = store.get(Topics.LIVE);
        if (!Arrays.equals(newest, bytes)) {
            read(newest);
        }
        if (ruleset == null) {
            throw new IllegalStateException("There are no rules yet. The server publishes them when it starts");
        }
        return ruleset;
    }

    /** Rules that this version cannot read are for a newer one. It is better to go on with the old ones than to stop. */
    private void read(byte[] newest) {
        try {
            Ruleset next = Wire.fromWire(deserializer.deserialize(Topics.RULESETS, newest));
            if (ruleset != null && next.revision() < ruleset.revision()) {
                // The newest one is on its way again, see Publisher in the server.
                log.warn("Revision {} came after {} and is ignored", next.revision(), ruleset.revision());
                bytes = newest;
                return;
            }
            log.info("Revision {} of the rules is live", next.revision());
            ruleset = next;
        } catch (RuntimeException e) {
            if (ruleset == null) {
                throw e;
            }
            log.error("Cannot read the new rules, going on with revision {}", ruleset.revision(), e);
        }
        bytes = newest;
    }

    /** Fills the store. */
    static final class Keep implements Processor<String, byte[], Void, Void> {

        private KeyValueStore<String, byte[]> store;

        @Override
        public void init(ProcessorContext<Void, Void> context) {
            store = context.getStateStore(STORE);
        }

        @Override
        public void process(Record<String, byte[]> message) {
            store.put(message.key(), message.value());
        }
    }
}
