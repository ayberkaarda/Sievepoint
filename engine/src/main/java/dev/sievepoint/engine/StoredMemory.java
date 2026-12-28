package dev.sievepoint.engine;

import dev.sievepoint.domain.Memory;
import dev.sievepoint.domain.PastPayment;
import dev.sievepoint.domain.Place;
import dev.sievepoint.domain.Profile;
import dev.sievepoint.schemas.StateFormat;
import dev.sievepoint.schemas.StoredDay;
import dev.sievepoint.schemas.StoredDevice;
import dev.sievepoint.schemas.StoredPayment;
import dev.sievepoint.schemas.StoredProfile;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.state.StoreBuilder;
import org.apache.kafka.streams.state.Stores;

/**
 * The history of customers in the state of the engine: on the disk of the instance that owns the customer, with a copy
 * in Kafka.
 */
final class StoredMemory implements Memory {

    private static final String HISTORY = "history";
    private static final String PROFILES = "profiles";

    private final KeyValueStore<Bytes, byte[]> history;
    private final KeyValueStore<String, byte[]> profiles;

    StoredMemory(ProcessorContext<?, ?> context) {
        history = context.getStateStore(HISTORY);
        profiles = context.getStateStore(PROFILES);
    }

    static StoreBuilder<?>[] stores() {
        return new StoreBuilder<?>[] {
            Stores.keyValueStoreBuilder(Stores.persistentKeyValueStore(HISTORY), Serdes.Bytes(), Serdes.ByteArray()),
            Stores.keyValueStoreBuilder(Stores.persistentKeyValueStore(PROFILES), Serdes.String(), Serdes.ByteArray())
        };
    }

    @Override
    public Optional<Profile> profile(String customer) {
        return Optional.ofNullable(profiles.get(customer))
                .map(StateFormat::profile)
                .map(StoredMemory::read);
    }

    @Override
    public void save(String customer, Profile profile) {
        Map<String, StoredDevice> devices = new HashMap<>();
        profile.devices().forEach((id, device) -> devices.put(id, new StoredDevice(device.first(), device.last())));
        List<StoredDay> days = new ArrayList<>();
        profile.days().forEach((date, day) -> days.add(new StoredDay(date, day.payments(), day.cents())));
        profiles.put(customer, StateFormat.bytes(new StoredProfile(profile.begin(), profile.newest(), devices, days)));
    }

    private static Profile read(StoredProfile stored) {
        SortedMap<String, Profile.Device> devices = new TreeMap<>();
        stored.getDevices()
                .forEach((id, device) -> devices.put(id, new Profile.Device(device.getFirst(), device.getLast())));
        SortedMap<LocalDate, Profile.Day> days = new TreeMap<>();
        stored.getDays().forEach(day -> days.put(day.getDay(), new Profile.Day(day.getPayments(), day.getCents())));
        return new Profile(stored.getBegin(), stored.getNewest(), devices, days);
    }

    @Override
    public Optional<PastPayment> find(String customer, String id, Instant at) {
        return Optional.ofNullable(history.get(new HistoryKey(customer, at, id).bytes()))
                .map(value -> read(id, at, value));
    }

    @Override
    public List<PastPayment> between(String customer, Instant after, Instant until) {
        List<PastPayment> found = new ArrayList<>();
        try (KeyValueIterator<Bytes, byte[]> entries =
                history.range(HistoryKey.from(customer, after.plusMillis(1)), HistoryKey.until(customer, until))) {
            entries.forEachRemaining(entry -> found.add(read(entry)));
        }
        return found;
    }

    @Override
    public Optional<PastPayment> lastUntil(String customer, Instant until) {
        try (KeyValueIterator<Bytes, byte[]> entries =
                history.reverseRange(HistoryKey.from(customer, Instant.EPOCH), HistoryKey.until(customer, until))) {
            while (entries.hasNext()) {
                PastPayment payment = read(entries.next());
                if (payment.counts()) {
                    return Optional.of(payment);
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public void remember(String customer, PastPayment payment) {
        Place place = payment.place();
        history.put(
                new HistoryKey(customer, payment.at(), payment.id()).bytes(),
                StateFormat.bytes(new StoredPayment(
                        payment.amountCents(),
                        place.city(),
                        place.country(),
                        place.latitude(),
                        place.longitude(),
                        payment.print(),
                        payment.counts(),
                        payment.known())));
    }

    @Override
    public void forget(String customer, Instant before) {
        List<Bytes> old = new ArrayList<>();
        try (KeyValueIterator<Bytes, byte[]> entries = history.range(
                HistoryKey.from(customer, Instant.EPOCH), HistoryKey.until(customer, before.minusMillis(1)))) {
            entries.forEachRemaining(entry -> {
                if (read(entry).known().isBefore(before)) {
                    old.add(entry.key);
                }
            });
        }
        old.forEach(history::delete);
    }

    private static PastPayment read(KeyValue<Bytes, byte[]> entry) {
        HistoryKey key = HistoryKey.read(entry.key);
        return read(key.id(), key.at(), entry.value);
    }

    private static PastPayment read(String id, Instant at, byte[] value) {
        StoredPayment stored = StateFormat.payment(value);
        Place place = new Place(stored.getCity(), stored.getCountry(), stored.getLatitude(), stored.getLongitude());
        return new PastPayment(
                id, at, stored.getAmountCents(), place, stored.getPrint(), stored.getCounts(), stored.getKnown());
    }
}
