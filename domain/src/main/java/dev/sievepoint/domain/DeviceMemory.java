package dev.sievepoint.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Where it is kept which device paid for whom. */
public interface DeviceMemory {

    /** The latest sighting of a device. */
    Optional<Sighting> newest(String device);

    /**
     * Everything in a range of time, oldest first.
     *
     * @param after not included
     * @param until included
     */
    List<Sighting> between(String device, Instant after, Instant until);

    void remember(Sighting sighting);

    /** Forgets everything before a time. */
    void forget(String device, Instant before);
}
