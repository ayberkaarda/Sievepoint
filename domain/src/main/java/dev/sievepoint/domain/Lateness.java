package dev.sievepoint.domain;

/** Whether a payment came after younger ones of the same customer. */
public enum Lateness {
    ON_TIME,
    /** Within the grace period: decided as if it had come in time. */
    LATE,
    /**
     * After the grace period. Rules that need the history are not asked and the history stays as it is. Such a payment
     * is never approved without a person.
     */
    TOO_LATE
}
