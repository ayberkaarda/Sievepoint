package dev.sievepoint.schemas;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.InvalidPayment;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.schemas.TransactionReader.Malformed;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Instant;
import java.util.Arrays;
import org.apache.kafka.common.utils.Utils;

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
        /** The key is not the customer. */
        WRONG_KEY,
        /** The sender divides customers in another way, so the history of this one is somewhere else. */
        WRONG_PARTITION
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
    private final int partitions;

    /** @param partitions how many the topic has */
    public PaymentReader(SchemaRegistryClient registry, int partitions) {
        this.partitions = partitions;
        this.transactions = new TransactionReader(registry);
    }

    /**
     * Reads a record of the topic of transactions.
     *
     * @param partition where the record was
     * @param received the time that the broker wrote on it
     * @throws Refused if it is not a payment
     * @throws java.io.UncheckedIOException if the registry does not answer; the same record can be read later
     */
    public Payment read(byte[] key, byte[] value, int partition, Instant received) throws Refused {
        Payment payment;
        try {
            payment = Wire.fromWire(transactions.read(value));
            payment.requirePast(received);
        } catch (Malformed e) {
            throw new Refused(Reason.MALFORMED, e.getMessage());
        } catch (InvalidPayment e) {
            throw new Refused(Reason.INVALID, e.getMessage());
        }
        if (!Arrays.equals(key, payment.customer().getBytes(UTF_8))) {
            throw new Refused(Reason.WRONG_KEY, "the key of the record is not the customer");
        }
        int right = Utils.toPositive(Utils.murmur2(key)) % partitions;
        if (partition != right) {
            throw new Refused(
                    Reason.WRONG_PARTITION, "the customer belongs to partition %d, not %d".formatted(right, partition));
        }
        return payment;
    }
}
