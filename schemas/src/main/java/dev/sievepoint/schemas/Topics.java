package dev.sievepoint.schemas;

/** Names of the topics that programs share. */
public final class Topics {

    /** Payments to decide about, by customer. */
    public static final String TRANSACTIONS = "transactions";

    /** What was decided, by customer. */
    public static final String DECISIONS = "decisions";

    /** Records that are not a payment, byte for byte as they came, with the reason in the headers. */
    public static final String DEAD_LETTERS = "transactions-dead-letters";

    /** The consumer group of the engine, and the beginning of the names of its internal topics. */
    public static final String ENGINE_GROUP = "sievepoint-engine";

    private Topics() {}
}
