package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.DeviceMemory;
import dev.sievepoint.domain.DeviceWatch;
import dev.sievepoint.domain.Grace;
import dev.sievepoint.domain.RuleResult;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.domain.Sighting;
import dev.sievepoint.schemas.Alert;
import dev.sievepoint.schemas.DeviceSighting;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.processor.PunctuationType;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.state.StoreBuilder;
import org.apache.kafka.streams.state.Stores;

/** Works on decided payments that were sent once more, this time under the key of the device. */
final class WatchDevices implements Processor<String, DeviceSighting, String, Alert> {

    private static final String STORE = "devices";
    static final Duration SWEEP = Duration.ofHours(1);

    private final SchemaRegistryClient registry;
    private final Telemetry telemetry;
    private ProcessorContext<String, Alert> context;
    private DeviceWatch watch;
    private LiveRuleset ruleset;
    private Stored devices;
    /** By the payments and not by the clock, because the engine may be working on last month. */
    private Instant newest = Instant.EPOCH;

    WatchDevices(SchemaRegistryClient registry, Telemetry telemetry) {
        this.registry = registry;
        this.telemetry = telemetry;
    }

    static StoreBuilder<?> store() {
        return Stores.keyValueStoreBuilder(Stores.persistentKeyValueStore(STORE), Serdes.Bytes(), Serdes.ByteArray());
    }

    @Override
    public void init(ProcessorContext<String, Alert> newContext) {
        context = newContext;
        devices = new Stored(newContext.getStateStore(STORE));
        watch = new DeviceWatch(devices);
        // Most devices of a farm are used for a day and never again, so nothing else would remove them.
        newContext.schedule(SWEEP, PunctuationType.WALL_CLOCK_TIME, _ -> devices.forgetAll(newest.minus(Grace.KEPT)));
        ruleset = new LiveRuleset(newContext, registry);
    }

    @Override
    public void process(Record<String, DeviceSighting> message) {
        telemetry.trace("watch device", message.headers(), () -> watch(message));
    }

    private void watch(Record<String, DeviceSighting> message) {
        DeviceSighting seen = message.value();
        Sighting sighting =
                new Sighting(seen.getDeviceId(), seen.getOccurredAt(), seen.getTransactionId(), seen.getCustomerId());
        // The rules of the decision, which promised to ask later, and not the ones that are live by now.
        Ruleset live = ruleset.revision(seen.getRevision());
        if (newest.isBefore(sighting.at())) {
            newest = sighting.at();
        }
        for (RuleResult result : watch.see(sighting, live)) {
            telemetry.alert(result);
            context.forward(message.withKey(sighting.customer())
                    .withValue(new Alert(
                            sighting.payment(),
                            sighting.customer(),
                            sighting.at(),
                            live.revision(),
                            Wire.toWire(result))));
        }
    }

    /** The same order of keys as the history of customers, with the customer as the value. */
    private record Stored(KeyValueStore<Bytes, byte[]> store) implements DeviceMemory {

        @Override
        public Optional<Sighting> newest(String device) {
            try (KeyValueIterator<Bytes, byte[]> entries = store.reverseRange(
                    HistoryKey.from(device, Instant.EPOCH), HistoryKey.until(device, HistoryKey.END_OF_TIME))) {
                return entries.hasNext() ? Optional.of(read(entries.next())) : Optional.empty();
            }
        }

        @Override
        public List<Sighting> between(String device, Instant after, Instant until) {
            List<Sighting> found = new ArrayList<>();
            try (KeyValueIterator<Bytes, byte[]> entries =
                    store.range(HistoryKey.from(device, after.plusMillis(1)), HistoryKey.until(device, until))) {
                entries.forEachRemaining(entry -> found.add(read(entry)));
            }
            return found;
        }

        @Override
        public void remember(Sighting sighting) {
            store.put(
                    new HistoryKey(sighting.device(), sighting.at(), sighting.payment()).bytes(),
                    sighting.customer().getBytes(UTF_8));
        }

        @Override
        public void forget(String device, Instant before) {
            List<Bytes> old = new ArrayList<>();
            try (KeyValueIterator<Bytes, byte[]> entries = store.range(
                    HistoryKey.from(device, Instant.EPOCH), HistoryKey.until(device, before.minusMillis(1)))) {
                entries.forEachRemaining(entry -> old.add(entry.key));
            }
            old.forEach(store::delete);
        }

        void forgetAll(Instant before) {
            List<Bytes> old = new ArrayList<>();
            try (KeyValueIterator<Bytes, byte[]> entries = store.all()) {
                entries.forEachRemaining(entry -> {
                    if (HistoryKey.read(entry.key).at().isBefore(before)) {
                        old.add(entry.key);
                    }
                });
            }
            old.forEach(store::delete);
        }

        private static Sighting read(KeyValue<Bytes, byte[]> entry) {
            HistoryKey key = HistoryKey.read(entry.key);
            return new Sighting(key.customer(), key.at(), key.id(), new String(entry.value, UTF_8));
        }
    }
}
