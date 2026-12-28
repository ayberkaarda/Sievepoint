package dev.sievepoint.engine;

import dev.sievepoint.domain.DeviceMemory;
import dev.sievepoint.domain.DeviceWatch;
import dev.sievepoint.domain.Grace;
import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.RuleResult;
import dev.sievepoint.domain.Sighting;
import dev.sievepoint.schemas.Alert;
import dev.sievepoint.schemas.DeviceSighting;
import dev.sievepoint.schemas.Wire;
import java.nio.ByteBuffer;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Works on decided payments that were sent once more, this time under the key of the device. */
final class WatchDevices implements Processor<String, DeviceSighting, String, Alert> {

    private static final Logger log = LoggerFactory.getLogger(WatchDevices.class);
    private static final String STORE = "devices";
    static final Duration SWEEP = Duration.ofHours(1);

    private final Telemetry telemetry;
    private ProcessorContext<String, Alert> context;
    private DeviceWatch watch;
    private Stored devices;
    /** By the payments and not by the clock, because the engine may be working on last month. */
    private Instant newest = Instant.EPOCH;

    WatchDevices(Telemetry telemetry) {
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
        newContext.schedule(SWEEP, PunctuationType.WALL_CLOCK_TIME, now -> {
            // Payments of one device come from several partitions, and one of them can be days behind while the engine
            // works on the past. What came today is therefore kept, however old it is.
            devices.sweep(newest.minus(Grace.KEPT), Instant.ofEpochMilli(now).minus(Grace.KEPT));
        });
    }

    @Override
    public void process(Record<String, DeviceSighting> message) {
        telemetry.follow("watch device", message.headers(), () -> watch(message));
    }

    private void watch(Record<String, DeviceSighting> message) {
        DeviceSighting seen = message.value();
        Sighting sighting =
                new Sighting(seen.getDeviceId(), seen.getOccurredAt(), seen.getTransactionId(), seen.getCustomerId());
        if (newest.isBefore(sighting.at())) {
            newest = sighting.at();
        }
        devices.arrived = Instant.ofEpochMilli(message.timestamp());
        for (RuleResult result : watch.see(sighting, rules(seen))) {
            telemetry.alert(result);
            context.forward(message.withKey(sighting.customer())
                    .withValue(new Alert(
                            sighting.payment(),
                            sighting.customer(),
                            sighting.at(),
                            seen.getRevision(),
                            Wire.toWire(result))));
        }
    }

    /** The rules of the decision, which promised to ask later, and not the ones that are live by now. */
    private static List<Rule> rules(DeviceSighting seen) {
        try {
            return Wire.fromWire(seen.getRules());
        } catch (IllegalArgumentException e) {
            // A newer engine wrote this. Trying again would not help, and all devices behind it would wait.
            log.error("Cannot ask revision {} about payment {}", seen.getRevision(), seen.getTransactionId(), e);
            return List.of();
        }
    }

    /**
     * The same order of keys as the history of customers. The last part is the payment and its customer, because two
     * customers can use the same ID. The value is the time at which it came.
     */
    private static final class Stored implements DeviceMemory {

        private static final char ZERO = 0;
        private static final int AT_ONCE = 1_000;

        private final KeyValueStore<Bytes, byte[]> store;
        private Instant arrived = Instant.EPOCH;

        Stored(KeyValueStore<Bytes, byte[]> store) {
            this.store = store;
        }

        @Override
        public Optional<Sighting> newest(String device) {
            try (KeyValueIterator<Bytes, byte[]> entries = store.reverseRange(
                    HistoryKey.from(device, Instant.EPOCH), HistoryKey.until(device, HistoryKey.END_OF_TIME))) {
                return entries.hasNext() ? Optional.of(read(entries.next().key)) : Optional.empty();
            }
        }

        @Override
        public List<Sighting> between(String device, Instant after, Instant until) {
            List<Sighting> found = new ArrayList<>();
            try (KeyValueIterator<Bytes, byte[]> entries =
                    store.range(HistoryKey.from(device, after.plusMillis(1)), HistoryKey.until(device, until))) {
                entries.forEachRemaining(entry -> found.add(read(entry.key)));
            }
            return found;
        }

        @Override
        public void remember(Sighting sighting) {
            String id = sighting.payment() + ZERO + sighting.customer();
            store.put(
                    new HistoryKey(sighting.device(), sighting.at(), id).bytes(),
                    ByteBuffer.allocate(Long.BYTES)
                            .putLong(arrived.toEpochMilli())
                            .array());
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

        /** Forgets what is older than one time and came before another, of all devices, a part after the other. */
        void sweep(Instant paidBefore, Instant cameBefore) {
            Bytes next = null;
            do {
                List<Bytes> old = new ArrayList<>();
                try (KeyValueIterator<Bytes, byte[]> entries = store.range(next, null)) {
                    next = null;
                    while (entries.hasNext() && next == null) {
                        KeyValue<Bytes, byte[]> entry = entries.next();
                        if (HistoryKey.read(entry.key).at().isBefore(paidBefore)
                                && ByteBuffer.wrap(entry.value).getLong() < cameBefore.toEpochMilli()) {
                            old.add(entry.key);
                            next = old.size() == AT_ONCE ? entry.key : null;
                        }
                    }
                }
                old.forEach(store::delete);
            } while (next != null);
        }

        private static Sighting read(Bytes bytes) {
            HistoryKey key = HistoryKey.read(bytes);
            int zero = key.id().indexOf(ZERO);
            return new Sighting(
                    key.customer(),
                    key.at(),
                    key.id().substring(0, zero),
                    key.id().substring(zero + 1));
        }
    }
}
