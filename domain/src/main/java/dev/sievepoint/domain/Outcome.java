package dev.sievepoint.domain;

/** What happens with a payment. */
public enum Outcome {
    APPROVE,
    /** Held until a person has looked at it. */
    REVIEW,
    DECLINE
}
