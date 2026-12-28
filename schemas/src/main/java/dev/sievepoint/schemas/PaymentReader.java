package dev.sievepoint.schemas;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.InvalidPayment;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.schemas.TransactionReader.Malformed;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Instant;

/**
 * Makes payments out of records, or says why one is not a payment. The engine and the replay both use it, so they agree
 * about which records count. Belongs to one thread.
 */
public final class PaymentReader {

    /** Why a record is not a payment. */
    public enum Reason {
        /** The bytes cannot be read. */
        MALFORMED,
        /** They can be read, but the values cannot be true. */
        INVALID,
        /** The key is not the customer, so the history of the customer is on another partition. */
        WRONG_KEY
    }

    /** The record is not a payment and never will be. */
    public static final class Refused extends Exception {

        private final Reason reason;

        private Refused(Reason reason, String message) {
            super(message);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    private final TransactionReader transactions;

    public PaymentReader(SchemaRegistryClient registry) {
        this.transactions = new TransactionReader(registry);
    }

    /**
     * Reads a record of the topic of transactions.
     *
     * @param received the time that the broker wrote on it
     * @throws Refused if it is not a payment
     * @throws java.io.UncheckedIOException if the registry does not answer; the same record can be read later
     */
    public Payment read(byte[] key, byte[] value, Instant received) throws Refused {
        Payment payment;
        try {
            payment = Wire.fromWire(transactions.read(value));
            payment.requirePast(received);
        } catch (Malformed e) {
            throw new Refused(Reason.MALFORMED, e.getMessage());
        } catch (InvalidPayment e) {
            throw new Refused(Reason.INVALID, e.getMessage());
        }
        if (key == null || !payment.customer().equals(new String(key, UTF_8))) {
            throw new Refused(Reason.WRONG_KEY, "the key of the record is not the customer");
        }
        return payment;
    }
}
