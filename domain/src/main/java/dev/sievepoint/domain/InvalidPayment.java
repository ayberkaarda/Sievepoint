package dev.sievepoint.domain;

/** A payment that cannot be true, for example one with a negative amount. */
public final class InvalidPayment extends IllegalArgumentException {

    public InvalidPayment(String message) {
        super(message);
    }
}
