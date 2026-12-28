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
 * All revisions are kept. The newest one that this version of the program understands is the one that counts, so every
 * instance comes to the same answer, whenever it started and in whatever order revisions arrived.
 */
final class LiveRuleset {

    private static final String STORE = "rulesets";
    private static final String NEWEST = "newest";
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
        byte[] newest = store.get(NEWEST);
        if (newest == null) {
            throw new IllegalStateException("There are no rules yet. The server publishes them when it starts");
        }
        return ruleset(newest);
    }

    /** A certain revision. If another instance knows it already and this one does not, the newest one has to do. */
    Ruleset revision(long revision) {
        byte[] wanted = store.get(Long.toString(revision));
        return wanted == null ? get() : ruleset(wanted);
    }

    private Ruleset ruleset(byte[] wanted) {
        if (!Arrays.equals(wanted, bytes)) {
            ruleset = Wire.fromWire(deserializer.deserialize(Topics.RULESETS, wanted));
            bytes = wanted;
        }
        return ruleset;
    }

    /** Fills the store. */
    static final class Keep implements Processor<String, byte[], Void, Void> {

        private final Deserializer<LiveRules> deserializer;
        private KeyValueStore<String, byte[]> store;
        private long newest;

        Keep(SchemaRegistryClient registry) {
            deserializer = Schemas.deserializer(registry);
        }

        @Override
        public void init(ProcessorContext<Void, Void> context) {
            store = context.getStateStore(STORE);
        }

        @Override
        public void process(Record<String, byte[]> message) {
            store.put(message.key(), message.value());
            Ruleset next;
            try {
                next = Wire.fromWire(deserializer.deserialize(Topics.RULESETS, message.value()));
            } catch (RuntimeException e) {
                // They are for a newer version of this program, or the registry is away. Going on with the rules before
                // is better than stopping, and the server says the newest ones again every minute.
                log.error("Cannot read revision {} of the rules", message.key(), e);
                return;
            }
            if (next.revision() > newest) {
                newest = next.revision();
                store.put(NEWEST, message.value());
                log.info("Revision {} of the rules is live", newest);
            }
        }
    }
}
