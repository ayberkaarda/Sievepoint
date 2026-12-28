package dev.sievepoint.schemas;

/** Names of the topics that programs share. */
public final class Topics {

    /** Payments to decide about, by customer. */
    public static final String TRANSACTIONS = "transactions";

    /** What was decided, by customer. */
    public static final String DECISIONS = "decisions";

    /** Records that are not a payment, byte for byte as they came, with the reason in the headers. */
    public static final String DEAD_LETTERS = "transactions-dead-letters";

    /** The rules that are live. One record with the key {@link #LIVE}, always the whole set. */
    public static final String RULESETS = "rulesets";

    public static final String LIVE = "live";

    /** Which payments were fraud. The engine does not read it. */
    public static final String LABELS = "labels";

    /** Decided payments with the device as the key. Only the engine writes and reads it. */
    public static final String SIGHTINGS = "device-sightings";

    /** What was found after the decision. */
    public static final String ALERTS = "alerts";

    /** The consumer group of the engine, and the beginning of the names of its internal topics. */
    public static final String ENGINE_GROUP = "sievepoint-engine";

    private Topics() {}
}
