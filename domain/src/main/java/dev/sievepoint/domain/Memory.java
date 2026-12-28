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
     * Everything that the customer paid in a range of time, oldest first and by ID at the same time.
     *
     * @param after not included
     * @param until included
     */
    List<PastPayment> between(String customer, Instant after, Instant until);

    /** The latest payment that counts and is not after a time. */
    Optional<PastPayment> lastUntil(String customer, Instant until);

    void remember(String customer, PastPayment payment);

    /** Forgets everything before a time. */
    void forget(String customer, Instant before);
}
