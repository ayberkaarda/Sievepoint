package dev.sievepoint.domain;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;

/** Keeps the history for as long as the object lives. Belongs to one thread. */
public final class HeapMemory implements Memory {

    private final Map<String, Profile> profiles = new HashMap<>();
    private final Map<String, NavigableMap<Key, PastPayment>> histories = new HashMap<>();

    private record Key(Instant at, String id) implements Comparable<Key> {

        private static final Comparator<Key> ORDER =
                Comparator.comparing(Key::at).thenComparing(key -> key.id().getBytes(UTF_8), Arrays::compareUnsigned);

        /** The first possible key after a time. Times have milliseconds, because that is what a payment comes with. */
        private static Key after(Instant at) {
            return new Key(at.plusMillis(1), "");
        }

        @Override
        public int compareTo(Key other) {
            return ORDER.compare(this, other);
        }
    }

    @Override
    public Optional<Profile> profile(String customer) {
        return Optional.ofNullable(profiles.get(customer));
    }

    @Override
    public void save(String customer, Profile profile) {
        profiles.put(customer, profile);
    }

    @Override
    public Optional<PastPayment> find(String customer, String id, Instant at) {
        return Optional.ofNullable(history(customer).get(new Key(at, id)));
    }

    @Override
    public List<PastPayment> between(String customer, Instant after, Instant until) {
        return List.copyOf(
                history(customer).subMap(Key.after(after), Key.after(until)).values());
    }

    @Override
    public Optional<PastPayment> lastUntil(String customer, Instant until) {
        return history(customer).headMap(Key.after(until), false).descendingMap().values().stream()
                .filter(PastPayment::counts)
                .findFirst();
    }

    @Override
    public void remember(String customer, PastPayment payment) {
        history(customer).put(new Key(payment.at(), payment.id()), payment);
    }

    @Override
    public void forget(String customer, Instant before) {
        history(customer)
                .headMap(new Key(before, ""))
                .values()
                .removeIf(payment -> payment.known().isBefore(before));
    }

    private NavigableMap<Key, PastPayment> history(String customer) {
        return histories.computeIfAbsent(customer, _ -> new TreeMap<>());
    }
}
