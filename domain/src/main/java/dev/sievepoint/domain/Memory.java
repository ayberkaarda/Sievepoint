package dev.sievepoint.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Where the history of customers is kept: on the disk of the engine, or on the heap during a replay. */
public interface Memory {

    Optional<Profile> profile(String customer);

    void save(String customer, Profile profile);

    /** Finds a payment again by its ID and its time. */
    Optional<PastPayment> find(String customer, String id, Instant at);

    /**
     * Everything that the customer paid in a range of time, oldest first. At the same time they are sorted by the bytes of the ID in UTF-8, on every kind of memory.
     *
     * @param after not included
     * @param until included
     */
    List<PastPayment> between(String customer, Instant after, Instant until);

    /** The latest payment that counts and is not after a time. */
    Optional<PastPayment> lastUntil(String customer, Instant until);

    void remember(String customer, PastPayment payment);

    /** Forgets every payment that is known since before a time, see {@link PastPayment#known}. */
    void forget(String customer, Instant before);
}
