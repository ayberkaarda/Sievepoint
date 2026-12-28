package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.LiveRules;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.apache.kafka.common.serialization.Deserializer;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueIterator;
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

    static final String STORE = "rulesets";
    /** The key under which the store says which revision counts. All other keys are revisions. */
    private static final String NEWEST = "newest";

    private static final Logger log = LoggerFactory.getLogger(LiveRuleset.class);

    private final KeyValueStore<String, byte[]> store;
    private final Deserializer<LiveRules> deserializer;
    private byte[] revision;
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
        if (!Arrays.equals(newest, revision)) {
            ruleset = Wire.fromWire(deserializer.deserialize(Topics.RULESETS, store.get(new String(newest, UTF_8))));
            revision = newest;
        }
        return ruleset;
    }

    /**
     * Fills the store. While an instance starts, another object of this class does it than afterwards, so everything
     * that has to be remembered is in the store.
     */
    static final class Keep implements Processor<String, byte[], Void, Void> {

        private final Deserializer<LiveRules> deserializer;
        private final Telemetry telemetry;
        private KeyValueStore<String, byte[]> store;

        Keep(SchemaRegistryClient registry, Telemetry telemetry) {
            deserializer = Schemas.deserializer(registry);
            this.telemetry = telemetry;
        }

        @Override
        public void init(ProcessorContext<Void, Void> context) {
            store = context.getStateStore(STORE);
        }

        @Override
        public void process(Record<String, byte[]> message) {
            store.put(message.key(), message.value());
            // Not only the one that came: if the registry was away, one that came before can be read by now. The server
            // says the newest one again every minute, so this is tried again as well.
            for (long revision : newer()) {
                if (canRead(revision)) {
                    store.put(NEWEST, Long.toString(revision).getBytes(UTF_8));
                    telemetry.rules(revision);
                    log.info("Revision {} of the rules is live", revision);
                    return;
                }
            }
        }

        /** Revisions that are higher than the one that counts, the highest first. */
        private List<Long> newer() {
            byte[] newest = store.get(NEWEST);
            long counts = newest == null ? 0 : Long.parseLong(new String(newest, UTF_8));
            List<Long> found = new ArrayList<>();
            try (KeyValueIterator<String, byte[]> entries = store.all()) {
                entries.forEachRemaining(entry -> {
                    if (!entry.key.equals(NEWEST) && Long.parseLong(entry.key) > counts) {
                        found.add(Long.parseLong(entry.key));
                    }
                });
            }
            found.sort(Comparator.reverseOrder());
            return found;
        }

        private boolean canRead(long revision) {
            try {
                Wire.fromWire(deserializer.deserialize(Topics.RULESETS, store.get(Long.toString(revision))));
                return true;
            } catch (RuntimeException e) {
                // They are for a newer version of this program, or the registry is away. Going on with the rules before
                // is better than stopping.
                log.error("Cannot read revision {} of the rules", revision, e);
                return false;
            }
        }
    }
}
