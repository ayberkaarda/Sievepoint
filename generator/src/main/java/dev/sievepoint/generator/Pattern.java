package dev.sievepoint.generator;

/** Kinds of fraud that the generator puts between the honest payments. */
public enum Pattern {
    /** Somebody tries a stolen card with many small amounts. */
    CARD_TESTING,
    /** A payment in another city, too soon after the last one. */
    IMPOSSIBLE_TRAVEL,
    /** Somebody got into an account and buys something expensive from a new device. */
    ACCOUNT_TAKEOVER,
    /** The own device was stolen: many high amounts within minutes. */
    SPENDING_SPREE,
    /** One device pays with the cards of many customers. */
    DEVICE_FARM
}
