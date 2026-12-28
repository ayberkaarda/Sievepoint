package dev.sievepoint.domain;

/** What came of a payment that arrived. */
public sealed interface Verdict {

    /** It is new, and this is the decision. */
    record Decided(Decision decision) implements Verdict {}

    /** It was decided before. Whoever sent it did not know that it had arrived. */
    record Repeated() implements Verdict {}

    /** There was another payment with this ID and this time. */
    record Conflicting() implements Verdict {}
}
